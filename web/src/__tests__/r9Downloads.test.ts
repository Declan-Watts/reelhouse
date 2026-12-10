import { describe, expect, it } from 'vitest';
import {
  bestDownloadMatch,
  downloadSections,
  downloadViewer,
  homeDownloads,
  parseDownloads,
  parseIsoMs,
  viewerOwns,
  type DownloadItem,
} from '../data/downloads';
import { DownloadArtwork, DownloadsClient } from '../data/downloadsClient';
import type { MediaItem } from '../data/plexModels';
import { isMainTabPathname, resolveBackAction, tabFromPathname } from '../nav/backNavigation';
import { MAIN_TABS } from '../ui/components/TopTabs';
import {
  downloadBadge,
  downloadOpenTarget,
  downloadProgressFraction,
  downloadStateLine,
  downloadsMessage,
} from '../ui/downloads/downloadsLogic';
import { Vocabulary } from '../ui/kit/vocabulary';

const now = parseIsoMs('2026-12-08T11:19:37.909Z')!;
const POLL = '2026-12-08T11:19:37.909Z';

// Shapes as the live relay sends them (values changed; no keys or paths in the contract).
const body = {
  updatedAt: POLL,
  warnings: [],
  items: [
    { id: 'movie:tmdb:1', kind: 'movie', title: 'Dune', year: 2021, guids: { tmdb: 1, imdb: 'tt1' }, state: 'downloading', progress: 42.4, sizeBytes: 100, sizeLeftBytes: 58, etaSeconds: 750, updatedAt: POLL, requestedBy: 'Viewer', requestedAt: '2026-12-07T10:00:00.000Z' },
    { id: 'episode:tvdb:9:3:7', kind: 'episode', title: 'The Apothecary Diaries', year: 2023, season: 3, episode: 7, episodeTitle: 'The Bet', guids: { tmdb: 2, tvdb: 9 }, state: 'paused', progress: 0, updatedAt: POLL },
    { id: 'movie:tmdb:3', kind: 'movie', title: 'Backrooms', year: 2026, guids: { tmdb: 3 }, state: 'importing', progress: 100, updatedAt: POLL },
    { id: 'movie:tmdb:4', kind: 'movie', title: 'Sharknado 2', year: 2014, guids: { tmdb: 4 }, state: 'failed', message: 'Could not move to Plex', updatedAt: POLL, requestedBy: 'kim', requestedAt: '2026-11-03T00:54:02.000Z' },
    { id: 'movie:tmdb:5', kind: 'movie', title: 'Old Failure', guids: { tmdb: 5 }, state: 'failed', updatedAt: POLL },
    { id: 'movie:tmdb:6', kind: 'movie', title: 'Drummer Boy', year: 2026, guids: { tmdb: 6 }, state: 'ready', updatedAt: '2026-12-08T08:07:25Z', requestedBy: 'rob' },
    { id: 'season:tvdb:7:1', kind: 'season', title: 'Tomb Raider', season: 1, guids: { tmdb: 7, tvdb: 7 }, state: 'searching', requestedBy: 'rob', requestedAt: '2026-12-08T03:45:13.000Z', updatedAt: '2026-12-08T03:45:13.000Z' },
    { id: 'movie:tmdb:8', kind: 'movie', title: 'Pending One', guids: { tmdb: 8 }, state: 'requested', requestedBy: 'viewer', updatedAt: '2026-12-08T09:00:00Z' },
    { id: 'movie:tmdb:9', kind: 'movie', title: 'Queued One', guids: { tmdb: 9 }, state: 'queued', updatedAt: POLL },
    { id: 'movie:tmdb:10', kind: 'movie', title: 'Recent Failure', guids: { tmdb: 10 }, state: 'failed', message: 'Download failed', updatedAt: '2026-12-08T10:00:00Z' },
    { id: 'x', kind: 'movie', title: 'Unknown state', guids: {}, state: 'exploded', updatedAt: '2026-12-08T10:00:00Z' },
    { id: 'movie:tmdb:1', kind: 'movie', title: 'Dune duplicate', guids: { tmdb: 1 }, state: 'queued' },
  ],
};

const snapshot = parseDownloads(body);
const viewer = downloadViewer({ username: 'viewer', title: 'The Viewer' }, []);
const owns = (item: DownloadItem) => viewerOwns(viewer, item);
const item = (id: string) => snapshot.items.find((entry) => entry.id === id)!;

function media(title: string, type: string, year: number | null, inLibrary: boolean, guid: string | null = null): MediaItem {
  return {
    ratingKey: inLibrary ? `lib-${title}` : `disc-${title}`, type, title, showTitle: null, summary: '', year,
    contentRating: null, seasonNumber: null, episodeNumber: null, durationMs: 0, viewOffsetMs: 0, artPath: null,
    landscapePath: null, posterPath: '/poster', grandparentRatingKey: null, guid,
    availability: inLibrary ? { kind: 'inLibrary', ratingKey: `lib-${title}` } : { kind: 'notInLibrary' },
    onWatchlist: false, grandparentGuid: null, genres: [], libraryAddedAt: null, originallyAvailableAt: null,
  };
}

describe('R9 downloads: relay parsing', () => {
  it('parses the contract leniently', () => {
    expect(snapshot.items).toHaveLength(10); // unknown state dropped, duplicate id dropped
    const dune = item('movie:tmdb:1');
    expect(dune).toMatchObject({ kind: 'movie', state: 'downloading', progress: 42, etaSeconds: 750, tmdb: 1, imdb: 'tt1' });
    expect(item('episode:tvdb:9:3:7')).toMatchObject({ season: 3, episode: 7, tvdb: 9 });
    expect(snapshot.updatedAtMs).toBe(now);
    expect(() => parseDownloads('nope')).toThrow();
  });
});

describe('R9 downloads: state lines', () => {
  it('reads naturally, the same as on TV', () => {
    expect(downloadStateLine(item('movie:tmdb:1'))).toBe('Downloading 42%, about 12 min left');
    expect(downloadStateLine(item('episode:tvdb:9:3:7'))).toBe('Paused at 0%');
    expect(downloadStateLine(item('movie:tmdb:3'))).toBe('Moving to Plex');
    expect(downloadStateLine(item('movie:tmdb:4'))).toBe('Failed: Could not move to Plex');
    expect(downloadStateLine(item('movie:tmdb:5'))).toBe('Failed');
    expect(downloadStateLine(item('movie:tmdb:6'))).toBe('Ready to watch');
    expect(downloadStateLine(item('season:tvdb:7:1'))).toBe('Searching');
    expect(downloadStateLine(item('movie:tmdb:8'))).toBe('Waiting for approval');
    expect(downloadStateLine(item('movie:tmdb:9'))).toBe('In the queue');
    const base = item('movie:tmdb:1');
    expect(downloadStateLine({ ...base, etaSeconds: null })).toBe('Downloading 42%');
    expect(downloadStateLine({ ...base, etaSeconds: 30 })).toBe('Downloading 42%, less than 1 min left');
    expect(downloadStateLine({ ...base, etaSeconds: 3900 })).toBe('Downloading 42%, about 1h 5m left');
    expect(downloadStateLine({ ...base, message: 'Download is stalled' })).toBe('Stalled at 42%');
    const all = [...snapshot.items.map(downloadStateLine), ...Object.entries(Vocabulary)
      .filter(([key]) => key.startsWith('DOWNLOAD')).map(([, value]) => value)];
    expect(all.some((line) => line.includes('—'))).toBe(false);
  });

  it('badges and progress', () => {
    expect(downloadBadge(item('episode:tvdb:9:3:7'))).toBe('S3 E7');
    expect(downloadBadge(item('season:tvdb:7:1'))).toBe('Season 1');
    expect(downloadBadge(item('movie:tmdb:1'))).toBeNull();
    expect(downloadProgressFraction(item('movie:tmdb:1'))).toBeCloseTo(0.42);
    expect(downloadProgressFraction(item('movie:tmdb:3'))).toBe(0);
  });
});

describe('R9 downloads: sorting', () => {
  it('Home shows only your titles, every state, in Home order', () => {
    expect(homeDownloads(snapshot, owns, now).map((entry) => entry.id)).toEqual(['movie:tmdb:1', 'movie:tmdb:8']);
    const all = () => true;
    expect(homeDownloads(snapshot, all, now).map((entry) => entry.id)).toEqual([
      'movie:tmdb:1', 'episode:tvdb:9:3:7', 'movie:tmdb:9', // downloading, paused, queued
      'movie:tmdb:3', // moving to Plex
      'movie:tmdb:6', // ready in the last 48 h
      'season:tvdb:7:1', 'movie:tmdb:8', // searching, waiting for approval
      'movie:tmdb:10', // failed in the last 48 h (older failures stay off)
    ]);
    const later = homeDownloads(snapshot, all, now + 49 * 3_600_000).map((entry) => entry.id);
    expect(later).not.toContain('movie:tmdb:6');
    expect(later).not.toContain('movie:tmdb:10');
  });

  it("someone else's downloading title is not on Home", () => {
    const ids = homeDownloads(snapshot, owns, now).map((entry) => entry.id);
    expect(ids).not.toContain('episode:tvdb:9:3:7');
    expect(ids).not.toContain('movie:tmdb:9');
    expect(homeDownloads(snapshot, () => false, now)).toEqual([]);
  });

  it('screen puts yours first, then active, moving, ready, failed and still looking', () => {
    const sections = downloadSections(snapshot, owns, now);
    expect(sections.map((section) => section.yours)).toEqual([true, false]);
    expect(sections[0]!.groups.map((group) => [group.group, group.items.map((entry) => entry.id)])).toEqual([
      ['active', ['movie:tmdb:1']],
      ['looking', ['movie:tmdb:8']],
    ]);
    expect(sections[1]!.groups.map((group) => group.group)).toEqual(['active', 'moving', 'ready', 'failed', 'looking']);
    expect(sections[1]!.groups[0]!.items.map((entry) => entry.id)).toEqual(['episode:tvdb:9:3:7', 'movie:tmdb:9']);
    expect(sections[1]!.groups[3]!.items.map((entry) => entry.id)).toEqual(['movie:tmdb:10', 'movie:tmdb:4', 'movie:tmdb:5']);
  });

  it('watchlist titles count as yours', () => {
    const fromWatchlist = downloadViewer(null, [media('Backrooms', 'movie', 2025, false)]);
    expect(viewerOwns(fromWatchlist, item('movie:tmdb:3'))).toBe(true);
    expect(viewerOwns(fromWatchlist, item('movie:tmdb:9'))).toBe(false);
    expect(viewerOwns(downloadViewer(null, [media('Tomb Raider', 'show', null, false)]), item('season:tvdb:7:1'))).toBe(true);
  });
});

describe('R9 downloads: matching and opening', () => {
  it('prefers the server copy and opens ready titles there, the rest on the title page', () => {
    const library = media('Drummer Boy', 'movie', 2026, true, 'plex://movie/abc');
    const discover = media('Drummer Boy', 'movie', 2026, false, 'plex://movie/abc');
    const wrongKind = media('Drummer Boy', 'show', 2026, false);
    expect(bestDownloadMatch(item('movie:tmdb:6'), [wrongKind, discover, library])).toBe(library);
    expect(bestDownloadMatch(item('movie:tmdb:6'), [wrongKind])).toBeNull();
    expect(downloadOpenTarget(item('movie:tmdb:6'), library)).toBe(library);
    expect(downloadOpenTarget(item('movie:tmdb:9'), library)?.availability.kind).toBe('notInLibrary');
    expect(downloadOpenTarget(item('movie:tmdb:9'), null)).toBeNull();
  });

  it('artwork looks a show up once for all its episodes', async () => {
    let searches = 0;
    const artwork = new DownloadArtwork(async () => { searches++; return [media('The Apothecary Diaries', 'show', 2023, true)]; });
    const episode = item('episode:tvdb:9:3:7');
    const [a, b] = await Promise.all([
      artwork.resolve('s1', episode, []),
      artwork.resolve('s1', { ...episode, id: 'episode:tvdb:9:3:8', episode: 8 }, []),
    ]);
    expect(a?.title).toBe('The Apothecary Diaries');
    expect(b).toBe(a);
    expect(searches).toBe(1);
  });
});

describe('R9 downloads: relay client and home network fallback', () => {
  const respond = (status: number, json: unknown = {}) => async () =>
    new Response(typeof json === 'string' ? json : JSON.stringify(json), { status });

  it('sends the token only in the X-Plex-Token header', async () => {
    const calls: Array<{ url: string; init: RequestInit }> = [];
    const client = new DownloadsClient({
      fetchFn: async (url, init) => { calls.push({ url: String(url), init: init ?? {} }); return new Response(JSON.stringify(body)); },
    });
    const result = await client.refresh('secret-token');
    expect(result.kind).toBe('loaded');
    expect(calls).toHaveLength(1);
    expect(calls[0]!.url).toBe('/relay/v1/downloads');
    expect(new Headers(calls[0]!.init.headers).get('X-Plex-Token')).toBe('secret-token');
    expect(calls[0]!.url).not.toContain('secret');
  });

  it('maps unreachable and 502 to the home network message', async () => {
    let fetchFn: typeof fetch = async () => { throw new TypeError('Failed to fetch'); };
    const client = new DownloadsClient({ fetchFn: (url, init) => fetchFn(url, init) });
    expect((await client.refresh('t')).kind).toBe('away');
    fetchFn = respond(502);
    expect((await client.refresh('t')).kind).toBe('away');
    fetchFn = respond(401);
    expect((await client.refresh('t')).kind).toBe('unauthorized');
    fetchFn = respond(200, 'not json');
    expect((await client.refresh('t')).kind).toBe('unavailable');
    expect(downloadsMessage({ kind: 'away' }, false)).toBe('Downloads cannot be reached right now. Try again in a moment.');
    expect(downloadsMessage({ kind: 'loaded', snapshot: { updatedAtMs: now, items: [], warnings: [] } }, false))
      .toBe(Vocabulary.DOWNLOADS_EMPTY);
    expect(downloadsMessage(null, false)).toBeNull();
  });

  it('keeps the last list through one blip, then shows the message', async () => {
    let fetchFn: typeof fetch = respond(200, body);
    const client = new DownloadsClient({ fetchFn: (url, init) => fetchFn(url, init) });
    const loaded = await client.refresh('t');
    fetchFn = async () => { throw new TypeError('blip'); };
    expect(await client.refresh('t')).toBe(loaded);
    expect((await client.refresh('t')).kind).toBe('away');
    expect(client.getState()?.kind).toBe('away');
  });

  it('Back on the Downloads tab behaves like the other tabs', () => {
    expect(resolveBackAction({ pathname: '/downloads', search: '', hasModal: false, topTabsFocused: false }))
      .toEqual({ kind: 'focus-selected-tab' });
    expect(resolveBackAction({ pathname: '/downloads', search: '', hasModal: false, topTabsFocused: true }))
      .toEqual({ kind: 'go-home-tab' });
  });

  it('Downloads is a top tab right after Watchlist', () => {
    expect(MAIN_TABS.map((tab) => tab.id)).toEqual(['home', 'browse', 'search', 'watchlist', 'downloads']);
    expect(MAIN_TABS.find((tab) => tab.id === 'downloads')).toEqual({ id: 'downloads', label: 'Downloads', path: '/downloads' });
    expect(tabFromPathname('/downloads')).toBe('downloads');
    expect(isMainTabPathname('/downloads')).toBe(true);
  });
});
