import { describe, expect, it } from 'vitest';
import {
  DOWNLOADS_RETRY_URL,
  RELAY_BODY_LIMIT,
  relayProxyMethod,
  retryDownload,
  retryOutcomeForStatus,
  type DownloadItem,
} from '../data/downloads';
import { downloadsCopy } from '../ui/downloads/downloadsCopy';
import { downloadOkAction, retryToast, retryingStatus } from '../ui/downloads/downloadsLogic';

const item = (state: DownloadItem['state']): DownloadItem => ({
  id: 'movie:tmdb:1', kind: 'movie', title: 'A', state, year: null, season: null, episode: null,
  episodeTitle: null, tmdb: 1, tvdb: null, imdb: null, progress: null, sizeBytes: null, sizeLeftBytes: null,
  etaSeconds: null, message: null, requestedBy: null, requestedAtMs: null, updatedAtMs: null,
});

describe('R3 Try again: relay call', () => {
  it('POSTs the id with the token only in the header', async () => {
    const calls: { url: string; init: RequestInit }[] = [];
    const fetchFn = (async (url: string, init: RequestInit) => {
      calls.push({ url, init });
      return new Response('{"ok":true}', { status: 202 });
    }) as unknown as typeof fetch;
    expect(await retryDownload('secret-token', 'movie:tmdb:1', fetchFn)).toBe('started');
    const call = calls[0]!;
    expect(call.url).toBe(DOWNLOADS_RETRY_URL);
    expect(call.url).not.toContain('secret');
    expect(call.init.method).toBe('POST');
    expect(new Headers(call.init.headers).get('X-Plex-Token')).toBe('secret-token');
    expect(JSON.parse(String(call.init.body))).toEqual({ id: 'movie:tmdb:1' });
    expect(String(call.init.body)).not.toContain('secret');
  });

  it('maps relay answers to outcomes', async () => {
    expect(retryOutcomeForStatus(202)).toBe('started');
    expect(retryOutcomeForStatus(429)).toBe('busy');
    for (const status of [400, 401, 404, 409, 500, 502, 503]) expect(retryOutcomeForStatus(status)).toBe('failed');
    const down = (async () => { throw new TypeError('offline'); }) as unknown as typeof fetch;
    expect(await retryDownload('t', 'x', down)).toBe('failed');
  });

  it('says what happened in plain words', () => {
    expect(retryToast('started')).toBe('Trying again. It can take a few minutes.');
    expect(retryToast('busy')).toBe('Already trying. Give it a few minutes.');
    expect(retryToast('failed')).toBe('Could not try again right now.');
    expect(retryingStatus.label).toBe('Trying again');
    for (const text of Object.values(downloadsCopy)) {
      if (typeof text === 'string') expect(text).not.toContain('—');
    }
  });
});

describe('R3 Try again: row action', () => {
  it('OK on a failed title offers the choice; groups toggle; others open', () => {
    expect(downloadOkAction(item('failed'), false)).toBe('choose');
    expect(downloadOkAction(item('failed'), true)).toBe('toggle');
    expect(downloadOkAction(item('downloading'), false)).toBe('open');
    expect(downloadOkAction(item('ready'), false)).toBe('open');
  });
});

describe('R3 Try again: web proxy rule', () => {
  it('allows POST only to the retry path; every other relay path stays GET', () => {
    expect(relayProxyMethod('/v1/downloads/retry')).toBe('POST');
    expect(relayProxyMethod('/v1/downloads')).toBe('GET');
    expect(relayProxyMethod('/v1/crash')).toBe('GET');
    expect(relayProxyMethod('/v1/downloads/retry/')).toBe('GET');
    expect(relayProxyMethod('/v1/health')).toBe('GET');
    expect(RELAY_BODY_LIMIT).toBeLessThanOrEqual(24 * 1024);
  });
});
