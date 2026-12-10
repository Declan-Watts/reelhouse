import type { CatalogSession } from './catalogRepository';
import { sameScope } from './mutationQueue';
import type { PlexDiscoverApi } from './plexDiscoverApi';
import { itemDiscoverRatingKey, type MediaItem } from './plexModels';
import type { Membership, WatchlistSnapshot } from './reelhouseContracts';

export interface WatchlistContents { items: MediaItem[]; complete: boolean }

export function orderSavedTitles(items: readonly MediaItem[]): MediaItem[] {
  if (items.every((item) => item.watchlistedAt == null)) return [...items];
  return [...items].sort(
    (a, b) => (b.watchlistedAt ?? Number.NEGATIVE_INFINITY) - (a.watchlistedAt ?? Number.NEGATIVE_INFINITY),
  );
}

type Listener = (state: WatchlistSnapshot) => void;

/** One app-scoped Discover cache. An older fetch is merged under writes made while it was in flight. */
export class WatchlistStore {
  private readonly listeners = new Set<Listener>();
  private session: CatalogSession | null = null;
  private epoch = 0;
  private raw: MediaItem[] = [];
  private complete = false;
  private fetchedAt: number | null = null;
  private fetching: Promise<WatchlistSnapshot> | null = null;
  private writes = Promise.resolve();
  private readonly changes = new Map<string, { version: number; item: MediaItem | null }>();
  private readonly knownAbsent = new Set<string>();
  private hidden: ReadonlySet<string> = new Set();
  private snapshot: WatchlistSnapshot = { version: 0, items: [], loaded: false, absentKeys: new Set() };

  constructor(
    private readonly currentSession: () => Promise<CatalogSession>,
    private readonly api: PlexDiscoverApi,
    private readonly clock: () => number,
    private readonly ttlMs: number,
  ) {}

  getState(): WatchlistSnapshot { return this.snapshot; }

  subscribe(listener: Listener): () => void {
    this.listeners.add(listener);
    return () => { this.listeners.delete(listener); };
  }

  peek(active: CatalogSession): WatchlistSnapshot {
    return this.session && sameScope(this.session, active) ? this.snapshot :
      { version: 0, items: [], loaded: false, absentKeys: new Set() };
  }

  async refresh(): Promise<WatchlistSnapshot> {
    return this.read(await this.currentSession(), true);
  }

  async membership(key: string): Promise<Membership> {
    const normalized = key.trim();
    if (!normalized) return 'unknown';
    const session = await this.currentSession().catch(() => null);
    if (!session) return 'unknown';
    let state: WatchlistSnapshot;
    try {
      state = await this.read(session);
    } catch {
      if (!this.session || !sameScope(session, this.session)) return 'unknown';
      state = this.snapshot;
    }
    if (state.items.some((item) => itemDiscoverRatingKey(item) === normalized)) return 'member';
    return state.loaded || state.absentKeys.has(normalized) ? 'notMember' : 'unknown';
  }

  async add(item: MediaItem): Promise<void> { return this.write(await this.currentSession(), item, true); }

  remove(session: CatalogSession, item: MediaItem): Promise<void> { return this.write(session, item, false); }

  read(session: CatalogSession, force = false): Promise<WatchlistSnapshot> {
    this.selectScope(session);
    if (!force && this.fetchedAt !== null && this.clock() - this.fetchedAt < this.ttlMs) return Promise.resolve(this.snapshot);
    this.fetching ??= this.fetch(session, this.epoch, this.snapshot.version);
    return this.fetching;
  }

  setHidden(keys: ReadonlySet<string>): void {
    if (keys.size === this.hidden.size && [...keys].every((key) => this.hidden.has(key))) return;
    this.hidden = keys;
    this.publish();
  }

  reset(): void {
    this.resetCache();
    this.session = null;
    this.hidden = new Set();
    this.publish();
  }

  private async fetch(session: CatalogSession, epoch: number, begunAt: number): Promise<WatchlistSnapshot> {
    try {
      const result = await this.api.fetchWatchlistContents(session.authToken, session.clientId);
      if (epoch !== this.epoch) throw new DOMException('Watchlist session changed', 'AbortError');
      let merged = result.items;
      for (const [key, change] of [...this.changes].sort((a, b) => a[1].version - b[1].version)) {
        if (change.version > begunAt) merged = applyChange(merged, key, change.item);
      }
      this.changes.clear();
      if (result.complete) this.knownAbsent.clear();
      this.raw = merged;
      this.complete = result.complete;
      this.fetchedAt = this.clock();
      return this.publish();
    } catch (error) {
      if (epoch !== this.epoch) throw new DOMException('Watchlist session changed', 'AbortError');
      this.complete = false;
      if (this.fetchedAt === null && this.raw.length === 0) throw error;
      this.fetchedAt = null;
      return this.publish();
    } finally {
      if (epoch === this.epoch) this.fetching = null;
    }
  }

  private write(session: CatalogSession, item: MediaItem, add: boolean): Promise<void> {
    const result = this.writes.then(async () => {
      const key = itemDiscoverRatingKey(item);
      if (!key) throw new Error('Item does not have a Plex catalogue ratingKey');
      const active = await this.currentSession();
      if (!sameScope(session, active)) throw new DOMException('Watchlist session changed', 'AbortError');
      this.selectScope(active);
      const epoch = this.epoch;
      if (add) await this.api.addToWatchlist(active.authToken, active.clientId, key);
      else await this.api.removeFromWatchlist(active.authToken, active.clientId, key);
      if (epoch !== this.epoch) return;
      const saved = add ? { ...item, onWatchlist: true, watchlistedAt: Math.floor(this.clock() / 1000) } : null;
      if (saved) this.knownAbsent.delete(key);
      else this.knownAbsent.add(key);
      this.raw = applyChange(this.raw, key, saved);
      if (this.fetching) this.changes.set(key, { version: this.snapshot.version + 1, item: saved });
      this.publish();
    });
    this.writes = result.catch(() => {});
    return result;
  }

  private selectScope(active: CatalogSession) {
    if (this.session && sameScope(this.session, active)) return;
    this.resetCache();
    this.session = active;
    this.publish();
  }

  private resetCache() {
    this.epoch += 1;
    this.fetchedAt = null;
    this.fetching = null;
    this.raw = [];
    this.complete = false;
    this.changes.clear();
    this.knownAbsent.clear();
  }

  private publish(): WatchlistSnapshot {
    this.snapshot = {
      version: this.snapshot.version + 1,
      items: this.raw.filter((item) => !this.hidden.has(itemDiscoverRatingKey(item) ?? item.ratingKey)),
      loaded: this.complete,
      absentKeys: new Set([...this.knownAbsent, ...this.hidden]),
    };
    for (const listener of this.listeners) listener(this.snapshot);
    return this.snapshot;
  }
}

function applyChange(items: readonly MediaItem[], key: string, item: MediaItem | null): MediaItem[] {
  const remaining = items.filter((entry) => itemDiscoverRatingKey(entry) !== key);
  return item ? [item, ...remaining] : remaining;
}
