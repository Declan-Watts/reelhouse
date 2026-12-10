import { json, type AuthedContext } from './http.ts';
import { retryTargetsFor } from './normalize.ts';
import type { DownloadsResponse, RetryTarget } from './types.ts';
import { sendUpstream, type FetchFn, type UpstreamConfig } from './upstream.ts';

const WINDOW_MS = 10 * 60 * 1000;
const PER_TOKEN = 5;
const MAX_IDS = 100;
const MAX_ID_LENGTH = 200;
/** Room for 100 ids of 200 chars plus JSON. Keep web/src/data/downloads.ts RELAY_BODY_LIMIT in step. */
const MAX_BODY = 24 * 1024;
const LIMIT_KEYS = 5000;

/**
 * POST /v1/downloads/retry `{ id }` or `{ ids: [...] }`: try failed downloads again. Each item must
 * be failed in the shared snapshot. Radarr/Sonarr: remove and blocklist the queue record(s), then
 * search again. Overseerr: retry the request. One retry per item per 10 minutes for everyone, and
 * five calls per user (a call with many ids counts once).
 */
export function createRetryHandler(options: {
  upstream: UpstreamConfig;
  fetchFn: FetchFn;
  now: () => number;
  downloads: () => Promise<DownloadsResponse>;
  /** Drops the cached snapshot so the next GET polls again. */
  invalidate?: () => void;
}) {
  const itemUntil = new Map<string, number>();
  const tokenWindows = new Map<string, { count: number; resetAt: number }>();
  const waitSeconds = (until: number, t: number) => String(Math.max(1, Math.ceil((until - t) / 1000)));

  return async (request: Request, ctx: AuthedContext): Promise<Response> => {
    const ids = await readIds(request);
    if (!ids) return json(400, { error: 'send { "id": "<download id>" } or { "ids": [...] }' });

    const body = await options.downloads();
    const targets = retryTargetsFor(body.items);
    const byId = new Map(body.items.map((i) => [i.id, i]));

    // No await from here until the limits are taken, so two calls at once cannot both pass.
    const t = ctx.now();
    const picked: { id: string; target: RetryTarget }[] = [];
    let found = 0;
    let busyUntil: number | undefined;
    for (const id of ids) {
      const item = byId.get(id);
      if (!item) continue;
      found += 1;
      const target = targets.get(id);
      if (item.state !== 'failed' || !target) continue;
      const until = itemUntil.get(id);
      if (until !== undefined && until > t) {
        busyUntil = Math.min(busyUntil ?? until, until);
        continue;
      }
      picked.push({ id, target });
    }
    if (picked.length === 0) {
      if (found === 0) return json(404, { error: 'download not found' });
      if (busyUntil !== undefined) {
        return json(429, { error: 'already trying again' }, { 'Retry-After': waitSeconds(busyUntil, t) });
      }
      return json(409, { error: 'only failed downloads can be tried again' });
    }

    let window = tokenWindows.get(ctx.tokenHash);
    if (!window || window.resetAt <= t) {
      if (tokenWindows.size >= LIMIT_KEYS) tokenWindows.clear();
      window = { count: 0, resetAt: t + WINDOW_MS };
      tokenWindows.set(ctx.tokenHash, window);
    }
    if (window.count >= PER_TOKEN) {
      return json(429, { error: 'too many tries' }, { 'Retry-After': waitSeconds(window.resetAt, t) });
    }
    window.count += 1;
    if (itemUntil.size >= LIMIT_KEYS) for (const [k, until] of itemUntil) if (until <= t) itemUntil.delete(k);
    for (const { id } of picked) itemUntil.set(id, t + WINDOW_MS);

    const done = new Set<string>();
    try {
      for (const batch of batches(picked)) {
        await batch.send(options.upstream, options.fetchFn);
        for (const id of batch.ids) done.add(id);
      }
    } catch {
      // Items that did not get through may be tried again; the per-user count stays.
      for (const { id } of picked) if (!done.has(id)) itemUntil.delete(id);
      return json(502, { error: 'could not reach the download service' });
    }
    options.invalidate?.();
    return json(202, { ok: true, count: picked.length });
  };
}

async function readIds(request: Request): Promise<string[] | undefined> {
  if (Number(request.headers.get('content-length') ?? 0) > MAX_BODY) return undefined;
  try {
    const text = await request.text();
    if (text.length > MAX_BODY) return undefined;
    const parsed = JSON.parse(text) as { id?: unknown; ids?: unknown } | null;
    const raw = parsed?.ids !== undefined ? parsed.ids : [parsed?.id];
    if (!Array.isArray(raw) || raw.length === 0 || raw.length > MAX_IDS) return undefined;
    const valid = raw.every((id) => typeof id === 'string' && id.length > 0 && id.length <= MAX_ID_LENGTH);
    return valid ? [...new Set(raw as string[])] : undefined;
  } catch {
    return undefined;
  }
}

interface Batch {
  ids: string[];
  send: (upstream: UpstreamConfig, fetchFn: FetchFn) => Promise<void>;
}

/**
 * Groups the upstream calls: one Radarr MoviesSearch and one Sonarr EpisodeSearch for all items,
 * one Overseerr retry per request id. Queue records are still deleted one by one.
 * Uses the service API keys only; the Plex token never goes upstream.
 */
function batches(picked: { id: string; target: RetryTarget }[]): Batch[] {
  const radarr = { ids: [] as string[], queueIds: [] as number[], movieIds: [] as number[] };
  const sonarr = { ids: [] as string[], queueIds: [] as number[], episodeIds: [] as number[] };
  const requests = new Map<number, string[]>();
  for (const { id, target } of picked) {
    if (target.source === 'overseerr') {
      requests.set(target.requestId, [...(requests.get(target.requestId) ?? []), id]);
    } else if (target.source === 'radarr') {
      radarr.ids.push(id);
      radarr.queueIds.push(...target.queueIds);
      radarr.movieIds.push(target.movieId);
    } else {
      sonarr.ids.push(id);
      sonarr.queueIds.push(...target.queueIds);
      sonarr.episodeIds.push(...target.episodeIds);
    }
  }
  const unique = (values: number[]) => [...new Set(values)];
  const out: Batch[] = [];
  if (radarr.ids.length > 0) {
    out.push({
      ids: radarr.ids,
      send: (upstream, fetchFn) => arrRetry('radarr', upstream.radarr, unique(radarr.queueIds), fetchFn,
        { name: 'MoviesSearch', movieIds: unique(radarr.movieIds) }),
    });
  }
  if (sonarr.ids.length > 0) {
    const episodeIds = unique(sonarr.episodeIds);
    out.push({
      ids: sonarr.ids,
      send: (upstream, fetchFn) => arrRetry('sonarr', upstream.sonarr, unique(sonarr.queueIds), fetchFn,
        episodeIds.length > 0 ? { name: 'EpisodeSearch', episodeIds } : undefined),
    });
  }
  for (const [requestId, ids] of requests) {
    out.push({
      ids,
      send: async (upstream, fetchFn) => {
        if (!upstream.overseerr) throw new Error('Overseerr is not configured');
        await sendUpstream(upstream.overseerr, 'POST', `/api/v1/request/${requestId}/retry`, fetchFn);
      },
    });
  }
  return out;
}

async function arrRetry(
  name: string,
  service: UpstreamConfig['radarr'],
  queueIds: number[],
  fetchFn: FetchFn,
  command: unknown,
): Promise<void> {
  if (!service) throw new Error(`${name} is not configured`);
  for (const queueId of queueIds) {
    await sendUpstream(service, 'DELETE', `/api/v3/queue/${queueId}?removeFromClient=true&blocklist=true`, fetchFn);
  }
  if (command !== undefined) await sendUpstream(service, 'POST', '/api/v3/command', fetchFn, command);
}
