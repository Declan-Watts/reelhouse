import type {
  ArrHistoryRecord,
  ArrPage,
  ArrQueueRecord,
  SeerrPage,
  SeerrRequest,
  SeerrTitle,
  Snapshot,
} from './types.ts';

export interface Service {
  url: string;
  key: string;
}

export interface UpstreamConfig {
  radarr?: Service;
  sonarr?: Service;
  overseerr?: Service;
}

export type FetchFn = (input: string, init?: RequestInit) => Promise<Response>;

const TIMEOUT_MS = 4000;
const MAX_TITLE_LOOKUPS = 20;
const TITLE_CACHE_LIMIT = 1000;

async function getJson<T>(service: Service, path: string, fetchFn: FetchFn): Promise<T> {
  const response = await fetchFn(`${service.url.replace(/\/+$/, '')}${path}`, {
    headers: { 'X-Api-Key': service.key, Accept: 'application/json' },
    signal: AbortSignal.timeout(TIMEOUT_MS),
  });
  if (!response.ok) throw new Error(`HTTP ${response.status}`);
  return (await response.json()) as T;
}

/** One write call (used by "try again"). Throws on a non-2xx answer; a DELETE of a record already gone is fine. */
export async function sendUpstream(
  service: Service,
  method: 'DELETE' | 'POST',
  path: string,
  fetchFn: FetchFn,
  body?: unknown,
): Promise<void> {
  const response = await fetchFn(`${service.url.replace(/\/+$/, '')}${path}`, {
    method,
    headers: {
      'X-Api-Key': service.key,
      Accept: 'application/json',
      ...(body === undefined ? {} : { 'Content-Type': 'application/json' }),
    },
    body: body === undefined ? undefined : JSON.stringify(body),
    signal: AbortSignal.timeout(TIMEOUT_MS),
  });
  if (!response.ok && !(method === 'DELETE' && response.status === 404)) throw new Error(`HTTP ${response.status}`);
}

/**
 * Polls Radarr, Sonarr and Overseerr in parallel. A failing upstream leaves its fields undefined
 * and adds a warning; the others still count.
 */
export async function fetchSnapshot(
  config: UpstreamConfig,
  fetchFn: FetchFn,
  now: Date,
  titleCache: Map<string, { title: string; year?: number }>,
): Promise<{ snapshot: Snapshot; warnings: string[] }> {
  const since = encodeURIComponent(new Date(now.getTime() - 24 * 60 * 60 * 1000).toISOString());
  const warnings = new Set<string>();
  const call = async <T>(name: string, service: Service | undefined, path: string): Promise<T | undefined> => {
    if (!service) return undefined;
    try {
      return await getJson<T>(service, path, fetchFn);
    } catch {
      warnings.add(`${name} is not responding`);
      return undefined;
    }
  };

  const queue = '/api/v3/queue?page=1&pageSize=200';
  const history = `/api/v3/history/since?date=${since}&eventType=downloadFolderImported`;
  const requests = '/api/v1/request?take=100&skip=0&sort=added';
  const [radarrQueue, sonarrQueue, radarrHistory, sonarrHistory, pending, approved, failed] = await Promise.all([
    call<ArrPage<ArrQueueRecord>>('Radarr', config.radarr, `${queue}&includeMovie=true`),
    call<ArrPage<ArrQueueRecord>>('Sonarr', config.sonarr, `${queue}&includeSeries=true&includeEpisode=true`),
    call<ArrHistoryRecord[]>('Radarr', config.radarr, `${history}&includeMovie=true`),
    call<ArrHistoryRecord[]>('Sonarr', config.sonarr, `${history}&includeSeries=true&includeEpisode=true`),
    call<SeerrPage>('Overseerr', config.overseerr, `${requests}&filter=pending`),
    call<SeerrPage>('Overseerr', config.overseerr, `${requests}&filter=approved`),
    // Failed requests show as failed items so anyone can Try again.
    call<SeerrPage>('Overseerr', config.overseerr, `${requests}&filter=failed`),
  ]);

  const allRequests =
    pending || approved || failed
      ? [...(pending?.results ?? []), ...(approved?.results ?? []), ...(failed?.results ?? [])]
      : undefined;
  if (config.overseerr && allRequests) {
    await lookUpTitles(config.overseerr, allRequests, fetchFn, titleCache);
  }

  return {
    snapshot: {
      radarrQueue: radarrQueue?.records,
      sonarrQueue: sonarrQueue?.records,
      radarrHistory: Array.isArray(radarrHistory) ? radarrHistory : undefined,
      sonarrHistory: Array.isArray(sonarrHistory) ? sonarrHistory : undefined,
      requests: allRequests,
      requestTitles: titleCache,
    },
    warnings: [...warnings],
  };
}

/** Overseerr requests carry ids only. Titles come from its TMDB proxy and are cached for the process life. */
async function lookUpTitles(
  overseerr: Service,
  requests: SeerrRequest[],
  fetchFn: FetchFn,
  cache: Map<string, { title: string; year?: number }>,
): Promise<void> {
  const wanted = new Set<string>();
  for (const r of requests) {
    if (r.media?.tmdbId && r.media.status !== 5) wanted.add(`${r.type}:${r.media.tmdbId}`);
  }
  const missing = [...wanted].filter((k) => !cache.has(k)).slice(0, MAX_TITLE_LOOKUPS);
  await Promise.all(
    missing.map(async (key) => {
      const [type, tmdb] = key.split(':');
      try {
        const info = await getJson<SeerrTitle>(overseerr, `/api/v1/${type === 'tv' ? 'tv' : 'movie'}/${tmdb}`, fetchFn);
        const title = info.title ?? info.name;
        if (!title) return;
        const year = Number((info.releaseDate ?? info.firstAirDate ?? '').slice(0, 4)) || undefined;
        if (cache.size >= TITLE_CACHE_LIMIT) cache.clear();
        cache.set(key, { title, year });
      } catch {
        // The item falls back to "Unknown title"; the next poll retries.
      }
    }),
  );
}
