import { describe, expect, test } from 'bun:test';
import { buildItems, safeMessage } from '../src/normalize.ts';
import type { DownloadItem } from '../src/types.ts';
import { fetchSnapshot } from '../src/upstream.ts';
import { NOW, fakeFetch, upstream } from './fake.ts';

async function items(down: string[] = []): Promise<{ items: DownloadItem[]; warnings: string[] }> {
  const { snapshot, warnings } = await fetchSnapshot(upstream, fakeFetch({ down }).fn, new Date(NOW), new Map());
  return { items: buildItems(snapshot, new Date(NOW)), warnings };
}

const byId = (list: DownloadItem[], id: string) => {
  const found = list.find((i) => i.id === id);
  if (!found) throw new Error(`missing ${id} in ${list.map((i) => i.id).join(', ')}`);
  return found;
};

describe('buildItems', () => {
  test('maps every source to one item per title, active first', async () => {
    const { items: list, warnings } = await items();
    expect(warnings).toEqual([]);
    expect(list.map((i) => [i.id, i.state])).toEqual([
      ['movie:tmdb:693134', 'downloading'],
      ['season:tvdb:371980:2', 'downloading'],
      ['movie:tmdb:872585', 'importing'],
      ['movie:tmdb:346698', 'queued'],
      ['episode:tvdb:403245:3:1', 'paused'],
      ['season:tvdb:371980:3', 'searching'],
      ['movie:tmdb:1022789', 'requested'],
      ['movie:tmdb:414906', 'failed'],
      ['movie:tmdb:329865', 'failed'],
      ['movie:tmdb:666277', 'ready'],
      ['episode:tvdb:392573:1:5', 'ready'],
    ]);
  });

  test('downloading movie has progress, size, eta and who asked', async () => {
    const dune = byId((await items()).items, 'movie:tmdb:693134');
    expect(dune).toEqual({
      id: 'movie:tmdb:693134',
      kind: 'movie',
      title: 'Dune: Part Two',
      year: 2024,
      guids: { tmdb: 693134, imdb: 'tt15239678' },
      state: 'downloading',
      progress: 42,
      sizeBytes: 10000000000,
      sizeLeftBytes: 5800000000,
      etaSeconds: 750,
      message: undefined,
      requestedBy: 'owner_user',
      requestedAt: '2026-12-07T20:00:00.000Z',
      updatedAt: '2026-12-08T12:00:00.000Z',
    });
  });

  test('a season pack is one season item; other requested seasons stay searching', async () => {
    const list = (await items()).items;
    const pack = byId(list, 'season:tvdb:371980:2');
    expect(pack).toMatchObject({ kind: 'season', title: 'Severance', season: 2, progress: 50, etaSeconds: 93600 });
    expect(pack.requestedBy).toBe('friend_user');
    expect(pack.episode).toBeUndefined();
    expect(byId(list, 'season:tvdb:371980:3')).toMatchObject({
      kind: 'season',
      title: 'Severance',
      year: 2022,
      guids: { tmdb: 95396, tvdb: 371980 },
      requestedBy: 'friend_user',
    });
    expect(list.some((i) => i.id === 'season:tvdb:371980:1')).toBe(false);
  });

  test('single episodes keep episode numbers and titles', async () => {
    const bear = byId((await items()).items, 'episode:tvdb:403245:3:1');
    expect(bear).toMatchObject({ kind: 'episode', season: 3, episode: 1, episodeTitle: 'Tomorrow', progress: 25 });
    expect(bear.etaSeconds).toBeUndefined();
  });

  test('failures carry short safe messages only', async () => {
    const list = (await items()).items;
    expect(byId(list, 'movie:tmdb:414906').message).toBe('Download failed');
    expect(byId(list, 'movie:tmdb:329865').message).toBe('Could not move to Plex');
  });

  test('ready covers imports in the last 24 hours and lends the requester', async () => {
    const list = (await items()).items;
    expect(byId(list, 'movie:tmdb:666277')).toMatchObject({ state: 'ready', requestedBy: 'friend_user', updatedAt: '2026-12-08T11:00:00Z' });
    expect(byId(list, 'episode:tvdb:392573:1:5')).toMatchObject({ state: 'ready', episodeTitle: 'Broken to the Fist' });
    expect(list.some((i) => i.title === 'Old Movie')).toBe(false);
    expect(list.some((i) => i.episode === 6)).toBe(false);
  });

  test('pending requests show with their looked-up title', async () => {
    expect(byId((await items()).items, 'movie:tmdb:1022789')).toMatchObject({
      title: 'Inside Out 2',
      year: 2024,
      state: 'requested',
      requestedBy: 'kid_user',
    });
  });

  test('never exposes paths, release names, indexers or download clients', async () => {
    const text = JSON.stringify((await items()).items);
    for (const leak of ['/movies', '/downloads', '/tv/', '.mkv', 'NZBgeek', 'SABnzbd', 'Prowlarr', 'WEB-DL', 'sabnzbd.org']) {
      expect(text).not.toContain(leak);
    }
  });

  test('a failing upstream degrades to the others with a warning', async () => {
    const { items: list, warnings } = await items(['radarr.test']);
    expect(warnings).toEqual(['Radarr is not responding']);
    expect(list.some((i) => i.id === 'season:tvdb:371980:2')).toBe(true);
    // Overseerr still knows about the movies Radarr would have shown.
    expect(byId(list, 'movie:tmdb:693134')).toMatchObject({ state: 'searching', title: 'Dune: Part Two' });
  });
});

describe('safeMessage', () => {
  test('keeps short plain text', () => {
    expect(safeMessage('  Not enough   disk space ')).toBe('Not enough disk space');
  });
  test('drops paths, URLs, hosts and file names', () => {
    for (const raw of ['Cannot write /downloads/x', 'See https://x.y', 'host:8080 refused', 'Bad file a.mkv', 'C:\\x', 'x'.repeat(81)]) {
      expect(safeMessage(raw)).toBeUndefined();
    }
  });
});

describe('queue times and stuck imports', () => {
  const base = { id: 1, movieId: 9, movie: { title: 'Old One', tmdbId: 9 }, size: 10, sizeleft: 0 };
  const snap = (r: object) => ({ radarrQueue: [r], requestTitles: new Map() }) as never;

  test('queue items carry their real added time', () => {
    const [item] = buildItems(snap({ ...base, status: 'downloading', sizeleft: 5, added: '2026-12-01T00:00:00Z' }), new Date(NOW));
    expect(item!.updatedAt).toBe('2026-12-01T00:00:00.000Z');
  });

  test('an import waiting over a day is failed: Could not move to Plex', () => {
    const old = new Date(NOW - 2 * 86_400_000).toISOString();
    const [item] = buildItems(snap({ ...base, trackedDownloadState: 'importPending', added: old }), new Date(NOW));
    expect(item!.state).toBe('failed');
    expect(item!.message).toBe('Could not move to Plex');
  });

  test('a fresh import is still importing', () => {
    const fresh = new Date(NOW - 60_000).toISOString();
    const [item] = buildItems(snap({ ...base, trackedDownloadState: 'importPending', added: fresh }), new Date(NOW));
    expect(item!.state).toBe('importing');
  });
});
