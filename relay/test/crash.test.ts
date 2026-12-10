import { describe, expect, test } from 'bun:test';
import { mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { createRelay } from '../src/app.ts';
import { createFileCrashSink, scrub, type CrashRecord, type CrashSink } from '../src/crash.ts';
import { hashToken } from '../src/auth.ts';
import { GOOD_TOKEN, MACHINE_ID, NOW, fakeFetch, upstream } from './fake.ts';

const report = {
  appVersion: '1.0.15',
  versionCode: 16,
  device: { manufacturer: 'Google', model: 'Chromecast HD' },
  android: 31,
  at: '2026-12-08T11:59:00.000Z',
  thread: 'main',
  exception: { class: 'java.lang.IllegalStateException', message: 'boom at https://x.test/a?X-Plex-Token=secretTok123' },
  stack: 'java.lang.IllegalStateException: boom\n\tat dev.wattz.plexui.A.b(A.kt:1)\ntoken: abcdef0123456789abcdef01',
  screen: 'home',
  fatal: true,
  extra: 'dropped',
};

function setup(sink: CrashSink | null = memorySink()) {
  const fake = fakeFetch();
  const clock = { t: NOW };
  const handle = createRelay({
    upstream, machineId: MACHINE_ID, version: '9.9.9', fetchFn: fake.fn, now: () => clock.t, crashSink: sink ?? undefined,
  });
  const post = (body: unknown, token: string | null = GOOD_TOKEN, ip = '10.0.0.5') =>
    handle(
      new Request('http://relay.test/v1/crash', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', ...(token ? { 'X-Plex-Token': token } : {}) },
        body: typeof body === 'string' ? body : JSON.stringify(body),
      }),
      ip,
    );
  const downloads = () =>
    handle(new Request('http://relay.test/v1/downloads', { headers: { 'X-Plex-Token': GOOD_TOKEN } }), '10.0.0.5');
  return { post, downloads, clock };
}

function memorySink() {
  const lines: CrashRecord[] = [];
  return Object.assign({ write: async (r: CrashRecord) => void lines.push(r) }, { lines });
}

describe('POST /v1/crash', () => {
  test('stores an accepted report scrubbed, without unknown fields or the token', async () => {
    const sink = memorySink();
    const res = await setup(sink).post(report);
    expect(res.status).toBe(202);
    expect(sink.lines.length).toBe(1);
    const stored = sink.lines[0]!;
    const text = JSON.stringify(stored);
    expect(text).not.toContain(GOOD_TOKEN);
    expect(text).not.toContain('secretTok123');
    expect(text).not.toContain('abcdef0123456789abcdef01');
    expect(text).not.toContain('dropped');
    expect(stored.user).toBe(hashToken(GOOD_TOKEN).slice(0, 12));
    expect(stored.exception.message).toBe('boom at https://x.test/a?X-Plex-Token=[redacted]');
    expect(stored.receivedAt).toBe('2026-12-08T12:00:00.000Z');
    expect(stored.screen).toBe('home');
    expect(stored.fatal).toBe(true);
  });

  test('needs a signed-in token', async () => {
    const sink = memorySink();
    expect((await setup(sink).post(report, null)).status).toBe(401);
    expect((await setup(sink).post(report, 'wrong')).status).toBe(401);
    expect(sink.lines.length).toBe(0);
  });

  test('over 64 KB is 413', async () => {
    const res = await setup().post({ ...report, stack: 'x'.repeat(70 * 1024) });
    expect(res.status).toBe(413);
  });

  test('bad JSON or shape is 400', async () => {
    const { post } = setup();
    expect((await post('{not json')).status).toBe(400);
    expect((await post([1, 2])).status).toBe(400);
    expect((await post({ ...report, fatal: 'yes' })).status).toBe(400);
    expect((await post({ ...report, at: 'yesterday' })).status).toBe(400);
    const { exception: _, ...noException } = report;
    expect((await post(noException)).status).toBe(400);
  });

  test('caps long strings and allows a missing screen', async () => {
    const sink = memorySink();
    const { screen: _, ...noScreen } = report;
    const res = await setup(sink).post({ ...noScreen, stack: 's'.repeat(40 * 1024) });
    expect(res.status).toBe(202);
    expect(sink.lines[0]!.stack.length).toBe(16 * 1024);
    expect(sink.lines[0]!.screen).toBeNull();
  });

  test('at most 10 reports an hour per user', async () => {
    const { post, clock } = setup();
    for (let i = 0; i < 10; i++) {
      expect((await post(report)).status).toBe(202);
      clock.t += 61_000; // stay under the router's 30 a minute
    }
    const limited = await post(report);
    expect(limited.status).toBe(429);
    expect(Number(limited.headers.get('retry-after'))).toBeGreaterThan(0);
    clock.t += 60 * 60 * 1000;
    expect((await post(report)).status).toBe(202);
  });

  test('a sink that cannot write is 503 and downloads still work', async () => {
    const { post, downloads } = setup({
      write: async () => Promise.reject(Object.assign(new Error('x'), { code: 'EACCES' })),
    });
    expect((await post(report)).status).toBe(503);
    expect((await downloads()).status).toBe(200);
    expect((await setup(null).post(report)).status).toBe(503);
  });
});

describe('file sink', () => {
  test('appends JSON lines and keeps one rotated file', async () => {
    const dir = await mkdtemp(join(tmpdir(), 'crash-'));
    try {
      const sink = createFileCrashSink(dir, 200);
      const line = { user: 'u', stack: 'x'.repeat(150) } as unknown as CrashRecord;
      await sink.write(line);
      await sink.write(line);
      await sink.write(line); // the file passed 200 bytes: rotated first
      const current = (await readFile(join(dir, 'crashes.jsonl'), 'utf8')).trim().split('\n');
      const old = (await readFile(join(dir, 'crashes.1.jsonl'), 'utf8')).trim().split('\n');
      expect(current.length).toBe(1);
      expect(old.length).toBe(2);
      for (let i = 0; i < 3; i++) await sink.write(line); // rotates again: still one old file
      expect((await readFile(join(dir, 'crashes.1.jsonl'), 'utf8')).trim().split('\n').length).toBe(2);
      expect(JSON.parse(current[0]!).user).toBe('u');
    } finally {
      await rm(dir, { recursive: true, force: true });
    }
  });

  test('an unwritable folder rejects', async () => {
    const dir = await mkdtemp(join(tmpdir(), 'crash-'));
    try {
      const notADir = join(dir, 'file');
      await writeFile(notADir, '');
      await expect(createFileCrashSink(notADir).write({} as CrashRecord)).rejects.toThrow();
    } finally {
      await rm(dir, { recursive: true, force: true });
    }
  });
});

describe('scrub', () => {
  test('removes token-looking values', () => {
    expect(scrub('GET /library?X-Plex-Token=abc123&x=1')).toBe('GET /library?X-Plex-Token=[redacted]&x=1');
    expect(scrub('url?token=zz9')).toBe('url?token=[redacted]');
    expect(scrub('{"authToken":"q1w2e3"}')).toBe('{"authToken":"[redacted]"}');
    expect(scrub('bad token abcdef0123456789ABCDEF')).toBe('bad token [redacted]');
    expect(scrub('at dev.wattz.plexui.data.AuthTokenRefresher.run(A.kt:3)')).toBe(
      'at dev.wattz.plexui.data.AuthTokenRefresher.run(A.kt:3)',
    );
  });
});
