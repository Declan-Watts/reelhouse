/**
 * Reads the read-only downloads relay through the same-origin /relay proxy (web/server.ts).
 * The Plex account token goes only in the X-Plex-Token header; it is never logged or put in a URL.
 * Mirrors app/.../data/DownloadsRepository.kt.
 */
import { fetchWithTimeout, isAbortError } from './http';
import { bestDownloadMatch, downloadMatches, downloadTitleKey, parseDownloads, type DownloadItem, type DownloadViewer, type DownloadsSnapshot } from './downloads';
import type { MediaItem } from './plexModels';
import { scopeFingerprint } from './sessionStore';

declare const __REELHOUSE_DOWNLOADS__: boolean;
/** Build setting (VITE_DOWNLOADS=1, see vite.config.ts): false hides Downloads and never calls the relay. */
export const DOWNLOADS_ENABLED = __REELHOUSE_DOWNLOADS__;

export const DOWNLOADS_URL = '/relay/v1/downloads';

export type DownloadsResult =
  | { kind: 'loaded'; snapshot: DownloadsSnapshot }
  /** The relay could not be reached: away from home, or the relay is down (the proxy answers 502). */
  | { kind: 'away' }
  /** The relay refused this Plex account. */
  | { kind: 'unauthorized' }
  /** Rate limited, plex.tv down, or an unreadable answer. */
  | { kind: 'unavailable' };

export function downloadsResultForStatus(status: number): DownloadsResult {
  if (status === 401 || status === 403) return { kind: 'unauthorized' };
  if (status === 502 || status === 504) return { kind: 'away' };
  return { kind: 'unavailable' };
}

const VIEWER_TTL_MS = 2 * 60 * 1000;

export class DownloadsClient {
  private readonly fetchFn: typeof fetch;
  private readonly url: string;
  private readonly timeoutMs: number;
  private state: DownloadsResult | null = null;
  private scope: string | null = null;
  private failures = 0;
  private inFlight: { scope: string; promise: Promise<DownloadsResult> } | null = null;
  private cachedViewer: { scope: string; viewer: DownloadViewer; atMs: number } | null = null;
  private readonly listeners = new Set<() => void>();

  constructor(options: { fetchFn?: typeof fetch; url?: string; timeoutMs?: number } = {}) {
    this.fetchFn = options.fetchFn ?? ((input, init) => fetch(input, init));
    this.url = options.url ?? DOWNLOADS_URL;
    this.timeoutMs = options.timeoutMs ?? 10_000;
  }

  getState = (): DownloadsResult | null => this.state;

  subscribe = (listener: () => void): (() => void) => {
    this.listeners.add(listener);
    return () => { this.listeners.delete(listener); };
  };

  /** Fetches now. A single failure keeps the last good list on screen; a second one shows it. */
  refresh(token: string): Promise<DownloadsResult> {
    const scope = scopeFingerprint(token);
    if (scope !== this.scope) {
      this.scope = scope;
      this.failures = 0;
      this.cachedViewer = null;
      this.publish(null);
    }
    if (this.inFlight?.scope === scope) return this.inFlight.promise;
    const promise = this.fetch(token).then((result) => {
      if (this.inFlight?.promise === promise) this.inFlight = null;
      if (this.scope !== scope) return result;
      const previous = this.state;
      let shown = result;
      if (result.kind === 'loaded') {
        this.failures = 0;
      } else if (previous?.kind === 'loaded' && result.kind !== 'unauthorized' && ++this.failures < 2) {
        shown = previous;
      }
      this.publish(shown);
      return shown;
    });
    this.inFlight = { scope, promise };
    return promise;
  }

  /** The viewer for "Yours", cached per account for two minutes so watchlist changes show up. */
  async viewer(token: string, load: () => Promise<DownloadViewer>, nowMs = Date.now()): Promise<DownloadViewer> {
    const scope = scopeFingerprint(token);
    const hit = this.cachedViewer;
    if (hit && hit.scope === scope && nowMs - hit.atMs < VIEWER_TTL_MS) return hit.viewer;
    const viewer = await load();
    if (this.scope == null || this.scope === scope) this.cachedViewer = { scope, viewer, atMs: nowMs };
    return viewer;
  }

  private publish(state: DownloadsResult | null) {
    if (state === this.state) return;
    this.state = state;
    for (const listener of this.listeners) listener();
  }

  private async fetch(token: string): Promise<DownloadsResult> {
    try {
      const response = await fetchWithTimeout(this.fetchFn, this.url, {
        method: 'GET',
        headers: { 'X-Plex-Token': token, Accept: 'application/json' },
        cache: 'no-store',
      }, { timeoutMs: this.timeoutMs });
      if (!response.ok) return downloadsResultForStatus(response.status);
      try {
        return { kind: 'loaded', snapshot: parseDownloads(await response.json()) };
      } catch {
        return { kind: 'unavailable' };
      }
    } catch (error) {
      // Network failure or timeout: the relay is out of reach.
      return isAbortError(error) || error instanceof TypeError || (error as Error)?.name === 'TimeoutError'
        ? { kind: 'away' } : { kind: 'unavailable' };
    }
  }
}

/** One client for the app, so the Downloads screen opens on what the Home row already shows. */
export const downloadsClient = new DownloadsClient();

const READY_RETRY_MS = 60_000;
const MISS_RETRY_MS = 10 * 60_000;
const MAX_SEARCHES = 2;

/**
 * Finds the Plex title for a download (for its poster and where a card opens), like Search does:
 * the viewer's watchlist first, then a Plex search by title. Results are cached per server.
 */
export class DownloadArtwork {
  private readonly cache = new Map<string, { match: MediaItem | null; atMs: number }>();
  private readonly pending = new Map<string, Promise<MediaItem | null>>();
  private readonly queue: Array<() => void> = [];
  private running = 0;

  constructor(private readonly search: (query: string) => Promise<MediaItem[]>) {}

  peek(serverId: string, item: DownloadItem): MediaItem | null {
    return this.cache.get(`${serverId}|${downloadTitleKey(item)}`)?.match ?? null;
  }

  private cached(key: string, item: DownloadItem, nowMs: number) {
    const hit = this.cache.get(key);
    if (!hit) return null;
    const age = nowMs - hit.atMs;
    if (!hit.match) return age < MISS_RETRY_MS ? hit : null;
    if (item.state === 'ready' && hit.match.availability.kind !== 'inLibrary') return age < READY_RETRY_MS ? hit : null;
    return hit;
  }

  resolve(serverId: string, item: DownloadItem, watchlist: readonly MediaItem[], nowMs = Date.now()): Promise<MediaItem | null> {
    const key = `${serverId}|${downloadTitleKey(item)}`;
    const hit = this.cached(key, item, nowMs);
    if (hit) return Promise.resolve(hit.match);
    const running = this.pending.get(key);
    if (running) return running;
    const promise = (async () => {
      const fromWatchlist = watchlist.find((entry) => downloadMatches(item, entry)) ?? null;
      let match = fromWatchlist;
      if (!fromWatchlist || (item.state === 'ready' && fromWatchlist.availability.kind !== 'inLibrary')) {
        const results = await this.limited(() => this.search(item.title)).catch(() => null);
        match = (results && bestDownloadMatch(item, results)) ?? fromWatchlist;
      }
      this.cache.set(key, { match, atMs: nowMs });
      return match;
    })().finally(() => this.pending.delete(key));
    this.pending.set(key, promise);
    return promise;
  }

  private async limited<T>(task: () => Promise<T>): Promise<T> {
    if (this.running >= MAX_SEARCHES) await new Promise<void>((resolve) => this.queue.push(resolve));
    this.running++;
    try {
      return await task();
    } finally {
      this.running--;
      this.queue.shift()?.();
    }
  }
}
