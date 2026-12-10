/**
 * Downloads relay contract (GET /relay/v1/downloads) and pure logic for the Home row and the
 * Downloads screen. Mirrors app/.../data/Downloads.kt.
 */
import type { MediaItem } from './plexModels';
import type { PlexIdentity } from './reelhouseContracts';
import { fetchWithTimeout } from './http';
import { DOWNLOADS_RETRY_PATH } from '../server/relayProxy';

export { DOWNLOADS_RETRY_PATH, RELAY_BODY_LIMIT, relayProxyMethod } from '../server/relayProxy';

export type DownloadState =
  | 'requested'
  | 'searching'
  | 'queued'
  | 'downloading'
  | 'paused'
  | 'importing'
  | 'failed'
  | 'ready';

export type DownloadKind = 'movie' | 'episode' | 'season';

export interface DownloadItem {
  id: string;
  kind: DownloadKind;
  title: string;
  state: DownloadState;
  year: number | null;
  season: number | null;
  episode: number | null;
  episodeTitle: string | null;
  tmdb: number | null;
  tvdb: number | null;
  imdb: string | null;
  progress: number | null;
  sizeBytes: number | null;
  sizeLeftBytes: number | null;
  etaSeconds: number | null;
  message: string | null;
  requestedBy: string | null;
  requestedAtMs: number | null;
  updatedAtMs: number | null;
}

export interface DownloadsSnapshot {
  updatedAtMs: number | null;
  items: DownloadItem[];
  warnings: string[];
}

const STATES: readonly DownloadState[] = [
  'requested', 'searching', 'queued', 'downloading', 'paused', 'importing', 'failed', 'ready',
];
const KINDS: readonly DownloadKind[] = ['movie', 'episode', 'season'];

const str = (value: unknown): string | null =>
  typeof value === 'string' && value.trim().length > 0 ? value.trim() : null;
const num = (value: unknown): number | null =>
  typeof value === 'number' && Number.isFinite(value) ? value : null;

export function parseIsoMs(value: unknown): number | null {
  if (typeof value !== 'string') return null;
  const ms = Date.parse(value);
  return Number.isNaN(ms) ? null : ms;
}

function parseItem(raw: unknown): DownloadItem | null {
  if (!raw || typeof raw !== 'object') return null;
  const o = raw as Record<string, unknown>;
  const id = str(o.id);
  const title = str(o.title);
  const kind = KINDS.find((k) => k === o.kind);
  const state = STATES.find((s) => s === o.state);
  if (!id || !title || !kind || !state) return null;
  const guids = (o.guids && typeof o.guids === 'object' ? o.guids : {}) as Record<string, unknown>;
  const progress = num(o.progress);
  const eta = num(o.etaSeconds);
  return {
    id,
    kind,
    title,
    state,
    year: num(o.year),
    season: num(o.season),
    episode: num(o.episode),
    episodeTitle: str(o.episodeTitle),
    tmdb: num(guids.tmdb),
    tvdb: num(guids.tvdb),
    imdb: str(guids.imdb),
    progress: progress == null ? null : Math.min(100, Math.max(0, Math.round(progress))),
    sizeBytes: num(o.sizeBytes),
    sizeLeftBytes: num(o.sizeLeftBytes),
    etaSeconds: eta != null && eta >= 0 ? eta : null,
    message: str(o.message),
    requestedBy: str(o.requestedBy),
    requestedAtMs: parseIsoMs(o.requestedAt),
    updatedAtMs: parseIsoMs(o.updatedAt),
  };
}

/** Lenient parse: items with an unknown state or kind, or without an id or title, are dropped. */
export function parseDownloads(json: unknown): DownloadsSnapshot {
  if (!json || typeof json !== 'object') throw new Error('Downloads answer is not an object');
  const root = json as Record<string, unknown>;
  const seen = new Set<string>();
  const items: DownloadItem[] = [];
  for (const raw of Array.isArray(root.items) ? root.items : []) {
    const item = parseItem(raw);
    if (item && !seen.has(item.id)) {
      seen.add(item.id);
      items.push(item);
    }
  }
  const warnings = (Array.isArray(root.warnings) ? root.warnings : []).filter((w): w is string => typeof w === 'string');
  return { updatedAtMs: parseIsoMs(root.updatedAt), items, warnings };
}

// ---- Grouping and order ----

/** Ready and failed titles count as recent for 48 hours. */
export const DOWNLOADS_RECENT_MS = 48 * 60 * 60 * 1000;

export type DownloadGroup = 'active' | 'moving' | 'ready' | 'failed' | 'looking';

export function downloadGroupOf(state: DownloadState): DownloadGroup {
  switch (state) {
    case 'downloading':
    case 'paused':
    case 'queued':
      return 'active';
    case 'importing':
      return 'moving';
    case 'ready':
      return 'ready';
    case 'failed':
      return 'failed';
    case 'searching':
    case 'requested':
      return 'looking';
  }
}

const STATE_RANK: Record<DownloadState, number> = {
  downloading: 0, paused: 1, queued: 2, importing: 3, ready: 4, failed: 5, searching: 6, requested: 7,
};

/**
 * When this item last changed, if the relay knows. Queue items carry the poll time as their
 * updatedAt, which says nothing about age, so the request time stands in for them.
 */
export function downloadEventTimeMs(item: DownloadItem, snapshotUpdatedAtMs: number | null): number | null {
  return item.updatedAtMs != null && item.updatedAtMs !== snapshotUpdatedAtMs ? item.updatedAtMs : item.requestedAtMs;
}

export function isRecentDownload(item: DownloadItem, snapshotUpdatedAtMs: number | null, nowMs: number): boolean {
  const at = downloadEventTimeMs(item, snapshotUpdatedAtMs);
  return at != null && nowMs - at <= DOWNLOADS_RECENT_MS;
}

function compareDownloads(snapshotUpdatedAtMs: number | null) {
  const dated = (item: DownloadItem) =>
    (item.state === 'ready' || item.state === 'failed'
      ? downloadEventTimeMs(item, snapshotUpdatedAtMs) : null) ?? Number.NEGATIVE_INFINITY;
  return (a: DownloadItem, b: DownloadItem): number =>
    STATE_RANK[a.state] - STATE_RANK[b.state] ||
    // Newest first among ready and failed titles; the rest stay in title order.
    (dated(b) > dated(a) ? 1 : dated(b) < dated(a) ? -1 : 0) ||
    compareText(a.title.toLowerCase(), b.title.toLowerCase()) ||
    (a.season ?? -1) - (b.season ?? -1) ||
    (a.episode ?? -1) - (b.episode ?? -1) ||
    compareText(a.id, b.id);
}

function compareText(a: string, b: string): number {
  return a < b ? -1 : a > b ? 1 : 0;
}

const HOME_GROUP_RANK: Record<DownloadGroup, number> = { active: 0, moving: 1, ready: 2, looking: 3, failed: 4 };

/**
 * Home "Downloading" row: only the viewer's own titles. Downloading, paused and queued, then
 * moving, ready (last 48 hours), searching or waiting for approval, then failed (last 48 hours).
 */
export function homeDownloads(
  snapshot: DownloadsSnapshot,
  isYours: (item: DownloadItem) => boolean,
  nowMs: number,
): DownloadItem[] {
  const compare = compareDownloads(snapshot.updatedAtMs);
  const rank = (item: DownloadItem) => HOME_GROUP_RANK[downloadGroupOf(item.state)];
  return snapshot.items
    .filter((item) => isYours(item) &&
      (item.state !== 'ready' && item.state !== 'failed' || isRecentDownload(item, snapshot.updatedAtMs, nowMs)))
    .sort((a, b) => rank(a) - rank(b) || compare(a, b));
}

export interface DownloadGroupItems { group: DownloadGroup; items: DownloadItem[] }
export interface DownloadSection { yours: boolean; groups: DownloadGroupItems[] }

const SCREEN_GROUP_ORDER: readonly DownloadGroup[] = ['active', 'moving', 'ready', 'failed', 'looking'];

/**
 * Downloads screen: Yours, then Everyone else. Inside each: downloading, moving, ready (48 h),
 * failed, then the collapsed "Still looking" group. Empty sections and groups are left out.
 */
export function downloadSections(
  snapshot: DownloadsSnapshot,
  isYours: (item: DownloadItem) => boolean,
  nowMs: number,
): DownloadSection[] {
  const compare = compareDownloads(snapshot.updatedAtMs);
  const visible = snapshot.items.filter((item) =>
    item.state !== 'ready' || isRecentDownload(item, snapshot.updatedAtMs, nowMs));
  const sections: DownloadSection[] = [];
  for (const yours of [true, false]) {
    const items = visible.filter((item) => isYours(item) === yours);
    const groups = SCREEN_GROUP_ORDER
      .map((group) => ({ group, items: items.filter((item) => downloadGroupOf(item.state) === group).sort(compare) }))
      .filter((group) => group.items.length > 0);
    if (groups.length > 0) sections.push({ yours, groups });
  }
  return sections;
}

// ---- Matching titles to the viewer and to Plex ----

/** Lowercase letters and digits only, words split by single spaces. */
export function normalizeDownloadTitle(title: string): string {
  return title.toLowerCase().replace(/&/g, ' and ').split(/[^\p{L}\p{N}]+/u).filter(Boolean).join(' ');
}

const yearsMatch = (a: number | null, b: number | null) => a == null || b == null || Math.abs(a - b) <= 1;

function isShowLike(item: MediaItem): boolean {
  const type = item.type.toLowerCase();
  return type === 'show' || type === 'season' || type === 'episode';
}

/** True when [item] is the same movie or show as this download (title, kind, year within one). */
export function downloadMatches(download: DownloadItem, item: MediaItem): boolean {
  if ((download.kind !== 'movie') !== isShowLike(item)) return false;
  const type = item.type.toLowerCase();
  const name = (type === 'episode' || type === 'season') ? item.showTitle ?? item.title : item.title;
  return normalizeDownloadTitle(name) === normalizeDownloadTitle(download.title) && yearsMatch(download.year, item.year);
}

/** Who is looking: their Plex names, and their watchlist. */
export interface DownloadViewer { names: Set<string>; watchlist: MediaItem[] }

export const emptyDownloadViewer: DownloadViewer = { names: new Set(), watchlist: [] };

export function downloadViewer(identity: PlexIdentity | null | undefined, watchlist: MediaItem[]): DownloadViewer {
  const names = [identity?.username, identity?.title]
    .map((name) => name?.trim().toLowerCase())
    .filter((name): name is string => Boolean(name));
  return { names: new Set(names), watchlist };
}

export function viewerOwns(viewer: DownloadViewer, item: DownloadItem): boolean {
  const by = item.requestedBy?.toLowerCase();
  if (by && viewer.names.has(by)) return true;
  return viewer.watchlist.some((entry) => downloadMatches(item, entry));
}

/** Best Plex match for a download among search results: exact title and kind, year within one. */
export function bestDownloadMatch(download: DownloadItem, candidates: readonly MediaItem[]): MediaItem | null {
  const matches = candidates.filter((item) => downloadMatches(download, item));
  return matches.find((item) => item.availability.kind === 'inLibrary') ?? matches[0] ?? null;
}

/** Key shared by every download of the same movie or show, for artwork lookups. */
export function downloadTitleKey(item: DownloadItem): string {
  const show = item.kind !== 'movie';
  if (item.tmdb != null && !show) return `movie:tmdb:${item.tmdb}`;
  if (item.tvdb != null && show) return `show:tvdb:${item.tvdb}`;
  if (item.tmdb != null) return `show:tmdb:${item.tmdb}`;
  return `${show ? 'show' : 'movie'}:${normalizeDownloadTitle(item.title)}:${item.year ?? ''}`;
}

// ---- Try again on a failed download (POST /relay/v1/downloads/retry) ----

export const DOWNLOADS_RETRY_URL = `/relay${DOWNLOADS_RETRY_PATH}`;
/** Most ids the relay takes in one Try again call. */
export const RETRY_MAX_IDS = 100;

/** started: the relay accepted it (202). busy: someone already tried in the last 10 minutes (429). */
export type RetryOutcome = 'started' | 'busy' | 'failed';

export function retryOutcomeForStatus(status: number): RetryOutcome {
  if (status >= 200 && status < 300) return 'started';
  if (status === 429) return 'busy';
  return 'failed';
}

/** Asks the relay to try a failed download again. The token goes only in the X-Plex-Token header. */
export async function retryDownload(
  token: string,
  id: string,
  fetchFn: typeof fetch = (input, init) => fetch(input, init),
  url = DOWNLOADS_RETRY_URL,
): Promise<RetryOutcome> {
  return (await postRetry(token, { id }, fetchFn, url)).outcome;
}

/**
 * Asks the relay to try several failed downloads again in one call (a whole show). [count] is how
 * many the relay started, when it says.
 */
export function retryDownloads(
  token: string,
  ids: readonly string[],
  fetchFn: typeof fetch = (input, init) => fetch(input, init),
  url = DOWNLOADS_RETRY_URL,
): Promise<{ outcome: RetryOutcome; count: number | null }> {
  return postRetry(token, { ids: ids.slice(0, RETRY_MAX_IDS) }, fetchFn, url);
}

async function postRetry(
  token: string,
  body: { id: string } | { ids: string[] },
  fetchFn: typeof fetch,
  url: string,
): Promise<{ outcome: RetryOutcome; count: number | null }> {
  try {
    const response = await fetchWithTimeout(fetchFn, url, {
      method: 'POST',
      headers: { 'X-Plex-Token': token, 'Content-Type': 'application/json', Accept: 'application/json' },
      body: JSON.stringify(body),
      cache: 'no-store',
    }, { timeoutMs: 15_000 });
    const outcome = retryOutcomeForStatus(response.status);
    if (outcome !== 'started') return { outcome, count: null };
    const reply = await response.json().catch(() => null) as { count?: unknown } | null;
    return { outcome, count: typeof reply?.count === 'number' ? reply.count : null };
  } catch {
    return { outcome: 'failed', count: null };
  }
}
