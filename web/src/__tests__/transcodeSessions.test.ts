import { beforeEach, describe, expect, it } from 'vitest';
import {
  forgetTranscodeSession,
  rememberedTranscodeSessions,
  rememberTranscodeSession,
  PlaybackQueue,
} from '../data/transcodeSessions';
import { PlexServerApi } from '../data/plexServerApi';

function memoryStorage(): Storage {
  const data = new Map<string, string>();
  return {
    get length() {
      return data.size;
    },
    clear: () => data.clear(),
    getItem: (key) => data.get(key) ?? null,
    key: (index) => Array.from(data.keys())[index] ?? null,
    removeItem: (key) => void data.delete(key),
    setItem: (key, value) => void data.set(key, value),
  };
}

describe('transcode session tracking', () => {
  beforeEach(() => {
    Object.defineProperty(globalThis, 'window', {
      value: { localStorage: memoryStorage() },
      configurable: true,
    });
  });

  it('remembers sessions per server and forgets stopped ones', () => {
    rememberTranscodeSession('https://a', 's1');
    rememberTranscodeSession('https://a', 's2');
    rememberTranscodeSession('https://b', 's3');
    forgetTranscodeSession('s1');
    expect(rememberedTranscodeSessions('https://a')).toEqual(['s2']);
    expect(rememberedTranscodeSessions('https://b')).toEqual(['s3']);
  });

  it('keeps only the most recent sessions', () => {
    for (let i = 0; i < 15; i++) rememberTranscodeSession('https://a', `s${i}`);
    expect(rememberedTranscodeSessions('https://a')).toHaveLength(10);
    expect(rememberedTranscodeSessions('https://a')[9]).toBe('s14');
  });

  it('awaits stop before issuing the next decision and removes an expired session', async () => {
    const server = { id: 'test', name: 'Test Plex', baseUrl: 'https://plex.example', accessToken: 'fake-token' };
    const events: string[] = [];
    let answerStop: (response: Response) => void = () => {};
    const stop = new Promise<Response>((resolve) => { answerStop = resolve; });
    const api = new PlexServerApi({
      fetchFn: async (input, init) => {
        const url = new URL(String(input));
        events.push(url.pathname.split('/').at(-1)!);
        expect(new Headers(init?.headers).get('X-Plex-Session-Identifier')).toBe(url.searchParams.get('session'));
        return url.pathname.endsWith('/stop') ? stop : Response.json({ MediaContainer: { transcodeDecisionCode: 1001 } });
      },
    });
    rememberTranscodeSession(server.baseUrl, 'old');
    const queue = new PlaybackQueue();
    const cleanup = queue.run(() => api.stopTranscode(server, 'client', 'old'));
    const next = queue.run(async () => { await api.fetchTranscodeDecision(server, 'client', '789', 123_000, 'new'); });
    await Promise.resolve();
    expect(events).toEqual(['stop']);
    answerStop(new Response(null, { status: 404 }));
    await Promise.all([cleanup, next]);
    expect(events).toEqual(['stop', 'decision']);
    expect(rememberedTranscodeSessions(server.baseUrl)).toEqual(['new']);
  });

  it('keeps an unreachable session for launch cleanup and rejects a failed decision', async () => {
    const server = { id: 'test', name: 'Test Plex', baseUrl: 'https://plex.example', accessToken: 'fake-token' };
    const api = new PlexServerApi({
      fetchFn: async (input) => String(input).includes('/decision?')
        ? Response.json({ MediaContainer: { generalDecisionCode: 2000 } })
        : new Response(null, { status: 503 }),
    });
    await expect(api.fetchTranscodeDecision(server, 'client', '789', 0, 'refused')).rejects.toThrow();
    await api.stopLeftoverTranscodes(server, 'client');
    expect(rememberedTranscodeSessions(server.baseUrl)).toEqual(['refused']);
  });
});
