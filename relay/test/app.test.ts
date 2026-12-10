import { describe, expect, test } from 'bun:test';
import { createRelay } from '../src/app.ts';
import type { DownloadsResponse } from '../src/types.ts';
import { GOOD_TOKEN, MACHINE_ID, NOW, OTHER_SERVER_TOKEN, fakeFetch, upstream } from './fake.ts';

function setup(options: Parameters<typeof fakeFetch>[0] = {}) {
  const fake = fakeFetch(options);
  const clock = { t: NOW };
  const handle = createRelay({ upstream, machineId: MACHINE_ID, version: '9.9.9', fetchFn: fake.fn, now: () => clock.t });
  const get = (path: string, token?: string, ip = '10.0.0.5', method = 'GET') =>
    handle(new Request(`http://relay.test${path}`, { method, headers: token ? { 'X-Plex-Token': token } : {} }), ip);
  const count = (host: string) => fake.calls.filter((c) => new URL(c.url).host === host).length;
  return { get, clock, count, calls: fake.calls };
}

describe('relay handler', () => {
  test('health needs no token and says only ok and version', async () => {
    const res = await setup().get('/v1/health');
    expect(res.status).toBe(200);
    expect(await res.json()).toEqual({ ok: true, version: '9.9.9' });
  });

  test('downloads needs a token that can see this server', async () => {
    const { get } = setup();
    expect((await get('/v1/downloads')).status).toBe(401);
    expect((await get('/v1/downloads', 'wrong')).status).toBe(401);
    expect((await get('/v1/downloads', OTHER_SERVER_TOKEN)).status).toBe(401);
    expect((await get('/v1/downloads?X-Plex-Token=' + GOOD_TOKEN)).status).toBe(401);
  });

  test('plex.tv being down is 503, not 401', async () => {
    expect((await setup({ plexDown: true }).get('/v1/downloads', GOOD_TOKEN)).status).toBe(503);
  });

  test('returns the contract and never sends the token upstream or keys back', async () => {
    const { get, calls } = setup();
    const res = await get('/v1/downloads', GOOD_TOKEN);
    expect(res.status).toBe(200);
    expect(res.headers.get('cache-control')).toBe('no-store');
    const text = await res.text();
    const body = JSON.parse(text) as DownloadsResponse;
    expect(body.updatedAt).toBe('2026-12-08T12:00:00.000Z');
    expect(body.warnings).toEqual([]);
    expect(body.items.length).toBe(11);
    expect(text).not.toContain('fake-');
    for (const call of calls) {
      expect(call.url).not.toContain(GOOD_TOKEN);
      if (new URL(call.url).host !== 'plex.tv') expect(call.headers.get('x-plex-token')).toBeNull();
    }
  });

  test('upstreams are polled at most every 5 s and plex.tv checks are cached', async () => {
    const { get, clock, count } = setup();
    await get('/v1/downloads', GOOD_TOKEN);
    await Promise.all([get('/v1/downloads', GOOD_TOKEN), get('/v1/downloads', GOOD_TOKEN)]);
    expect(count('radarr.test')).toBe(2); // queue + history, once
    expect(count('plex.tv')).toBe(2); // user + resources, once
    clock.t += 5000;
    await get('/v1/downloads', GOOD_TOKEN);
    expect(count('radarr.test')).toBe(4);
    clock.t += 10 * 60 * 1000;
    await get('/v1/downloads', GOOD_TOKEN);
    expect(count('plex.tv')).toBe(4);
  });

  test('title lookups are cached across polls', async () => {
    const { get, clock, calls } = setup();
    const lookups = () => calls.filter((c) => /\/api\/v1\/(movie|tv)\//.test(c.url)).length;
    await get('/v1/downloads', GOOD_TOKEN);
    const first = lookups();
    clock.t += 6000;
    await get('/v1/downloads', GOOD_TOKEN);
    expect(first).toBeGreaterThan(0);
    expect(lookups()).toBe(first);
  });

  test('rate limits each token to 30 a minute', async () => {
    const { get, clock } = setup();
    for (let i = 0; i < 30; i++) expect((await get('/v1/downloads', GOOD_TOKEN)).status).toBe(200);
    const limited = await get('/v1/downloads', GOOD_TOKEN);
    expect(limited.status).toBe(429);
    expect(limited.headers.get('retry-after')).toBe('60');
    clock.t += 60_000;
    expect((await get('/v1/downloads', GOOD_TOKEN)).status).toBe(200);
  });

  test('an address sending bad tokens is stopped before plex.tv is asked again', async () => {
    const { get, count } = setup();
    for (let i = 0; i < 20; i++) expect((await get('/v1/downloads', `bad-${i}`)).status).toBe(401);
    const before = count('plex.tv');
    expect((await get('/v1/downloads', 'bad-new')).status).toBe(429);
    expect(count('plex.tv')).toBe(before);
    expect((await get('/v1/downloads', GOOD_TOKEN, '10.0.0.6')).status).toBe(200);
  });

  test('only GET on known paths', async () => {
    const { get } = setup();
    expect((await get('/v1/downloads', GOOD_TOKEN, undefined, 'POST')).status).toBe(405);
    expect((await get('/v1/other', GOOD_TOKEN)).status).toBe(404);
  });
});
