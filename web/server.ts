import path from 'node:path';
import { existsSync, readFileSync, statSync } from 'node:fs';
import { createTmdbProxy, TMDB_PROXY_PREFIX } from './src/server/tmdbProxy';
import { RELAY_BODY_LIMIT, relayProxyMethod } from './src/server/relayProxy';
import { DOWNLOADS_PREFIX, downloadName } from './src/server/downloads';

const distDir = path.resolve(process.env.DIST_DIR ?? path.join(import.meta.dir, 'dist'));
const host = process.env.HOST ?? '127.0.0.1';
const port = Number(process.env.PORT ?? '18780');
// Optional downloads relay (see relay/). Unset or empty turns the /relay proxy off.
const relayUrl = (process.env.RELAY_URL ?? '').trim().replace(/\/+$/, '');
const RELAY_PATH = /^\/relay(\/v1\/[a-z0-9/_-]+)$/i;
// Optional folder served at /download/ (your TV APK, version.json and an install page). Unset turns it off.
const downloadDir = (process.env.DOWNLOAD_DIR ?? '').trim();

/** TMDB read token: env TMDB_READ_TOKEN, else TMDB_READ_TOKEN= in TMDB_TOKEN_FILE (no default). Never logged. */
function readTmdbToken(): string {
  const fromEnv = process.env.TMDB_READ_TOKEN?.trim();
  if (fromEnv) return fromEnv;
  const file = process.env.TMDB_TOKEN_FILE;
  if (!file) return '';
  try {
    const line = readFileSync(file, 'utf8').split(/\r?\n/).find((row) => row.startsWith('TMDB_READ_TOKEN='));
    return line?.slice('TMDB_READ_TOKEN='.length).trim().replace(/^["']|["']$/g, '') ?? '';
  } catch {
    return '';
  }
}
const tmdbProxy = createTmdbProxy({ token: readTmdbToken() });

/** Behind a local tunnel (such as Cloudflare) requests arrive from loopback; only then trust CF-Connecting-IP. */
function clientAddress(request: Request, peer: string | undefined): string {
  const loopback = peer === '127.0.0.1' || peer === '::1' || peer === '::ffff:127.0.0.1';
  return (loopback && request.headers.get('cf-connecting-ip')?.trim()) || peer || 'unknown';
}

const indexFile = path.join(distDir, 'index.html');
if (!existsSync(indexFile)) {
  console.error(`Missing build output at ${indexFile}. Run 'bun run build' first.`);
  process.exit(1);
}

const MIME_TYPES: Record<string, string> = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'application/javascript; charset=utf-8',
  '.mjs': 'application/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.svg': 'image/svg+xml',
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.webp': 'image/webp',
  '.ico': 'image/x-icon',
  '.ttf': 'font/ttf',
  '.woff2': 'font/woff2',
  '.wav': 'audio/wav',
};

function resolveAsset(pathname: string): string | null {
  const decoded = decodeURIComponent(pathname);
  const candidate = path.resolve(distDir, `.${decoded}`);
  if (!candidate.startsWith(distDir + path.sep) && candidate !== distDir) {
    return null;
  }
  if (existsSync(candidate) && statSync(candidate).isFile()) {
    return candidate;
  }
  return null;
}

function relayError(status: number, error: string): Response {
  return Response.json({ error }, { status, headers: { 'Cache-Control': 'no-store' } });
}

/**
 * Pass-through to the relay: GET, except POST to /v1/downloads/retry (small JSON body only).
 * Only X-Plex-Token goes upstream; it is never logged.
 */
async function proxyRelay(request: Request, relayPath: string): Promise<Response> {
  const method = relayProxyMethod(relayPath);
  if (request.method !== method) {
    return new Response('Method Not Allowed', { status: 405, headers: { Allow: method } });
  }
  if (!relayUrl) return relayError(503, 'relay not configured');
  let body: string | undefined;
  if (method === 'POST') {
    if (Number(request.headers.get('content-length') ?? 0) > RELAY_BODY_LIMIT) return relayError(413, 'body too large');
    body = await request.text();
    if (body.length > RELAY_BODY_LIMIT) return relayError(413, 'body too large');
  }
  const token = request.headers.get('x-plex-token');
  try {
    const upstream = await fetch(`${relayUrl}${relayPath}`, {
      method,
      body,
      headers: {
        Accept: 'application/json',
        ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}),
        ...(token ? { 'X-Plex-Token': token } : {}),
      },
      redirect: 'manual',
      signal: AbortSignal.timeout(8000),
    });
    const headers: Record<string, string> = {
      'Content-Type': upstream.headers.get('content-type') ?? 'application/json',
      'Cache-Control': 'no-store',
    };
    const retryAfter = upstream.headers.get('retry-after');
    if (retryAfter) headers['Retry-After'] = retryAfter;
    return new Response(upstream.body, { status: upstream.status, headers });
  } catch {
    return relayError(502, 'relay unreachable');
  }
}

const server = Bun.serve({
  hostname: host,
  port,
  fetch(request, server) {
    const relayRoute = new URL(request.url).pathname;
    if (relayRoute === TMDB_PROXY_PREFIX || relayRoute.startsWith(`${TMDB_PROXY_PREFIX}/`)) {
      return tmdbProxy(request, clientAddress(request, server.requestIP(request)?.address));
    }
    if (relayRoute === '/relay' || relayRoute.startsWith('/relay/')) {
      const match = RELAY_PATH.exec(relayRoute);
      return match?.[1] ? proxyRelay(request, match[1]) : relayError(404, 'not found');
    }
    if (request.method !== 'GET' && request.method !== 'HEAD') {
      return new Response('Method Not Allowed', { status: 405 });
    }
    if (relayRoute === DOWNLOADS_PREFIX || relayRoute.startsWith(`${DOWNLOADS_PREFIX}/`)) {
      if (relayRoute === DOWNLOADS_PREFIX) return Response.redirect(new URL(`${DOWNLOADS_PREFIX}/`, request.url), 301);
      const hit = downloadDir ? downloadName(relayRoute) : null;
      const file = hit ? path.join(path.resolve(downloadDir), hit.name) : '';
      if (!hit || !existsSync(file) || !statSync(file).isFile()) return new Response('Not Found', { status: 404 });
      return new Response(Bun.file(file), { headers: { 'Content-Type': hit.type, 'Cache-Control': 'no-cache' } });
    }
    const url = new URL(request.url);
    const asset = resolveAsset(url.pathname);
    const targetPath = asset ?? indexFile;
    const ext = path.extname(targetPath).toLowerCase();
    const contentType = MIME_TYPES[ext] ?? 'application/octet-stream';
    const isHashedAsset = url.pathname.startsWith('/assets/') && asset !== null;

    return new Response(Bun.file(targetPath), {
      headers: {
        'Content-Type': contentType,
        'Cache-Control': isHashedAsset ? 'public, max-age=31536000, immutable' : 'no-cache',
      },
    });
  },
});

console.log(`reelhouse-web listening on http://${server.hostname}:${server.port}`);
