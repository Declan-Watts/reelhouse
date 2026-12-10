import { describe, expect, it } from 'vitest';
import {
  DOWNLOADS_RETRY_URL,
  RELAY_BODY_LIMIT,
  RETRY_MAX_IDS,
  retryDownloads,
  type DownloadItem,
} from '../data/downloads';
import { downloadsCopy } from '../ui/downloads/downloadsCopy';
import { downloadOkAction, failedItems, retryToast, tryAgainAllLabel } from '../ui/downloads/downloadsLogic';

const item = (id: string, state: DownloadItem['state'], kind: DownloadItem['kind'] = 'episode'): DownloadItem => ({
  id, kind, title: 'Andor', state, year: null, season: 1, episode: 1,
  episodeTitle: null, tmdb: null, tvdb: 393189, imdb: null, progress: null, sizeBytes: null, sizeLeftBytes: null,
  etaSeconds: null, message: null, requestedBy: null, requestedAtMs: null, updatedAtMs: null,
});

function fakeRelay(status: number, reply: string) {
  const calls: { url: string; init: RequestInit }[] = [];
  const fetchFn = (async (url: string, init: RequestInit) => {
    calls.push({ url, init });
    return new Response(reply, { status });
  }) as unknown as typeof fetch;
  return { calls, fetchFn };
}

describe('R4 Try again for a whole show: relay call', () => {
  it('POSTs all ids in one call with the token only in the header, and reads the count', async () => {
    const { calls, fetchFn } = fakeRelay(202, '{"ok":true,"count":12}');
    const ids = ['episode:tvdb:1:1:1', 'episode:tvdb:1:1:2'];
    expect(await retryDownloads('secret-token', ids, fetchFn)).toEqual({ outcome: 'started', count: 12 });
    expect(calls).toHaveLength(1);
    const call = calls[0]!;
    expect(call.url).toBe(DOWNLOADS_RETRY_URL);
    expect(call.init.method).toBe('POST');
    expect(new Headers(call.init.headers).get('X-Plex-Token')).toBe('secret-token');
    expect(JSON.parse(String(call.init.body))).toEqual({ ids });
    expect(String(call.init.body)).not.toContain('secret');
  });

  it('maps busy, errors and a missing count', async () => {
    expect(await retryDownloads('t', ['a'], fakeRelay(429, '{}').fetchFn)).toEqual({ outcome: 'busy', count: null });
    expect(await retryDownloads('t', ['a'], fakeRelay(409, '{}').fetchFn)).toEqual({ outcome: 'failed', count: null });
    expect(await retryDownloads('t', ['a'], fakeRelay(202, 'not json').fetchFn)).toEqual({ outcome: 'started', count: null });
    const down = (async () => { throw new TypeError('offline'); }) as unknown as typeof fetch;
    expect(await retryDownloads('t', ['a'], down)).toEqual({ outcome: 'failed', count: null });
  });

  it('sends at most 100 ids, and 100 long ids fit the proxy cap', async () => {
    const { calls, fetchFn } = fakeRelay(202, '{}');
    const ids = Array.from({ length: 150 }, (_, i) => `${i}:`.padEnd(200, 'x'));
    await retryDownloads('t', ids, fetchFn);
    const body = String(calls[0]!.init.body);
    expect((JSON.parse(body) as { ids: string[] }).ids).toHaveLength(RETRY_MAX_IDS);
    expect(body.length).toBeLessThanOrEqual(RELAY_BODY_LIMIT);
    expect(RELAY_BODY_LIMIT).toBeLessThanOrEqual(24 * 1024);
  });
});

describe('R4 Try again for a whole show: row action and words', () => {
  it('a group with a failed item offers the choice; other groups toggle; single rows as before', () => {
    const lead = item('a', 'failed');
    expect(downloadOkAction(lead, true, 3)).toBe('chooseGroup');
    expect(downloadOkAction(item('b', 'downloading'), true, 0)).toBe('toggle');
    expect(downloadOkAction(lead, false)).toBe('choose');
    expect(downloadOkAction(item('c', 'ready'), false)).toBe('open');
  });

  it('sends only the failed ids of the group', () => {
    const group = [item('a', 'failed'), item('b', 'downloading'), item('c', 'failed')];
    expect(failedItems(group).map((i) => i.id)).toEqual(['a', 'c']);
  });

  it('labels the choice and the toast in plain words', () => {
    expect(tryAgainAllLabel([item('a', 'failed'), item('b', 'failed')])).toBe('Try again (2 episodes)');
    expect(tryAgainAllLabel([item('a', 'failed', 'season')])).toBe('Try again (1 season)');
    expect(tryAgainAllLabel([item('a', 'failed', 'season'), item('b', 'failed')])).toBe('Try again (2 downloads)');
    expect(retryToast('started', 12)).toBe('Trying 12 again. It can take a few minutes.');
    expect(retryToast('started', 1)).toBe('Trying again. It can take a few minutes.');
    expect(retryToast('started', null)).toBe('Trying again. It can take a few minutes.');
    expect(retryToast('busy', 12)).toBe('Already trying. Give it a few minutes.');
    expect(downloadsCopy.openGroupChoice).toBe('Open');
    for (const text of [downloadsCopy.tryAgainAll('3 episodes'), downloadsCopy.retryStartedMany(3), downloadsCopy.closeGroupChoice]) {
      expect(text).not.toContain('—');
    }
  });
});
