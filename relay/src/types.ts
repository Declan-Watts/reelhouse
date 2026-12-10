// Public contract (GET /v1/downloads). Only these fields ever leave the relay.

export type DownloadState =
  | 'requested'
  | 'searching'
  | 'queued'
  | 'downloading'
  | 'paused'
  | 'importing'
  | 'failed'
  | 'ready';

export interface DownloadItem {
  id: string;
  kind: 'movie' | 'episode' | 'season';
  title: string;
  year?: number;
  season?: number;
  episode?: number;
  episodeTitle?: string;
  guids: { tmdb?: number; tvdb?: number; imdb?: string };
  state: DownloadState;
  progress?: number;
  sizeBytes?: number;
  sizeLeftBytes?: number;
  etaSeconds?: number;
  message?: string;
  requestedBy?: string;
  requestedAt?: string;
  updatedAt: string;
}

export interface DownloadsResponse {
  updatedAt: string;
  items: DownloadItem[];
  warnings: string[];
}

// Upstream shapes: only the fields the relay reads. Everything else is ignored.

export interface ArrMovie {
  title?: string;
  year?: number;
  tmdbId?: number;
  imdbId?: string;
}

export interface ArrSeries {
  title?: string;
  year?: number;
  tvdbId?: number;
  tmdbId?: number;
  imdbId?: string;
}

export interface ArrEpisode {
  seasonNumber?: number;
  episodeNumber?: number;
  title?: string;
}

export interface ArrQueueRecord {
  id: number;
  movieId?: number;
  seriesId?: number;
  episodeId?: number;
  seasonNumber?: number;
  movie?: ArrMovie;
  series?: ArrSeries;
  episode?: ArrEpisode;
  size?: number;
  sizeleft?: number;
  timeleft?: string;
  estimatedCompletionTime?: string;
  status?: string;
  trackedDownloadStatus?: string;
  trackedDownloadState?: string;
  errorMessage?: string;
  downloadId?: string;
  /** When Radarr/Sonarr grabbed the release (newer versions send it). */
  added?: string;
}

export interface ArrPage<T> {
  records?: T[];
}

export interface ArrHistoryRecord {
  id: number;
  movieId?: number;
  seriesId?: number;
  episodeId?: number;
  date?: string;
  eventType?: string;
  downloadId?: string;
  movie?: ArrMovie;
  series?: ArrSeries;
  episode?: ArrEpisode;
}

export interface SeerrUser {
  displayName?: string;
  plexUsername?: string;
  username?: string;
}

export interface SeerrRequest {
  id: number;
  status: number; // 1 pending, 2 approved, 3 declined, 4 failed, 5 completed
  type: 'movie' | 'tv';
  createdAt?: string;
  updatedAt?: string;
  media?: {
    tmdbId?: number;
    tvdbId?: number;
    imdbId?: string;
    status?: number; // 5 = available
    seasons?: { seasonNumber: number; status?: number }[];
  };
  seasons?: { seasonNumber: number }[];
  requestedBy?: SeerrUser;
}

export interface SeerrPage {
  results?: SeerrRequest[];
}

export interface SeerrTitle {
  title?: string;
  name?: string;
  releaseDate?: string;
  firstAirDate?: string;
}

/**
 * Server only: the upstream ids "try again" needs for a failed item. Never part of DownloadItem,
 * so it never leaves the relay.
 */
export type RetryTarget =
  | { source: 'radarr'; queueIds: number[]; movieId: number }
  | { source: 'sonarr'; queueIds: number[]; episodeIds: number[] }
  | { source: 'overseerr'; requestId: number };

/** Raw data from every upstream, gathered in one poll. Missing source = undefined. */
export interface Snapshot {
  radarrQueue?: ArrQueueRecord[];
  sonarrQueue?: ArrQueueRecord[];
  radarrHistory?: ArrHistoryRecord[];
  sonarrHistory?: ArrHistoryRecord[];
  requests?: SeerrRequest[];
  /** Title lookups for requests, keyed "movie:<tmdb>" or "tv:<tmdb>". */
  requestTitles: Map<string, { title: string; year?: number }>;
}
