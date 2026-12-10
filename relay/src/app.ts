import { createAuth, createRateLimiter, hashToken } from './auth.ts';
import { json, type AuthedContext } from './http.ts';
import { createCrashHandler, type CrashSink } from './crash.ts';
import { buildItems } from './normalize.ts';
import { createRetryHandler } from './retry.ts';
import type { DownloadsResponse } from './types.ts';
import { fetchSnapshot, type FetchFn, type UpstreamConfig } from './upstream.ts';

export interface RelayOptions {
  upstream: UpstreamConfig;
  machineId: string;
  version: string;
  clientId?: string;
  fetchFn?: FetchFn;
  now?: () => number;
  /** Where TV crash reports go (POST /v1/crash). Omitted: the route answers 503. */
  crashSink?: CrashSink;
}

const POLL_MS = 5000;
const REQUESTS_PER_TOKEN_PER_MIN = 30;
const FAILED_AUTH_PER_IP_PER_MIN = 20;

/** The relay as a plain request handler, so tests can drive it without a socket. */
export function createRelay(options: RelayOptions) {
  const fetchFn = options.fetchFn ?? ((input, init) => fetch(input, init));
  const now = options.now ?? Date.now;
  const verify = createAuth({
    machineId: options.machineId,
    clientId: options.clientId ?? 'reelhouse-relay',
    fetchFn,
    now,
  });
  const perToken = createRateLimiter(REQUESTS_PER_TOKEN_PER_MIN, now);
  const failedPerIp = createRateLimiter(FAILED_AUTH_PER_IP_PER_MIN, now);
  const titleCache = new Map<string, { title: string; year?: number }>();

  // One shared poll for every viewer: at most one upstream round every POLL_MS.
  let cached: { at: number; body: DownloadsResponse } | undefined;
  let inFlight: Promise<DownloadsResponse> | undefined;

  async function poll(): Promise<DownloadsResponse> {
    const at = now();
    const { snapshot, warnings } = await fetchSnapshot(options.upstream, fetchFn, new Date(at), titleCache);
    const body = { updatedAt: new Date(at).toISOString(), items: buildItems(snapshot, new Date(at)), warnings };
    cached = { at, body };
    return body;
  }

  function downloads(): Promise<DownloadsResponse> {
    if (cached && now() - cached.at < POLL_MS) return Promise.resolve(cached.body);
    inFlight ??= poll().finally(() => {
      inFlight = undefined;
    });
    return inFlight;
  }

  const crash = createCrashHandler({ sink: options.crashSink, now });
  const retry = createRetryHandler({
    upstream: options.upstream,
    fetchFn,
    now,
    downloads: () => downloads(),
    // After a retry the next GET polls again, so the new state shows at once.
    invalidate: () => { cached = undefined; },
  });

  // Signed-in POST routes. Each handler owns its own body parsing, limits and replies.
  const postRoutes: Record<string, (request: Request, ctx: AuthedContext) => Promise<Response>> = {
    '/v1/crash': crash,
    '/v1/downloads/retry': retry,
  };

  return async function handle(request: Request, ip: string): Promise<Response> {
    const { pathname } = new URL(request.url);
    const postRoute = postRoutes[pathname];
    if (pathname === '/v1/health' && request.method === 'GET') return json(200, { ok: true, version: options.version });
    if (pathname !== '/v1/downloads' && !postRoute) return json(404, { error: 'not found' });
    if (request.method !== (postRoute ? 'POST' : 'GET')) return json(405, { error: 'method not allowed' });

    const token = request.headers.get('x-plex-token')?.trim();
    if (!token) return json(401, { error: 'sign in to Plex first' });

    // An address that keeps sending bad tokens is turned away before plex.tv is asked again.
    const blocked = failedPerIp(ip, false);
    if (blocked) return json(429, { error: 'too many requests' }, { 'Retry-After': String(blocked) });

    const verdict = await verify(token);
    if (verdict === 'unavailable') return json(503, { error: 'cannot reach plex.tv to check your sign-in' });
    if (verdict === 'denied') {
      failedPerIp(ip);
      return json(401, { error: 'this Plex account cannot see this server' });
    }

    const tokenHash = hashToken(token);
    const wait = perToken(tokenHash);
    if (wait) return json(429, { error: 'too many requests' }, { 'Retry-After': String(wait) });

    if (postRoute) return postRoute(request, { tokenHash, ip, now });
    return json(200, await downloads());
  };
}

/**
 * Client address for rate limiting. Behind the Cloudflare tunnel every request arrives from
 * loopback, so only then is CF-Connecting-IP trusted; a LAN client cannot spoof it.
 */
export function clientIp(request: Request, peer: string | undefined): string {
  const loopback = peer === '127.0.0.1' || peer === '::1' || peer === '::ffff:127.0.0.1';
  const forwarded = request.headers.get('cf-connecting-ip')?.trim();
  if (loopback && forwarded) return forwarded;
  return peer ?? 'unknown';
}
