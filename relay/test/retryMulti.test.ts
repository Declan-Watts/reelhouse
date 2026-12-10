import { describe, expect, test } from 'bun:test';
import { createRelay } from '../src/app.ts';
import { GOOD_TOKEN, MACHINE_ID, NOW, fakeFetch, upstream } from './fake.ts';

/** Failed Sonarr records: a season 1 pack (301, 302) and two single season 2 episodes (303, 304). */
const record = (id: number, season: number, episode: number, downloadId: string) => ({
  id, seriesId: 30, episodeId: 3000 + id, seasonNumber: season, downloadId,
  series: { title: 'Andor', year: 2022, tvdbId: 393189 },
  episode: { seasonNumber: season, episodeNumber: episode, title: `Episode ${episode}` },
  status: 'failed', trackedDownloadState: 'failed',
});
const sonarrFailed = { records: [record(301, 1, 1, 'A'), record(302, 1, 2, 'A'), record(303, 2, 3, 'B'), record(304, 2, 4, 'C')] };
const seerrFailed = {
  results: [{ id: 777, status: 4, type: 'movie', media: { tmdbId: 55555, status: 3 }, requestedBy: { displayName: 'friend_user' } }],
};

const SEASON = 'season:tvdb:393189:1';
const EP3 = 'episode:tvdb:393189:2:3';
const EP4 = 'episode:tvdb:393189:2:4';
const MOVIE_A = 'movie:tmdb:414906';
const MOVIE_B = 'movie:tmdb:329865';
const SEERR = 'movie:tmdb:55555';
const WORKING = 'movie:tmdb:693134';

function setup(options: { fail?: string } = {}) {
  const fake = fakeFetch();
  const writes: { method: string; url: string; body: unknown }[] = [];
  const fetchFn = async (input: string, init?: RequestInit): Promise<Response> => {
    const url = new URL(input);
    const method = init?.method ?? 'GET';
    if (method !== 'GET') {
      writes.push({ method, url: input, body: typeof init?.body === 'string' ? JSON.parse(init.body) : undefined });
      if (options.fail && input.includes(options.fail)) return new Response('boom', { status: 500 });
      return new Response('{}', { status: method === 'POST' ? 201 : 200 });
    }
    if (url.host === 'sonarr.test' && url.pathname === '/api/v3/queue') return new Response(JSON.stringify(sonarrFailed));
    if (url.host === 'seerr.test' && url.pathname === '/api/v1/request') {
      return new Response(JSON.stringify(url.searchParams.get('filter') === 'failed' ? seerrFailed : { results: [] }));
    }
    return fake.fn(input, init);
  };
  const clock = { t: NOW };
  const handle = createRelay({ upstream, machineId: MACHINE_ID, version: '9.9.9', fetchFn, now: () => clock.t });
  const post = (body: unknown, token = GOOD_TOKEN) =>
    handle(new Request('http://relay.test/v1/downloads/retry', {
      method: 'POST',
      headers: { 'X-Plex-Token': token, 'Content-Type': 'application/json' },
      body: JSON.stringify(body),
    }), '10.0.0.5');
  const tick = () => { clock.t += 20_000; }; // stay under the 30 a minute request limit
  return { post, writes, clock, tick };
}

describe('POST /v1/downloads/retry with { ids }', () => {
  test('merges searches: one EpisodeSearch, one MoviesSearch, one Overseerr retry', async () => {
    const { post, writes } = setup();
    const res = await post({ ids: [SEASON, EP3, EP4, MOVIE_A, MOVIE_B, SEERR] });
    expect(res.status).toBe(202);
    expect(await res.json()).toEqual({ ok: true, count: 6 });
    expect(writes).toEqual([
      { method: 'DELETE', url: 'http://radarr.test/api/v3/queue/103?removeFromClient=true&blocklist=true', body: undefined },
      { method: 'DELETE', url: 'http://radarr.test/api/v3/queue/105?removeFromClient=true&blocklist=true', body: undefined },
      { method: 'POST', url: 'http://radarr.test/api/v3/command', body: { name: 'MoviesSearch', movieIds: [13, 15] } },
      { method: 'DELETE', url: 'http://sonarr.test/api/v3/queue/301?removeFromClient=true&blocklist=true', body: undefined },
      { method: 'DELETE', url: 'http://sonarr.test/api/v3/queue/302?removeFromClient=true&blocklist=true', body: undefined },
      { method: 'DELETE', url: 'http://sonarr.test/api/v3/queue/303?removeFromClient=true&blocklist=true', body: undefined },
      { method: 'DELETE', url: 'http://sonarr.test/api/v3/queue/304?removeFromClient=true&blocklist=true', body: undefined },
      { method: 'POST', url: 'http://sonarr.test/api/v3/command', body: { name: 'EpisodeSearch', episodeIds: [3301, 3302, 3303, 3304] } },
      { method: 'POST', url: 'http://seerr.test/api/v1/request/777/retry', body: undefined },
    ]);
  });

  test('repeated ids are sent once', async () => {
    const { post, writes } = setup();
    const res = await post({ ids: [EP3, EP3, EP4, EP3] });
    expect(await res.json()).toEqual({ ok: true, count: 2 });
    expect(writes.filter((w) => w.method === 'DELETE').map((w) => w.url)).toEqual([
      'http://sonarr.test/api/v3/queue/303?removeFromClient=true&blocklist=true',
      'http://sonarr.test/api/v3/queue/304?removeFromClient=true&blocklist=true',
    ]);
    expect(writes.at(-1)?.body).toEqual({ name: 'EpisodeSearch', episodeIds: [3303, 3304] });
  });

  test('skips missing, not failed and busy items, and retries the rest', async () => {
    const { post, writes, tick } = setup();
    expect((await post({ id: EP3 })).status).toBe(202);
    tick();
    writes.length = 0;
    const res = await post({ ids: ['movie:tmdb:1', WORKING, EP3, EP4] });
    expect(await res.json()).toEqual({ ok: true, count: 1 });
    expect(writes.map((w) => w.url)).toEqual([
      'http://sonarr.test/api/v3/queue/304?removeFromClient=true&blocklist=true',
      'http://sonarr.test/api/v3/command',
    ]);
  });

  test('nothing left: 404 when none exist, 429 when all busy, 409 when none failed', async () => {
    const { post, writes, tick } = setup();
    expect((await post({ ids: ['movie:tmdb:1', 'movie:tmdb:2'] })).status).toBe(404);
    tick();
    expect((await post({ ids: [WORKING, 'movie:tmdb:1'] })).status).toBe(409);
    tick();
    expect((await post({ ids: [EP3, EP4] })).status).toBe(202);
    tick();
    writes.length = 0;
    const busy = await post({ ids: [EP3, EP4, WORKING] });
    expect(busy.status).toBe(429);
    expect(busy.headers.get('retry-after')).toBe('580');
    expect(writes).toEqual([]);
  });

  test('a call with many ids counts once against the 5 per user', async () => {
    const { post, tick } = setup({ fail: '/api/v3/command' });
    for (let i = 0; i < 5; i++) {
      expect((await post({ ids: [SEASON, EP3, EP4, MOVIE_A, MOVIE_B] })).status).toBe(502);
      tick();
    }
    expect((await post({ ids: [SEASON, EP3] })).status).toBe(429);
  });

  test('an upstream failure frees only the items that did not get through', async () => {
    const { post, tick } = setup({ fail: 'sonarr.test/api/v3/command' });
    expect((await post({ ids: [MOVIE_A, EP3] })).status).toBe(502);
    tick();
    // The movie search went through, so it stays locked; the episode can be tried again.
    expect((await post({ id: MOVIE_A })).status).toBe(429);
    tick();
    expect((await post({ id: EP3 })).status).toBe(502);
  });

  test('bad bodies are 400', async () => {
    const { post, writes, tick } = setup();
    for (const body of [{ ids: [] }, { ids: 'x' }, { ids: [EP3, 4] }, { ids: [''] }, { ids: ['x'.repeat(201)] },
      { ids: Array.from({ length: 101 }, (_, i) => `movie:tmdb:${i}`) }, {}]) {
      expect((await post(body)).status).toBe(400);
      tick();
    }
    expect(writes).toEqual([]);
  });

  test('100 long ids fit in the body cap', async () => {
    const { post } = setup();
    const ids = Array.from({ length: 100 }, (_, i) => `${i}:`.padEnd(200, 'x'));
    expect((await post({ ids })).status).toBe(404);
  });
});
