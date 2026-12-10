import type { FetchFn } from './upstream.ts';

export type Verdict = 'ok' | 'denied' | 'unavailable';

const OK_TTL_MS = 10 * 60 * 1000;
const DENIED_TTL_MS = 60 * 1000;
const CACHE_LIMIT = 1000;
const PLEX_TIMEOUT_MS = 5000;

export function hashToken(token: string): string {
  return new Bun.CryptoHasher('sha256').update(token).digest('hex');
}

/**
 * A token is allowed when plex.tv accepts it and lists the relay's own server among its resources.
 * Results are cached by token hash; the token itself is never stored or logged.
 */
export function createAuth(options: { machineId: string; clientId: string; fetchFn: FetchFn; now: () => number }) {
  const cache = new Map<string, { verdict: Verdict; until: number }>();

  async function plex(path: string, token: string): Promise<Response> {
    return options.fetchFn(`https://plex.tv${path}`, {
      headers: {
        Accept: 'application/json',
        'X-Plex-Token': token,
        'X-Plex-Client-Identifier': options.clientId,
        'X-Plex-Product': 'Reelhouse Relay',
      },
      signal: AbortSignal.timeout(PLEX_TIMEOUT_MS),
    });
  }

  async function check(token: string): Promise<Verdict> {
    try {
      const user = await plex('/api/v2/user', token);
      if (user.status === 401 || user.status === 403) return 'denied';
      if (!user.ok) return 'unavailable';
      const resources = await plex('/api/v2/resources?includeHttps=1', token);
      if (resources.status === 401 || resources.status === 403) return 'denied';
      if (!resources.ok) return 'unavailable';
      const list = (await resources.json()) as { clientIdentifier?: string }[];
      return Array.isArray(list) && list.some((r) => r.clientIdentifier === options.machineId) ? 'ok' : 'denied';
    } catch {
      return 'unavailable';
    }
  }

  return async function verify(token: string): Promise<Verdict> {
    const key = hashToken(token);
    const now = options.now();
    const hit = cache.get(key);
    if (hit && hit.until > now) return hit.verdict;

    const verdict = await check(token);
    if (verdict !== 'unavailable') {
      if (cache.size >= CACHE_LIMIT) {
        for (const [k, v] of cache) if (v.until <= now) cache.delete(k);
        if (cache.size >= CACHE_LIMIT) cache.clear();
      }
      cache.set(key, { verdict, until: now + (verdict === 'ok' ? OK_TTL_MS : DENIED_TTL_MS) });
    }
    return verdict;
  };
}

/** Fixed one-minute windows per key. Returns seconds to wait, or 0 when allowed. `count: false` only looks. */
export function createRateLimiter(limit: number, now: () => number) {
  const windows = new Map<string, { count: number; resetAt: number }>();
  return function take(key: string, count = true): number {
    const t = now();
    let w = windows.get(key);
    if (!w || w.resetAt <= t) {
      if (windows.size > 5000) windows.clear();
      w = { count: 0, resetAt: t + 60_000 };
      windows.set(key, w);
    }
    if (count) w.count += 1;
    return w.count > limit || (!count && w.count >= limit) ? Math.ceil((w.resetAt - t) / 1000) : 0;
  };
}
