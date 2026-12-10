import pkg from '../package.json' with { type: 'json' };
import { clientIp, createRelay } from './app.ts';
import { createFileCrashSink } from './crash.ts';
import type { Service } from './upstream.ts';

function service(name: string): Service | undefined {
  const url = process.env[`${name}_URL`]?.trim();
  const key = process.env[`${name}_KEY`]?.trim();
  if (url && key) return { url, key };
  console.warn(`${name} is not configured; its downloads are skipped.`);
  return undefined;
}

const machineId = process.env.PLEX_MACHINE_ID?.trim();
if (!machineId) {
  console.error('PLEX_MACHINE_ID is required.');
  process.exit(1);
}

const handle = createRelay({
  upstream: { radarr: service('RADARR'), sonarr: service('SONARR'), overseerr: service('OVERSEERR') },
  machineId,
  version: pkg.version,
  // TV crash reports. An unwritable folder only makes POST /v1/crash answer 503.
  crashSink: createFileCrashSink(process.env.CRASH_DIR?.trim() || '/data'),
});

const server = Bun.serve({
  hostname: process.env.HOST ?? '0.0.0.0',
  port: Number(process.env.PORT ?? '8790'),
  async fetch(request, srv) {
    const started = performance.now();
    const response = await handle(request, clientIp(request, srv.requestIP(request)?.address));
    // Method, path and status only: never headers or query strings.
    const ms = Math.round(performance.now() - started);
    console.log(`${request.method} ${new URL(request.url).pathname} ${response.status} ${ms}ms`);
    return response;
  },
});

console.log(`reelhouse-relay ${pkg.version} listening on ${server.hostname}:${server.port}`);
