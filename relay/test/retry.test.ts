import { describe, expect, test } from 'bun:test';
import { createRelay } from '../src/app.ts';
import { buildItems, retryTargetsFor } from '../src/normalize.ts';
import { createRetryHandler } from '../src/retry.ts';
import type { DownloadsResponse } from '../src/types.ts';
import { fetchSnapshot } from '../src/upstream.ts';
import { GOOD_TOKEN, MACHINE_ID, NOW, fakeFetch, upstream } from './fake.ts';

/** A failed Sonarr season pack (two episodes, one download) and a failed Overseerr request. */
const sonarrFailed = {
  records: [
    {
      id: 301, seriesId: 30, episodeId: 3001, seasonNumber: 1, downloadId: 'SAB_x',
      series: { title: 'Andor', year: 2022, tvdbId: 393189 },
      episode: { seasonNumber: 1, episodeNumber: 1, title: 'Kassa' },
      status: 'failed', trackedDownloadState: 'failed', errorMessage: 'Unpack failed',
    },
    {
      id: 302, seriesId: 30, episodeId: 3002, seasonNumber: 1, downloadId: 'SAB_x',
      series: { title: 'Andor', year: 2022, tvdbId: 393189 },
      episode: { seasonNumber: 1, episodeNumber: 2, title: 'That Would Be Me' },
      status: 'failed', trackedDownloadState: 'failed',
    },
  ],
};
const seerrFailed = {
  results: [{ id: 777, status: 4, type: 'movie', media: { tmdbId: 55555, status: 3 }, requestedBy: { displayName: 'friend_user' } }],
};

interface Write {
  method: string;
  url: string;
  key: string | null;
  token: string | null;
  body: unknown;
}

function setup(options: { fail?: string; sonarr?: boolean; seerr?: boolean } = {}) {
  const fake = fakeFetch();
  const writes: Write[] = [];
  const fetchFn = async (input: string, init?: RequestInit): Promise<Response> => {
    const url = new URL(input);
    const method = init?.method ?? 'GET';
    if (method !== 'GET') {
      const headers = new Headers(init?.headers);
      writes.push({
        method,
        url: input,
        key: headers.get('x-api-key'),
        token: headers.get('x-plex-token'),
        body: typeof init?.body === 'string' ? JSON.parse(init.body) : undefined,
      });
      if (options.fail && input.includes(options.fail)) return new Response('boom', { status: 500 });
      return new Response('{}', { status: method === 'POST' ? 201 : 200 });
    }
    if (options.sonarr && url.host === 'sonarr.test' && url.pathname === '/api/v3/queue') {
      return new Response(JSON.stringify(sonarrFailed));
    }
    if (options.seerr && url.host === 'seerr.test' && url.pathname === '/api/v1/request') {
      return new Response(JSON.stringify(url.searchParams.get('filter') === 'approved' ? seerrFailed : { results: [] }));
    }
    return fake.fn(input, init);
  };
  const clock = { t: NOW };
  const handle = createRelay({ upstream, machineId: MACHINE_ID, version: '9.9.9', fetchFn, now: () => clock.t });
  const retry = (id: unknown, token = GOOD_TOKEN, ip = '10.0.0.5') =>
    handle(new Request('http://relay.test/v1/downloads/retry', {
      method: 'POST',
      headers: { 'X-Plex-Token': token, 'Content-Type': 'application/json' },
      body: JSON.stringify({ id }),
    }), ip);
  return { retry, writes, clock };
}

describe('POST /v1/downloads/retry', () => {
  test('Radarr: removes and blocklists the queue record, then searches the movie', async () => {
    const { retry, writes } = setup();
    const res = await retry('movie:tmdb:414906');
    expect(res.status).toBe(202);
    expect(await res.json()).toEqual({ ok: true, count: 1 });
    expect(writes).toEqual([
      { method: 'DELETE', url: 'http://radarr.test/api/v3/queue/103?removeFromClient=true&blocklist=true', key: 'fake-radarr-key', token: null, body: undefined },
      { method: 'POST', url: 'http://radarr.test/api/v3/command', key: 'fake-radarr-key', token: null, body: { name: 'MoviesSearch', movieIds: [13] } },
    ]);
  });

  test('Radarr import blocked counts as failed too', async () => {
    const { retry, writes } = setup();
    expect((await retry('movie:tmdb:329865')).status).toBe(202);
    expect(writes.map((w) => w.url)).toEqual([
      'http://radarr.test/api/v3/queue/105?removeFromClient=true&blocklist=true',
      'http://radarr.test/api/v3/command',
    ]);
  });

  test('Sonarr: deletes every queue record of the group, then searches those episodes', async () => {
    const { retry, writes } = setup({ sonarr: true });
    expect((await retry('season:tvdb:393189:1')).status).toBe(202);
    expect(writes).toEqual([
      { method: 'DELETE', url: 'http://sonarr.test/api/v3/queue/301?removeFromClient=true&blocklist=true', key: 'fake-sonarr-key', token: null, body: undefined },
      { method: 'DELETE', url: 'http://sonarr.test/api/v3/queue/302?removeFromClient=true&blocklist=true', key: 'fake-sonarr-key', token: null, body: undefined },
      { method: 'POST', url: 'http://sonarr.test/api/v3/command', key: 'fake-sonarr-key', token: null, body: { name: 'EpisodeSearch', episodeIds: [3001, 3002] } },
    ]);
  });

  test('Overseerr: retries the failed request', async () => {
    const { retry, writes } = setup({ seerr: true });
    expect((await retry('movie:tmdb:55555')).status).toBe(202);
    expect(writes).toEqual([
      { method: 'POST', url: 'http://seerr.test/api/v1/request/777/retry', key: 'fake-seerr-key', token: null, body: undefined },
    ]);
  });

  test('unknown item is 404, a working one 409, a bad body 400; nothing goes upstream', async () => {
    const { retry, writes } = setup();
    expect((await retry('movie:tmdb:1')).status).toBe(404);
    expect((await retry('movie:tmdb:693134')).status).toBe(409);
    expect((await retry(42)).status).toBe(400);
    expect((await retry('x'.repeat(2000))).status).toBe(400);
    expect(writes).toEqual([]);
  });

  test('one retry per item per 10 minutes, for everyone', async () => {
    const { retry, writes, clock } = setup();
    expect((await retry('movie:tmdb:414906')).status).toBe(202);
    clock.t += 60_000;
    const again = await retry('movie:tmdb:414906', GOOD_TOKEN, '10.0.0.9');
    expect(again.status).toBe(429);
    expect(again.headers.get('retry-after')).toBe('540');
    expect(writes.length).toBe(2);
    clock.t += 9 * 60_000;
    expect((await retry('movie:tmdb:414906')).status).toBe(202);
  });

  test('at most 5 retries per user per 10 minutes', async () => {
    const { retry, writes, clock } = setup({ fail: 'radarr.test/api/v3/command' });
    // Upstream failures free the item but still count for the user.
    for (let i = 0; i < 5; i++) {
      expect((await retry('movie:tmdb:414906')).status).toBe(502);
      clock.t += 20_000; // stay under the 30 a minute request limit
    }
    const limited = await retry('movie:tmdb:414906');
    expect(limited.status).toBe(429);
    expect(Number(limited.headers.get('retry-after'))).toBeGreaterThan(0);
    expect(writes.length).toBe(10);
    clock.t += 10 * 60_000;
    expect((await retry('movie:tmdb:414906')).status).toBe(502);
  });

  test('an upstream failure is 502 with a plain error and frees the item', async () => {
    const { retry } = setup({ fail: '/api/v3/queue/103' });
    const res = await retry('movie:tmdb:414906');
    expect(res.status).toBe(502);
    expect(await res.json()).toEqual({ error: 'could not reach the download service' });
  });

  test('the Plex token never goes upstream and keys never come back', async () => {
    const { retry, writes } = setup({ sonarr: true });
    const res = await retry('season:tvdb:393189:1');
    expect(await res.text()).not.toContain('fake-');
    for (const w of writes) {
      expect(w.token).toBeNull();
      expect(w.url).not.toContain(GOOD_TOKEN);
      expect(JSON.stringify(w.body ?? '')).not.toContain(GOOD_TOKEN);
    }
  });

  test('needs a signed-in token like every route', async () => {
    const { retry } = setup();
    expect((await retry('movie:tmdb:414906', 'wrong')).status).toBe(401);
  });

  test('drops the cached snapshot after a retry', async () => {
    const fake = fakeFetch();
    let invalidated = 0;
    const { snapshot } = await fetchSnapshot(upstream, fake.fn, new Date(NOW), new Map());
    const body: DownloadsResponse = { updatedAt: '', items: buildItems(snapshot, new Date(NOW)), warnings: [] };
    const handler = createRetryHandler({
      upstream,
      fetchFn: async () => new Response('{}'),
      now: () => NOW,
      downloads: async () => body,
      invalidate: () => { invalidated++; },
    });
    const res = await handler(
      new Request('http://relay.test/v1/downloads/retry', { method: 'POST', body: JSON.stringify({ id: 'movie:tmdb:414906' }) }),
      { tokenHash: 'h', ip: 'x', now: () => NOW },
    );
    expect(res.status).toBe(202);
    expect(invalidated).toBe(1);
  });

  test('targets stay server side: only failed items have one, and items carry no upstream ids', async () => {
    const { snapshot } = await fetchSnapshot(upstream, fakeFetch().fn, new Date(NOW), new Map());
    const items = buildItems(snapshot, new Date(NOW));
    expect([...retryTargetsFor(items).keys()].sort()).toEqual(['movie:tmdb:329865', 'movie:tmdb:414906']);
    expect(JSON.stringify(items)).not.toContain('queueIds');
  });
});
