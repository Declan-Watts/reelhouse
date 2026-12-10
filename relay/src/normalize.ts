import type {
  ArrEpisode,
  ArrHistoryRecord,
  ArrMovie,
  ArrQueueRecord,
  ArrSeries,
  DownloadItem,
  DownloadState,
  RetryTarget,
  SeerrRequest,
  SeerrUser,
  Snapshot,
} from './types.ts';

const READY_WINDOW_MS = 24 * 60 * 60 * 1000;
const IMPORTED = 'downloadfolderimported';
const SEERR_PENDING = 1;
const SEERR_APPROVED = 2;
const SEERR_FAILED = 4;
const MEDIA_AVAILABLE = 5;

const STATE_ORDER: DownloadState[] = [
  'downloading', 'importing', 'queued', 'paused', 'searching', 'requested', 'failed', 'ready',
];

/** Server-only "try again" targets for the failed items of one buildItems list (see retryTargetsFor). */
const retryTargets = new WeakMap<DownloadItem[], Map<string, RetryTarget>>();

/** The upstream ids behind each failed item of a list buildItems returned. Never leaves the relay. */
export function retryTargetsFor(items: DownloadItem[]): Map<string, RetryTarget> {
  return retryTargets.get(items) ?? new Map();
}

/** Turns one poll of every upstream into the public item list. Pure: no I/O, no clock. */
export function buildItems(snapshot: Snapshot, now: Date): DownloadItem[] {
  const nowIso = now.toISOString();
  const items = new Map<string, DownloadItem>();
  const targets = new Map<string, RetryTarget>();
  const add = (item: DownloadItem, target?: RetryTarget) => {
    if (items.has(item.id)) return;
    items.set(item.id, item);
    if (target && item.state === 'failed') targets.set(item.id, target);
  };

  for (const r of snapshot.radarrQueue ?? []) {
    if (!r.movie) continue;
    const target: RetryTarget | undefined =
      r.movieId !== undefined ? { source: 'radarr', queueIds: [r.id], movieId: r.movieId } : undefined;
    add({ ...movieBase(r.movie, r.movieId), ...queueProgress(r, now), updatedAt: queueTime(r, nowIso) }, target);
  }

  for (const group of groupEpisodes(snapshot.sonarrQueue ?? [])) {
    const first = group[0]!;
    const target: RetryTarget = {
      source: 'sonarr',
      queueIds: group.map((r) => r.id),
      episodeIds: group.flatMap((r) => (r.episodeId !== undefined ? [r.episodeId] : [])),
    };
    add({ ...episodeBase(first, group.length > 1), ...queueProgress(first, now), updatedAt: queueTime(first, nowIso) }, target);
  }

  const since = now.getTime() - READY_WINDOW_MS;
  const recent = (h: ArrHistoryRecord) =>
    h.eventType?.toLowerCase() === IMPORTED && h.date !== undefined && Date.parse(h.date) >= since;
  const newestFirst = (a: ArrHistoryRecord, b: ArrHistoryRecord) => Date.parse(b.date!) - Date.parse(a.date!);

  for (const h of (snapshot.radarrHistory ?? []).filter(recent).sort(newestFirst)) {
    if (h.movie) add({ ...movieBase(h.movie, h.movieId), state: 'ready', updatedAt: h.date! });
  }
  for (const group of groupEpisodes((snapshot.sonarrHistory ?? []).filter(recent).sort(newestFirst))) {
    const first = group[0]!;
    add({ ...episodeBase(first, group.length > 1), state: 'ready', updatedAt: first.date! });
  }

  const tracked = [...items.values()];
  for (const request of snapshot.requests ?? []) {
    for (const item of requestItems(request, snapshot, tracked, nowIso)) add(item, { source: 'overseerr', requestId: request.id });
  }

  const list = [...items.values()].sort(
    (a, b) => STATE_ORDER.indexOf(a.state) - STATE_ORDER.indexOf(b.state) || b.updatedAt.localeCompare(a.updatedAt),
  );
  retryTargets.set(list, targets);
  return list;
}

type Base = Pick<DownloadItem, 'id' | 'kind' | 'title' | 'year' | 'season' | 'episode' | 'episodeTitle' | 'guids'>;
type Progress = Pick<DownloadItem, 'state' | 'progress' | 'sizeBytes' | 'sizeLeftBytes' | 'etaSeconds' | 'message'>;

function movieBase(movie: ArrMovie, movieId: number | undefined): Base {
  const ref = movie.tmdbId ? `tmdb:${movie.tmdbId}` : `radarr:${movieId}`;
  return {
    id: `movie:${ref}`,
    kind: 'movie',
    title: movie.title ?? 'Unknown title',
    year: movie.year || undefined,
    guids: guids(movie.tmdbId, undefined, movie.imdbId),
  };
}

type EpisodeRecord = Pick<ArrQueueRecord, 'id' | 'seriesId' | 'seasonNumber' | 'downloadId'> & {
  series?: ArrSeries;
  episode?: ArrEpisode;
};

function episodeBase(r: EpisodeRecord, wholeSeason: boolean): Base {
  const series = r.series ?? {};
  const season = r.episode?.seasonNumber ?? r.seasonNumber ?? 0;
  const ref = seriesRef(series, r.seriesId);
  const shared = {
    title: series.title ?? 'Unknown title',
    year: series.year || undefined,
    season,
    guids: guids(series.tmdbId, series.tvdbId, series.imdbId),
  };
  if (wholeSeason) return { ...shared, id: `season:${ref}:${season}`, kind: 'season' };
  const episode = r.episode?.episodeNumber;
  return {
    ...shared,
    id: `episode:${ref}:${season}:${episode ?? `x${r.id}`}`,
    kind: 'episode',
    episode,
    episodeTitle: r.episode?.title,
  };
}

function seriesRef(series: ArrSeries, seriesId: number | undefined): string {
  if (series.tvdbId) return `tvdb:${series.tvdbId}`;
  if (series.tmdbId) return `tmdb:${series.tmdbId}`;
  return `sonarr:${seriesId}`;
}

function guids(tmdb?: number, tvdb?: number, imdb?: string): DownloadItem['guids'] {
  return { ...(tmdb ? { tmdb } : {}), ...(tvdb ? { tvdb } : {}), ...(imdb ? { imdb } : {}) };
}

/** A season pack shows up as one record per episode with the same downloadId: one item per season. */
function groupEpisodes<T extends EpisodeRecord>(records: T[]): T[][] {
  const groups = new Map<string, T[]>();
  for (const r of records) {
    const season = r.episode?.seasonNumber ?? r.seasonNumber ?? 0;
    const key = r.downloadId ? `${r.downloadId}:${r.seriesId}:${season}` : `record:${r.id}`;
    groups.set(key, [...(groups.get(key) ?? []), r]);
  }
  return [...groups.values()];
}

export function queueProgress(r: ArrQueueRecord, now: Date): Progress {
  const size = r.size && r.size > 0 ? r.size : undefined;
  const left = size !== undefined && r.sizeleft !== undefined ? Math.min(Math.max(r.sizeleft, 0), size) : undefined;
  const progress = size !== undefined && left !== undefined ? Math.round(((size - left) / size) * 1000) / 10 : undefined;
  let { state, message } = queueState(r);
  // An import that has waited a day (or that Radarr/Sonarr flag with a warning) is stuck, not moving.
  const added = r.added ? Date.parse(r.added) : NaN;
  const stuck = r.trackedDownloadStatus?.toLowerCase() === 'warning' ||
    (Number.isFinite(added) && now.getTime() - added > STUCK_IMPORT_MS);
  if (state === 'importing' && stuck) ({ state, message } = { state: 'failed', message: 'Could not move to Plex' });
  return {
    state,
    progress,
    sizeBytes: size,
    sizeLeftBytes: left,
    etaSeconds: state === 'downloading' ? etaSeconds(r, now) : undefined,
    message,
  };
}

const STUCK_IMPORT_MS = 24 * 60 * 60 * 1000;

/** Real time for a queue item when upstream sends one, so old failures do not look new. */
function queueTime(r: ArrQueueRecord, nowIso: string): string {
  const added = r.added ? Date.parse(r.added) : NaN;
  return Number.isFinite(added) ? new Date(added).toISOString() : nowIso;
}

function queueState(r: ArrQueueRecord): { state: DownloadState; message?: string } {
  const tracked = r.trackedDownloadState?.toLowerCase();
  const status = r.status?.toLowerCase();
  if (tracked === 'failed' || tracked === 'failedpending' || status === 'failed') {
    return { state: 'failed', message: safeMessage(r.errorMessage) ?? 'Download failed' };
  }
  if (tracked === 'importblocked') return { state: 'failed', message: 'Could not move to Plex' };
  if (tracked === 'importpending' || tracked === 'importing' || tracked === 'imported' || status === 'completed') {
    return { state: 'importing' };
  }
  if (status === 'paused') return { state: 'paused' };
  if (status === 'downloading') return { state: 'downloading' };
  if (status === 'warning') return { state: 'downloading', message: 'Download is stalled' };
  return { state: 'queued' };
}

/** Upstream messages can carry paths, URLs or release names. Only short plain text passes. */
export function safeMessage(raw: string | undefined): string | undefined {
  const text = raw?.replace(/\s+/g, ' ').trim();
  if (!text || text.length > 80) return undefined;
  if (/[/\\@]|https?:|:\d{2,5}\b|\.(nzb|mkv|mp4|avi|rar|torrent)\b/i.test(text)) return undefined;
  return text;
}

function etaSeconds(r: ArrQueueRecord, now: Date): number | undefined {
  const match = r.timeleft ? /^(?:(\d+)\.)?(\d+):(\d+):(\d+)/.exec(r.timeleft) : null;
  if (match) {
    const [, d = '0', h = '0', m = '0', s = '0'] = match;
    return Number(d) * 86400 + Number(h) * 3600 + Number(m) * 60 + Number(s);
  }
  const done = r.estimatedCompletionTime ? Date.parse(r.estimatedCompletionTime) : NaN;
  return Number.isFinite(done) && done > now.getTime() ? Math.round((done - now.getTime()) / 1000) : undefined;
}

/**
 * Overseerr requests become `requested`/`searching` items unless Radarr/Sonarr already track the title,
 * in which case they only lend who asked for it.
 */
function requestItems(request: SeerrRequest, snapshot: Snapshot, tracked: DownloadItem[], nowIso: string): DownloadItem[] {
  if (request.status !== SEERR_PENDING && request.status !== SEERR_APPROVED && request.status !== SEERR_FAILED) return [];
  const media = request.media;
  if (!media?.tmdbId || media.status === MEDIA_AVAILABLE) return [];

  const who = {
    requestedBy: displayName(request.requestedBy),
    requestedAt: request.createdAt,
  };
  const lend = (matches: DownloadItem[]) => {
    for (const item of matches) {
      item.requestedBy ??= who.requestedBy;
      item.requestedAt ??= who.requestedAt;
    }
  };
  const state: DownloadState =
    request.status === SEERR_PENDING ? 'requested' : request.status === SEERR_FAILED ? 'failed' : 'searching';
  const lookup = snapshot.requestTitles.get(`${request.type}:${media.tmdbId}`);
  const base = {
    title: lookup?.title ?? 'Unknown title',
    year: lookup?.year,
    state,
    ...(state === 'failed' ? { message: 'Request failed' } : {}),
    ...who,
    updatedAt: request.updatedAt ?? nowIso,
  };

  if (request.type === 'movie') {
    const matches = tracked.filter((i) => i.kind === 'movie' && i.guids.tmdb === media.tmdbId);
    lend(matches);
    if (matches.length) return [];
    return [{ ...base, id: `movie:tmdb:${media.tmdbId}`, kind: 'movie', guids: guids(media.tmdbId, undefined, media.imdbId) }];
  }

  const sameShow = (i: DownloadItem) =>
    i.kind !== 'movie' && ((!!media.tvdbId && i.guids.tvdb === media.tvdbId) || i.guids.tmdb === media.tmdbId);
  const available = new Set(
    (media.seasons ?? []).filter((s) => s.status === MEDIA_AVAILABLE).map((s) => s.seasonNumber),
  );
  const ref = media.tvdbId ? `tvdb:${media.tvdbId}` : `tmdb:${media.tmdbId}`;
  const out: DownloadItem[] = [];
  for (const { seasonNumber: season } of request.seasons ?? []) {
    if (available.has(season)) continue;
    const matches = tracked.filter((i) => sameShow(i) && i.season === season);
    lend(matches);
    if (matches.length) continue;
    out.push({
      ...base,
      id: `season:${ref}:${season}`,
      kind: 'season',
      season,
      guids: guids(media.tmdbId, media.tvdbId, media.imdbId),
    });
  }
  return out;
}

function displayName(user: SeerrUser | undefined): string | undefined {
  return user?.displayName || user?.plexUsername || user?.username || undefined;
}
