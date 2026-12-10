/**
 * Same-origin TMDB proxy used by web/server.ts. The browser never sees the read token:
 * GET /tmdb/3/<allowed path>?<query> goes to api.themoviedb.org with the Bearer header added here.
 * Only allowlisted paths pass, incoming headers are dropped, and 200 bodies are cached in a small LRU.
 */

export const TMDB_API_ORIGIN = 'https://api.themoviedb.org';
export const TMDB_PROXY_PREFIX = '/tmdb';
const ALLOWED_PATHS = [/^\/3\/discover\/(movie|tv)$/, /^\/3\/genre\/(movie|tv)\/list$/];
const BLOCKED_PARAMS = new Set(['api_key', 'session_id', 'guest_session_id']);

export interface TmdbProxyOptions {
  /** Empty token turns the feature off: every /tmdb request answers 404. */
  token: string;
  fetchFn?: typeof fetch;
  now?: () => number;
  timeoutMs?: number;
  ttlMs?: number;
  maxEntries?: number;
  /** Uncached upstream calls allowed per client address per minute (the site is public). */
  perClientPerMin?: number;
}

interface CacheEntry { body: string; contentType: string; storedAtMs: number }

function json(status: number, error: string, extra: Record<string, string> = {}): Response {
  return Response.json({ error }, { status, headers: { 'Cache-Control': 'no-store', ...extra } });
}

export function isAllowedTmdbPath(path: string): boolean {
  return ALLOWED_PATHS.some((pattern) => pattern.test(path));
}

/** Stable upstream query: blocked keys dropped, keys sorted so equal requests share a cache entry. */
export function normalizeTmdbQuery(search: string): string {
  const params = new URLSearchParams(search);
  const entries = [...params.entries()]
    .filter(([key]) => !BLOCKED_PARAMS.has(key.toLowerCase()))
    .sort(([a, av], [b, bv]) => (a === b ? av.localeCompare(bv) : a.localeCompare(b)));
  return new URLSearchParams(entries).toString();
}

export function createTmdbProxy(options: TmdbProxyOptions) {
  const token = options.token.trim();
  const fetchFn = options.fetchFn ?? fetch;
  const now = options.now ?? (() => Date.now());
  const timeoutMs = options.timeoutMs ?? 4000;
  const ttlMs = options.ttlMs ?? 10 * 60 * 1000;
  const maxEntries = options.maxEntries ?? 200;
  const cache = new Map<string, CacheEntry>();
  const perClientPerMin = options.perClientPerMin ?? 120;
  const windows = new Map<string, { resetAt: number; count: number }>();
  /** True when this client has used its uncached calls for the current minute. */
  const overLimit = (client: string): boolean => {
    const t = now();
    let w = windows.get(client);
    if (!w || w.resetAt <= t) {
      if (windows.size > 5000) windows.clear();
      w = { resetAt: t + 60_000, count: 0 };
      windows.set(client, w);
    }
    w.count += 1;
    return w.count > perClientPerMin;
  };

  return async function handle(request: Request, client = 'local'): Promise<Response> {
    if (!token) return json(404, 'not found');
    const url = new URL(request.url);
    if (!url.pathname.startsWith(`${TMDB_PROXY_PREFIX}/`)) return json(404, 'not found');
    if (request.method !== 'GET') {
      return new Response('Method Not Allowed', { status: 405, headers: { Allow: 'GET' } });
    }
    const path = url.pathname.slice(TMDB_PROXY_PREFIX.length);
    if (!isAllowedTmdbPath(path)) return json(404, 'not found');

    const query = normalizeTmdbQuery(url.search);
    const key = query ? `${path}?${query}` : path;
    const cached = cache.get(key);
    if (cached && now() - cached.storedAtMs < ttlMs) {
      cache.delete(key);
      cache.set(key, cached);
      return new Response(cached.body, { status: 200, headers: { 'Content-Type': cached.contentType, 'Cache-Control': 'no-store' } });
    }
    if (cached) cache.delete(key);

    if (overLimit(client)) return json(429, 'too many requests', { 'Retry-After': '60' });
    try {
      const upstream = await fetchFn(`${TMDB_API_ORIGIN}${key}`, {
        method: 'GET',
        headers: { Accept: 'application/json', Authorization: `Bearer ${token}` },
        redirect: 'manual',
        signal: AbortSignal.timeout(timeoutMs),
      });
      const contentType = upstream.headers.get('content-type') ?? 'application/json';
      const body = await upstream.text();
      if (upstream.status === 200) {
        cache.set(key, { body, contentType, storedAtMs: now() });
        while (cache.size > maxEntries) {
          const oldest = cache.keys().next().value;
          if (oldest === undefined) break;
          cache.delete(oldest);
        }
        return new Response(body, { status: 200, headers: { 'Content-Type': contentType, 'Cache-Control': 'no-store' } });
      }
      const retryAfter = upstream.headers.get('retry-after');
      return json(upstream.status >= 400 ? upstream.status : 502, 'tmdb error', retryAfter ? { 'Retry-After': retryAfter } : {});
    } catch {
      return json(502, 'tmdb unreachable');
    }
  };
}
