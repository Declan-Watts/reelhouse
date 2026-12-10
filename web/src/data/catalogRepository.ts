import type { LibraryIndexCache, PersistedSectionIndex } from './libraryIndexCache';
import {
  extractDiscoverRatingKey,
  inLibrary,
  isItemEpisode,
  isItemInLibrary,
  isItemSeason,
  isVideoLibrarySection,
  itemDiscoverRatingKey,
  itemLibraryRatingKey,
  NOT_IN_LIBRARY,
  UNKNOWN_AVAILABILITY,
  type PlexMetadataDto,
  type LibraryGenre,
  type LibraryIndexEntry,
  type LibrarySection,
  type MediaAvailability,
  type MediaItem,
  type MediaRow,
  type SelectedServer,
} from './plexModels';
import { DISCOVER_GENRE_SHELVES, mapGenreTitleToDiscoverSlug, type PlexDiscoverApi } from './plexDiscoverApi';
import { SERVER_GENRE_PAGE_SIZE, type WatchedTitle } from './homeRecommendations';
import type { PlexServerApi } from './plexServerApi';
import { mergeGenreGroups } from './libraryBrowse';
import { applyMutationOverlay, MutationQueue, sameScope } from './mutationQueue';
import type { Availability, LibraryMutation, LibraryPage, LibraryQuery, Membership } from './reelhouseContracts';
import { scopeFingerprint } from './sessionStore';
import { StagedSearchCoordinator } from './stagedSearch';
import { WatchlistStore } from './watchlistStore';

export interface CatalogSession {
  authToken: string;
  server: SelectedServer;
  clientId: string;
}

export const DEFAULT_INDEX_TTL_MS = 5 * 60 * 1000;
export const DEFAULT_WATCHLIST_CACHE_TTL_MS = 60 * 1000;
export const DEFAULT_SECTIONS_CACHE_TTL_MS = 15 * 60 * 1000;
export const DEFAULT_GENRES_CACHE_TTL_MS = 15 * 60 * 1000;
export const DEFAULT_DISCOVER_CACHE_TTL_MS = 10 * 60 * 1000;
export const GENRE_ART_TTL_MS = 15 * 60 * 1000;
export const GENRE_ART_ERROR_TTL_MS = 30 * 1000;
export const MAX_RELATED = 20;
export const GENRE_ART_CONCURRENCY = 4;

interface TimedEntry<T> {
  value: T;
  fetchedAtMs: number;
  ttlMs: number;
}

export function pickUniqueGenreArtPath(
  candidates: readonly string[],
  usedPaths: ReadonlySet<string>,
): string | null {
  let firstValid: string | null = null;
  for (const path of candidates) {
    const trimmed = path.trim();
    if (trimmed.length === 0) continue;
    if (firstValid === null) firstValid = trimmed;
    if (!usedPaths.has(trimmed)) {
      return trimmed;
    }
  }
  return firstValid;
}

export function interleave<T>(first: readonly T[], second: readonly T[]): T[] {
  const result: T[] = [];
  const max = Math.max(first.length, second.length);
  for (let i = 0; i < max; i++) {
    const a = first[i];
    if (a !== undefined) result.push(a);
    const b = second[i];
    if (b !== undefined) result.push(b);
  }
  return result;
}

/** A missing or incomplete index gives Unknown, never a false "Not on your server". */
export function enrichWithAvailability(
  items: readonly MediaItem[],
  index: LibraryIndexView | null,
  watchlistKeys: ReadonlySet<string> = new Set(),
): MediaItem[] {
  return items.map((item) => {
    const guid = item.guid?.trim() || null;
    const libraryEntry = guid ? index?.entries.get(guid) : undefined;
    let availability: MediaAvailability;
    if (libraryEntry) {
      availability = inLibrary(libraryEntry.ratingKey);
    } else if (item.availability.kind === 'inLibrary') {
      availability = item.availability;
    } else if (index?.completeKinds.has(item.type)) {
      availability = NOT_IN_LIBRARY;
    } else {
      availability = UNKNOWN_AVAILABILITY;
    }
    const discoverKey = itemDiscoverRatingKey(item);
    const onWatchlist = item.onWatchlist || (discoverKey !== null && watchlistKeys.has(discoverKey));
    const libraryAddedAt =
      libraryEntry?.addedAt ?? (availability.kind === 'inLibrary' ? item.libraryAddedAt : null);
    return {
      ...item,
      availability,
      onWatchlist,
      libraryAddedAt,
    };
  });
}

export function mergeSearchResults(
  libraryItems: readonly MediaItem[],
  discoverItems: readonly MediaItem[],
  libraryIndex: ReadonlyMap<string, LibraryIndexEntry>,
  watchlistKeys: ReadonlySet<string> = new Set(),
): MediaItem[] {
  const seenGuids = new Set<string>();
  const seenDiscoverKeys = new Set<string>();
  const merged: MediaItem[] = [];

  for (const item of libraryItems) {
    const guid = item.guid?.trim() || null;
    const discoverKey = itemDiscoverRatingKey(item);
    if (guid) seenGuids.add(guid);
    if (discoverKey) seenDiscoverKeys.add(discoverKey);
    const onWatchlist = discoverKey !== null && watchlistKeys.has(discoverKey);
    merged.push({
      ...item,
      availability: inLibrary(itemLibraryRatingKey(item) ?? item.ratingKey),
      onWatchlist,
    });
  }

  for (const item of discoverItems) {
    const guid = item.guid?.trim() || null;
    const discoverKey = itemDiscoverRatingKey(item);
    if ((guid && seenGuids.has(guid)) || (discoverKey && seenDiscoverKeys.has(discoverKey))) {
      continue;
    }
    if (guid) seenGuids.add(guid);
    if (discoverKey) seenDiscoverKeys.add(discoverKey);

    const libraryEntry = guid ? libraryIndex.get(guid) : undefined;
    const availability = libraryEntry ? inLibrary(libraryEntry.ratingKey) : NOT_IN_LIBRARY;
    const onWatchlist = discoverKey !== null && watchlistKeys.has(discoverKey);
    merged.push({
      ...item,
      availability,
      onWatchlist,
      libraryAddedAt: libraryEntry?.addedAt ?? null,
    });
  }

  return merged;
}

export interface WatchlistSplit {
  ready: MediaItem[];
  requested: MediaItem[];
}

export function splitWatchlist(items: readonly MediaItem[]): WatchlistSplit {
  const ready: MediaItem[] = [];
  const requested: MediaItem[] = [];
  for (const item of items) {
    if (isItemInLibrary(item)) {
      ready.push(item);
    } else {
      requested.push(item);
    }
  }
  ready.sort((a, b) => (b.libraryAddedAt ?? Number.NEGATIVE_INFINITY) - (a.libraryAddedAt ?? Number.NEGATIVE_INFINITY));
  return { ready, requested };
}

export function mergeWatchlistWithLibrary(
  watchlistItems: readonly MediaItem[],
  libraryIndex: ReadonlyMap<string, LibraryIndexEntry>,
): MediaItem[] {
  return watchlistItems.map((item) => {
    const entry = item.guid?.trim() ? libraryIndex.get(item.guid.trim()) : undefined;
    return {
      ...item,
      availability: entry ? inLibrary(entry.ratingKey) : NOT_IN_LIBRARY,
      onWatchlist: true,
      libraryAddedAt: entry?.addedAt ?? null,
    };
  });
}

export function selectReadyFromWatchlist(
  watchlistItems: readonly MediaItem[],
  libraryIndex: ReadonlyMap<string, LibraryIndexEntry>,
): MediaItem[] {
  const matched: Array<{ item: MediaItem; addedAt: number | null }> = [];
  for (const item of watchlistItems) {
    const entry = item.guid?.trim() ? libraryIndex.get(item.guid.trim()) : undefined;
    if (!entry) continue;
    matched.push({
      item: {
        ...item,
        availability: inLibrary(entry.ratingKey),
        onWatchlist: true,
        libraryAddedAt: entry.addedAt,
      },
      addedAt: entry.addedAt,
    });
  }
  matched.sort((a, b) => (b.addedAt ?? Number.NEGATIVE_INFINITY) - (a.addedAt ?? Number.NEGATIVE_INFINITY));
  return matched.map((m) => m.item);
}

export function selectRequestedFromWatchlist(
  watchlistItems: readonly MediaItem[],
  libraryIndex: ReadonlyMap<string, LibraryIndexEntry>,
): MediaItem[] {
  return watchlistItems
    .filter((item) => {
      const guid = item.guid?.trim();
      return !guid || !libraryIndex.has(guid);
    })
    .map((item) => ({
      ...item,
      availability: NOT_IN_LIBRARY,
      onWatchlist: true,
      libraryAddedAt: null,
    }));
}

function isMovieOrShowSection(section: LibrarySection): boolean {
  const type = section.type.toLowerCase();
  return type === 'movie' || type === 'show';
}

function mergeSectionIndices(
  sections: ReadonlyMap<string, PersistedSectionIndex>,
): Map<string, LibraryIndexEntry> {
  const merged = new Map<string, LibraryIndexEntry>();
  for (const section of sections.values()) {
    for (const [guid, entry] of Object.entries(section.entries)) {
      const prev = merged.get(guid);
      if (
        !prev ||
        (entry.addedAt ?? Number.NEGATIVE_INFINITY) > (prev.addedAt ?? Number.NEGATIVE_INFINITY)
      ) {
        merged.set(guid, entry);
      }
    }
  }
  return merged;
}

export class CatalogRepository {
  private readonly serverApi: PlexServerApi;
  private readonly discoverApi: PlexDiscoverApi;
  private readonly sessionProvider: () => Promise<CatalogSession>;
  private readonly indexTtlMs: number;
  private readonly watchlistCacheTtlMs: number;
  private readonly sectionsCacheTtlMs: number;
  private readonly genresCacheTtlMs: number;
  private readonly discoverCacheTtlMs: number;
  private readonly indexCache?: LibraryIndexCache;
  private readonly clock: () => number;

  private cachedSectionsServerId: string | null = null;
  private cachedSections: TimedEntry<LibrarySection[]> | null = null;
  private sectionsInFlight: { serverId: string; promise: Promise<LibrarySection[]> } | null = null;

  private readonly genresCache = new Map<string, TimedEntry<LibraryGenre[]>>();
  private readonly genresInFlight = new Map<string, Promise<LibraryGenre[]>>();

  private cachedDiscoverToken: string | null = null;
  private cachedDiscoverRawRows: TimedEntry<MediaRow[]> | null = null;
  private discoverInFlight: { token: string; promise: Promise<MediaRow[]> } | null = null;

  private cachedIndexServerId: string | null = null;
  private cachedIndexAccount: string | null = null;
  private cachedIndexView: LibraryIndexView | null = null;
  private cachedIndexSections: LibrarySection[] | null = null;
  private indexEpoch = 0;
  private cachedIndexCheckedAtMs = 0;
  private cachedSectionIndices = new Map<string, PersistedSectionIndex>();
  private cachedLibraryIndex: ReadonlyMap<string, LibraryIndexEntry> | null = null;
  private tmdbIndex: { scope: string; atMs: number; promise: Promise<ReadonlyMap<string, string>> } | null = null;
  private indexInFlight: { serverId: string; account: string; promise: Promise<LibraryIndexView> } | null = null;

  readonly watchlistStore: WatchlistStore;
  readonly mutations: MutationQueue;
  private readonly stagedSearch = new StagedSearchCoordinator();

  private readonly genreArtCache = new Map<string, TimedEntry<string[]>>();
  private readonly genreArtInFlight = new Map<string, Promise<string[]>>();
  private genreArtActiveCount = 0;
  private readonly genreArtWaiters: Array<() => void> = [];

  constructor(options: {
    serverApi: PlexServerApi;
    discoverApi: PlexDiscoverApi;
    sessionProvider: () => Promise<CatalogSession>;
    indexTtlMs?: number;
    watchlistCacheTtlMs?: number;
    sectionsCacheTtlMs?: number;
    genresCacheTtlMs?: number;
    discoverCacheTtlMs?: number;
    indexCache?: LibraryIndexCache;
    clock?: () => number;
  }) {
    this.serverApi = options.serverApi;
    this.discoverApi = options.discoverApi;
    this.sessionProvider = options.sessionProvider;
    this.indexTtlMs = options.indexTtlMs ?? DEFAULT_INDEX_TTL_MS;
    this.watchlistCacheTtlMs = options.watchlistCacheTtlMs ?? DEFAULT_WATCHLIST_CACHE_TTL_MS;
    this.sectionsCacheTtlMs = options.sectionsCacheTtlMs ?? DEFAULT_SECTIONS_CACHE_TTL_MS;
    this.genresCacheTtlMs = options.genresCacheTtlMs ?? DEFAULT_GENRES_CACHE_TTL_MS;
    this.discoverCacheTtlMs = options.discoverCacheTtlMs ?? DEFAULT_DISCOVER_CACHE_TTL_MS;
    this.indexCache = options.indexCache;
    this.clock = options.clock ?? (() => Date.now());
    this.watchlistStore = new WatchlistStore(this.sessionProvider, this.discoverApi, this.clock, this.watchlistCacheTtlMs);
    this.mutations = new MutationQueue(this.sessionProvider, (session, action) => this.writeMutation(session, action),
      (keys) => this.watchlistStore.setHidden(keys));
  }

  private isFresh<T>(entry: TimedEntry<T> | null | undefined): boolean {
    return entry != null && this.clock() - entry.fetchedAtMs < entry.ttlMs;
  }

  async search(query: string, signal?: AbortSignal): Promise<MediaItem[]> {
    const trimmed = query.trim();
    if (trimmed.length === 0) return [];
    const session = await this.sessionProvider();

    const [libraryRes, discoverRes, indexRes, watchlistRes] = await Promise.allSettled([
      this.serverApi.searchLibrary(session.server, session.clientId, trimmed, undefined, signal),
      this.discoverApi.search(session.authToken, session.clientId, trimmed, undefined, signal),
      this.getLibraryIndex(session),
      this.getWatchlistKeys(session),
    ]);

    if (libraryRes.status === 'rejected' && discoverRes.status === 'rejected') {
      throw libraryRes.reason ?? discoverRes.reason ?? new Error('Search failed');
    }

    const libraryItems = libraryRes.status === 'fulfilled' ? libraryRes.value : [];
    const discoverItems = discoverRes.status === 'fulfilled' ? discoverRes.value : [];
    const libraryIndex = indexRes.status === 'fulfilled' ? indexRes.value : new Map<string, LibraryIndexEntry>();
    const watchlistKeys = watchlistRes.status === 'fulfilled' ? watchlistRes.value : new Set<string>();

    return mergeSearchResults(libraryItems, discoverItems, libraryIndex, watchlistKeys);
  }

  /** A new collection supersedes and cancels the preceding staged search. */
  searchStaged(query: string, signal?: AbortSignal) {
    return this.stagedSearch.search(query, signal, this.sessionProvider, this.serverApi, this.discoverApi,
      (session) => this.getIndexView(session), this.watchlistStore, this.mutations);
  }

  async fetchLibraryPage(
    sectionId: string, query: LibraryQuery = {}, offset = 0, limit = 60,
    signal?: AbortSignal, seenKeys: ReadonlySet<string> = new Set(),
  ): Promise<LibraryPage> {
    const { server, clientId } = await this.sessionProvider();
    const page = await this.serverApi.fetchLibraryPage(server, clientId, sectionId, query, offset, limit, signal, seenKeys);
    return { ...page, items: this.applyMutationOverlay(page.items) };
  }

  async fetchFirstCharacters(sectionId: string, query: LibraryQuery = {}, signal?: AbortSignal) {
    const { server, clientId } = await this.sessionProvider();
    return this.serverApi.fetchFirstCharacters(server, clientId, sectionId, query, signal);
  }

  async fetchCollections(sectionId: string, signal?: AbortSignal): Promise<MediaItem[]> {
    const { server, clientId } = await this.sessionProvider();
    return this.serverApi.fetchCollections(server, clientId, sectionId, signal);
  }

  async fetchCollectionPage(
    collectionKey: string, offset = 0, limit = 60, signal?: AbortSignal, seenKeys: ReadonlySet<string> = new Set(),
  ): Promise<LibraryPage> {
    const { server, clientId } = await this.sessionProvider();
    const page = await this.serverApi.fetchCollectionPage(server, clientId, collectionKey, offset, limit, signal, seenKeys);
    return { ...page, items: this.applyMutationOverlay(page.items) };
  }

  async fetchByActor(
    sectionId: string, actorId: string, offset = 0, limit = 60, signal?: AbortSignal,
    seenKeys: ReadonlySet<string> = new Set(),
  ): Promise<LibraryPage> {
    if (!actorId.trim()) throw new Error('An actor ID is required');
    return this.fetchLibraryPage(sectionId, { actorId }, offset, limit, signal, seenKeys);
  }

  async genreGroups(sectionId: string) { return mergeGenreGroups(await this.genres(sectionId)); }

  applyMutationOverlay(items: readonly MediaItem[], rowId?: string): MediaItem[] {
    return applyMutationOverlay(items, this.mutations.getState(), rowId);
  }

  /** Call after confirmation with the loaded episodes for this scope. Progress counts completed writes. */
  async markEpisodes(
    episodes: readonly PlexMetadataDto[], watched: boolean, onProgress: (completed: number, total: number) => void,
  ): Promise<void> {
    if (episodes.some((episode) => episode.type !== 'episode' || !episode.ratingKey.trim())) {
      throw new Error('A scoped watched action needs loaded episode keys');
    }
    const session = await this.sessionProvider();
    const keys = [...new Set(episodes.map((episode) => episode.ratingKey))];
    onProgress(0, keys.length);
    let completed = 0;
    for (const key of keys) {
      const active = await this.sessionProvider();
      if (!sameScope(active, session)) throw new DOMException('Library session changed', 'AbortError');
      await this.serverApi.setWatched(active.server, active.clientId, key, watched);
      onProgress(++completed, keys.length);
    }
  }

  private async writeMutation(session: CatalogSession, action: LibraryMutation): Promise<void> {
    switch (action.kind) {
      case 'watched': return this.serverApi.setWatched(session.server, session.clientId, action.key, action.watched);
      case 'removeContinueWatching': return this.serverApi.removeFromContinueWatching(session.server, session.clientId, action.key);
      case 'removeWatchlist': return this.watchlistStore.remove(session, action.item);
    }
  }

  async sections(): Promise<LibrarySection[]> {
    const session = await this.sessionProvider();
    return this.getVideoSections(session, false);
  }

  async genres(sectionId: string): Promise<LibraryGenre[]> {
    const session = await this.sessionProvider();
    const key = `${session.server.id}|${sectionId}`;
    const cached = this.genresCache.get(key);
    if (cached && this.isFresh(cached)) return cached.value;

    const existing = this.genresInFlight.get(key);
    if (existing) return existing;

    const promise = (async (): Promise<LibraryGenre[]> => {
      try {
        const fresh = await this.serverApi.fetchGenres(session.server, session.clientId, sectionId);
        this.genresCache.set(key, {
          value: fresh,
          fetchedAtMs: this.clock(),
          ttlMs: this.genresCacheTtlMs,
        });
        return fresh;
      } catch (err) {
        if (cached) return cached.value;
        throw err;
      }
    })();

    this.genresInFlight.set(key, promise);
    try {
      return await promise;
    } finally {
      if (this.genresInFlight.get(key) === promise) {
        this.genresInFlight.delete(key);
      }
    }
  }

  async genreArtCandidates(
    sectionId: string,
    genreId: string,
    genreTitle?: string,
  ): Promise<string[]> {
    const session = await this.sessionProvider();
    const slug = genreTitle ? mapGenreTitleToDiscoverSlug(genreTitle) : null;
    const cacheKey = slug
      ? `discover|${slug}`
      : `library|${session.server.id}|${sectionId}|${genreId}`;
    const cached = this.genreArtCache.get(cacheKey);
    if (cached && this.isFresh(cached)) return cached.value;

    const existing = this.genreArtInFlight.get(cacheKey);
    if (existing) return existing;

    const promise = this.runWithGenreArtSlot(async () => {
      try {
        const candidates = slug
          ? await this.discoverApi.fetchGenreArtCandidates(session.authToken, session.clientId, slug)
          : await this.serverApi.fetchGenreArtCandidates(
              session.server,
              session.clientId,
              sectionId,
              genreId,
            );
        this.genreArtCache.set(cacheKey, {
          value: candidates,
          fetchedAtMs: this.clock(),
          ttlMs: GENRE_ART_TTL_MS,
        });
        return candidates;
      } catch {
        this.genreArtCache.set(cacheKey, {
          value: [],
          fetchedAtMs: this.clock(),
          ttlMs: GENRE_ART_ERROR_TTL_MS,
        });
        return [];
      }
    });

    this.genreArtInFlight.set(cacheKey, promise);
    try {
      return await promise;
    } finally {
      if (this.genreArtInFlight.get(cacheKey) === promise) {
        this.genreArtInFlight.delete(cacheKey);
      }
    }
  }

  private async runWithGenreArtSlot<T>(task: () => Promise<T>): Promise<T> {
    if (this.genreArtActiveCount >= GENRE_ART_CONCURRENCY) {
      await new Promise<void>((resolve) => {
        this.genreArtWaiters.push(resolve);
      });
    }
    this.genreArtActiveCount += 1;
    try {
      return await task();
    } finally {
      this.genreArtActiveCount -= 1;
      const next = this.genreArtWaiters.shift();
      if (next) next();
    }
  }

  async browse(sectionId: string, genreId?: string | null, signal?: AbortSignal): Promise<MediaItem[]> {
    const session = await this.sessionProvider();
    const [items, watchlistRes] = await Promise.all([
      this.serverApi.fetchSectionItems(session.server, session.clientId, sectionId, genreId, undefined, signal),
      this.getWatchlistKeys(session).catch(() => new Set<string>()),
    ]);
    return items.map((item) => {
      const discoverKey = itemDiscoverRatingKey(item);
      const onWatchlist = discoverKey !== null && watchlistRes.has(discoverKey);
      return item.onWatchlist === onWatchlist ? item : { ...item, onWatchlist };
    });
  }

  async discoverRows(): Promise<MediaRow[]> {
    const session = await this.sessionProvider();
    const [rows, index, watchlistKeys] = await Promise.all([
      this.getRawDiscoverRows(session),
      this.getIndexView(session).catch(() => null),
      this.getWatchlistKeys(session).catch(() => new Set<string>()),
    ]);
    return rows.map((row) => ({
      ...row,
      items: enrichWithAvailability(row.items, index, watchlistKeys),
    }));
  }

  /**
   * Returns Trending titles for Search without triggering the full 4-call Discover fan-out:
   * uses the cached `home.trending-plex` row if warm, otherwise fetches only that hub.
   */
  async trending(signal?: AbortSignal): Promise<MediaItem[]> {
    const session = await this.sessionProvider();
    let cachedTrending: MediaItem[] | null = null;
    if (
      this.cachedDiscoverToken === session.authToken &&
      this.cachedDiscoverRawRows &&
      this.isFresh(this.cachedDiscoverRawRows)
    ) {
      const found = this.cachedDiscoverRawRows.value.find(
        (r) => r.id === 'home.trending-plex' || r.title.toLowerCase().includes('trending'),
      );
      if (found) cachedTrending = found.items;
    }

    const [rawItems, index, watchlistKeys] = await Promise.all([
      cachedTrending !== null
        ? Promise.resolve(cachedTrending)
        : this.discoverApi.fetchTrending(session.authToken, session.clientId, signal),
      this.getIndexView(session).catch(() => null),
      this.getWatchlistKeys(session).catch(() => new Set<string>()),
    ]);
    return enrichWithAvailability(rawItems, index, watchlistKeys);
  }

  async related(item: MediaItem, signal?: AbortSignal): Promise<MediaItem[]> {
    const episodeLike = isItemEpisode(item) || isItemSeason(item);
    const discoverId =
      (episodeLike ? extractDiscoverRatingKey(item.grandparentGuid) : null) ??
      itemDiscoverRatingKey(item);
    const libraryKey = episodeLike ? item.grandparentRatingKey : itemLibraryRatingKey(item);
    if (!discoverId && !libraryKey) return [];

    const session = await this.sessionProvider();
    const [credits, similar, index, watchlistKeys] = await Promise.all([
      discoverId
        ? this.discoverApi.fetchRelated(session.authToken, session.clientId, discoverId, signal).catch(() => [])
        : Promise.resolve<MediaItem[]>([]),
      libraryKey
        ? this.serverApi.fetchSimilar(session.server, session.clientId, libraryKey, signal).catch(() => [])
        : Promise.resolve<MediaItem[]>([]),
      this.getIndexView(session).catch(() => null),
      this.getWatchlistKeys(session).catch(() => new Set<string>()),
    ]);

    const seen = new Set<string>();
    const mixed: MediaItem[] = [];
    for (const candidate of interleave(credits, similar)) {
      if (candidate.guid && (candidate.guid === item.guid || candidate.guid === item.grandparentGuid)) {
        continue;
      }
      const dedupKey = candidate.guid && candidate.guid.trim().length > 0 ? candidate.guid : candidate.ratingKey;
      if (seen.has(dedupKey)) continue;
      seen.add(dedupKey);
      mixed.push(candidate);
      if (mixed.length >= MAX_RELATED) break;
    }

    return enrichWithAvailability(mixed, index, watchlistKeys);
  }

  /** Recently watched movies and shows across the server's movie and show sections. */
  async watchHistory(signal?: AbortSignal): Promise<WatchedTitle[]> {
    const session = await this.sessionProvider();
    const sections = (await this.getVideoSections(session, false)).filter(isMovieOrShowSection);
    const results = await Promise.allSettled(sections.map((section) =>
      this.serverApi.fetchWatchHistory(session.server, session.clientId, section.id, signal)));
    if (results.length > 0 && results.every((result) => result.status === 'rejected')) {
      throw (results[0] as PromiseRejectedResult).reason;
    }
    return results.flatMap((result) => result.status === 'fulfilled' ? result.value : []);
  }

  /** Discover trending then fan favourites for a genre, with on-server availability. */
  async discoverGenreItems(discoverSlug: string): Promise<MediaItem[]> {
    const session = await this.sessionProvider();
    const shelves = DISCOVER_GENRE_SHELVES.filter((shelf) => shelf.key === 'trending' || shelf.key === 'genre-popular');
    const [contents, index, watchlistKeys] = await Promise.all([
      Promise.allSettled(shelves.map((shelf) =>
        this.discoverApi.fetchGenreShelf(session.authToken, session.clientId, discoverSlug, shelf))),
      this.getIndexView(session).catch(() => null),
      this.getWatchlistKeys(session).catch(() => new Set<string>()),
    ]);
    const items = contents.flatMap((result) => result.status === 'fulfilled' ? result.value.items : []);
    return enrichWithAvailability(items, index, watchlistKeys);
  }

  /** The server's unwatched titles in a genre (Browse slug), highest audience rating first. */
  async serverGenreItems(genreSlug: string, types: readonly string[], signal?: AbortSignal): Promise<MediaItem[]> {
    const session = await this.sessionProvider();
    const wanted = new Set(types.map((type) => type.toLowerCase()));
    const sections = (await this.getVideoSections(session, false))
      .filter((section) => wanted.has(section.type.toLowerCase()));
    const pages = await Promise.allSettled(sections.map(async (section) => {
      const group = (await this.genreGroups(section.id)).find((candidate) => candidate.slug === genreSlug);
      if (!group) return [];
      return this.serverApi.fetchUnwatchedInGenre(
        session.server, session.clientId, section.id, group.tagIds, SERVER_GENRE_PAGE_SIZE, signal);
    }));
    return pages.flatMap((result) => result.status === 'fulfilled' ? result.value : [])
      .sort((a, b) => (b.audienceRating ?? 0) - (a.audienceRating ?? 0));
  }

  async watchlist(): Promise<MediaItem[]> {
    const session = await this.sessionProvider();
    const [items, index] = await Promise.all([this.getRawWatchlist(session), this.getIndexView(session)]);
    return items.map((item) => enrichIndexedItem(item, index));
  }

  membership(discoverKey: string): Promise<Membership> { return this.watchlistStore.membership(discoverKey); }

  async isOnWatchlist(discoverKey: string): Promise<boolean> {
    return await this.membership(discoverKey) === 'member';
  }

  addToWatchlist(item: MediaItem): Promise<void> { return this.watchlistStore.add(item); }

  async removeFromWatchlist(item: MediaItem): Promise<void> {
    return this.watchlistStore.remove(await this.sessionProvider(), item);
  }

  /** A retry checks section stamps and retries any incomplete index instead of manufacturing a miss. */
  async availability(item: MediaItem, refresh = false): Promise<Availability> {
    if (itemLibraryRatingKey(item) === item.ratingKey) return { kind: 'available', key: item.ratingKey };
    const session = await this.sessionProvider().catch(() => null);
    if (!session) return { kind: 'unknown' };
    const index = await this.getIndexView(session, refresh);
    const state = enrichIndexedItem(item, index).availability;
    switch (state.kind) {
      case 'inLibrary': return { kind: 'available', key: state.ratingKey };
      case 'notInLibrary': return { kind: 'missing' };
      case 'unknown': return { kind: 'unknown' };
    }
  }

  /** `movie:<tmdb id>` / `tv:<tmdb id>` to library ratingKey across video sections. Sections that fail are skipped. */
  async tmdbLibraryIndex(): Promise<ReadonlyMap<string, string>> {
    const session = await this.sessionProvider();
    const scope = `${session.server.id}|${scopeFingerprint(session.authToken)}`;
    const cached = this.tmdbIndex;
    if (cached && cached.scope === scope && this.clock() - cached.atMs < this.indexTtlMs) return cached.promise;
    const promise = (async () => {
      const sections = await this.getVideoSections(session, false);
      const results = await Promise.allSettled(sections.map((section) =>
        this.serverApi.fetchSectionTmdbIndex(session.server, session.clientId, section.id)));
      if (sections.length > 0 && results.every((result) => result.status === 'rejected')) {
        throw new Error('Could not read the library');
      }
      const merged = new Map<string, string>();
      for (const result of results) {
        if (result.status !== 'fulfilled') continue;
        for (const [key, ratingKey] of result.value) if (!merged.has(key)) merged.set(key, ratingKey);
      }
      return merged;
    })();
    const entry = { scope, atMs: this.clock(), promise };
    this.tmdbIndex = entry;
    promise.catch(() => { if (this.tmdbIndex === entry) this.tmdbIndex = null; });
    return promise;
  }

  async readyFromWatchlist(): Promise<MediaItem[]> {
    const session = await this.sessionProvider();
    const [items, index] = await Promise.all([this.getRawWatchlist(session), this.getIndexView(session)]);
    return selectReadyFromWatchlist(items, index.verified);
  }

  async requested(): Promise<MediaItem[]> {
    const session = await this.sessionProvider();
    const [items, libraryIndex] = await Promise.all([
      this.getRawWatchlist(session),
      this.getLibraryIndex(session),
    ]);
    return selectRequestedFromWatchlist(items, libraryIndex);
  }

  async peekCachedAvailability(item: MediaItem): Promise<MediaAvailability | null> {
    const guid = item.guid?.trim() || null;
    if (!guid) return null;
    const session = await this.sessionProvider();
    if (this.cachedIndexServerId === session.server.id && this.cachedIndexAccount === scopeFingerprint(session.authToken) && this.cachedLibraryIndex) {
      const entry = this.cachedLibraryIndex.get(guid);
      if (entry) return inLibrary(entry.ratingKey);
    }
    return null;
  }

  async lookupAvailability(item: MediaItem): Promise<MediaAvailability> {
    const guid = item.guid?.trim() || null;
    if (!guid) return item.availability;
    const session = await this.sessionProvider();

    const now = this.clock();
    const fresh =
      this.cachedIndexServerId === session.server.id && this.cachedIndexAccount === scopeFingerprint(session.authToken) &&
      this.cachedLibraryIndex !== null &&
      this.cachedIndexCheckedAtMs > 0 &&
      now - this.cachedIndexCheckedAtMs < this.indexTtlMs;
    if (fresh && this.cachedLibraryIndex) {
      const cached = this.cachedLibraryIndex.get(guid);
      if (cached) return inLibrary(cached.ratingKey);
    }

    const fallback = await this.serverApi.findByGuid(session.server, session.clientId, guid);
    if (!fallback) return NOT_IN_LIBRARY;
    if (this.cachedIndexServerId === session.server.id && this.cachedIndexAccount === scopeFingerprint(session.authToken) && this.cachedLibraryIndex) {
      const next = new Map(this.cachedLibraryIndex);
      next.set(guid, fallback);
      this.cachedLibraryIndex = next;
      if (this.cachedIndexView) this.cachedIndexView = { ...this.cachedIndexView, entries: next };
    }
    return inLibrary(fallback.ratingKey);
  }

  invalidateCache(clearStorage = false): void {
    this.cachedSectionsServerId = null;
    this.cachedSections = null;
    this.sectionsInFlight = null;

    this.genresCache.clear();
    this.genresInFlight.clear();

    this.cachedDiscoverToken = null;
    this.cachedDiscoverRawRows = null;
    this.discoverInFlight = null;

    this.indexEpoch += 1;
    this.cachedIndexServerId = null;
    this.cachedIndexAccount = null;
    this.cachedIndexView = null;
    this.cachedIndexSections = null;
    this.cachedIndexCheckedAtMs = 0;
    this.cachedSectionIndices.clear();
    this.cachedLibraryIndex = null;
    this.indexInFlight = null;
    this.tmdbIndex = null;

    this.mutations.reset();
    this.watchlistStore.reset();
    this.stagedSearch.cancel();

    this.genreArtCache.clear();
    this.genreArtInFlight.clear();
    this.discoverApi.clearGenreCache();

    if (clearStorage) {
      this.indexCache?.clear();
    }
  }

  private async getVideoSections(
    session: CatalogSession,
    forceRefresh: boolean,
    allowStale = true,
  ): Promise<LibrarySection[]> {
    const serverId = session.server.id;
    if (
      !forceRefresh &&
      this.cachedSectionsServerId === serverId &&
      this.cachedSections &&
      this.isFresh(this.cachedSections)
    ) {
      return this.cachedSections.value;
    }
    if (!forceRefresh && this.sectionsInFlight && this.sectionsInFlight.serverId === serverId) {
      return this.sectionsInFlight.promise;
    }

    const previous = this.cachedSectionsServerId === serverId ? this.cachedSections : null;
    const promise = (async (): Promise<LibrarySection[]> => {
      try {
        const videoSections = (
          await this.serverApi.fetchSections(session.server, session.clientId)
        ).filter(isVideoLibrarySection);
        this.cachedSectionsServerId = serverId;
        this.cachedSections = {
          value: videoSections,
          fetchedAtMs: this.clock(),
          ttlMs: this.sectionsCacheTtlMs,
        };
        return videoSections;
      } catch (err) {
        if (allowStale && previous) return previous.value;
        throw err;
      }
    })();

    const inFlightEntry = { serverId, promise };
    this.sectionsInFlight = inFlightEntry;
    try {
      return await promise;
    } finally {
      if (this.sectionsInFlight === inFlightEntry) {
        this.sectionsInFlight = null;
      }
    }
  }

  private async getRawDiscoverRows(session: CatalogSession): Promise<MediaRow[]> {
    const token = session.authToken;
    if (
      this.cachedDiscoverToken === token &&
      this.cachedDiscoverRawRows &&
      this.isFresh(this.cachedDiscoverRawRows)
    ) {
      return this.cachedDiscoverRawRows.value;
    }
    if (this.discoverInFlight && this.discoverInFlight.token === token) {
      return this.discoverInFlight.promise;
    }

    const previous = this.cachedDiscoverToken === token ? this.cachedDiscoverRawRows : null;
    const promise = (async (): Promise<MediaRow[]> => {
      try {
        const rows = await this.discoverApi.fetchDiscoverRows(session.authToken, session.clientId);
        this.cachedDiscoverToken = token;
        this.cachedDiscoverRawRows = {
          value: rows,
          fetchedAtMs: this.clock(),
          ttlMs: this.discoverCacheTtlMs,
        };
        return rows;
      } catch (err) {
        if (previous) return previous.value;
        throw err;
      }
    })();

    const inFlightEntry = { token, promise };
    this.discoverInFlight = inFlightEntry;
    try {
      return await promise;
    } finally {
      if (this.discoverInFlight === inFlightEntry) {
        this.discoverInFlight = null;
      }
    }
  }

  private async getLibraryIndex(session: CatalogSession): Promise<ReadonlyMap<string, LibraryIndexEntry>> {
    return (await this.getIndexView(session)).entries;
  }

  private async getIndexView(session: CatalogSession, force = false): Promise<LibraryIndexView> {
    const serverId = session.server.id;
    const account = scopeFingerprint(session.authToken);
    if (this.cachedIndexServerId !== serverId || this.cachedIndexAccount !== account) {
      this.indexEpoch += 1;
      const persisted = this.indexCache?.load(serverId);
      const previous = persisted?.accountScope === account ? persisted : null;
      this.cachedIndexServerId = serverId;
      this.cachedIndexAccount = account;
      this.cachedIndexSections = null;
      this.cachedSectionIndices = new Map(Object.entries(previous?.sections ?? {}));
      this.cachedLibraryIndex = previous ? mergeSectionIndices(this.cachedSectionIndices) : null;
      this.cachedIndexView = null;
      this.cachedIndexCheckedAtMs = 0;
    }
    const now = this.clock();
    const fresh = this.cachedIndexSections === this.cachedSections?.value &&
      now - this.cachedIndexCheckedAtMs < this.indexTtlMs;
    if (!force && fresh && this.cachedIndexView) return this.cachedIndexView;
    if (this.indexInFlight?.serverId === serverId && this.indexInFlight.account === account) {
      return this.indexInFlight.promise;
    }

    const epoch = this.indexEpoch;
    const previous = this.cachedLibraryIndex;
    const retained = new Map(this.cachedSectionIndices);
    const promise = (async (): Promise<LibraryIndexView> => {
      let sections: LibrarySection[];
      try {
        sections = await this.getVideoSections(session, previous !== null || force, false);
      } catch {
        if (epoch === this.indexEpoch) this.cachedIndexView = null;
        return { ...emptyIndexView(), entries: previous ?? new Map() };
      }

      const next = new Map<string, PersistedSectionIndex>();
      const verified = new Map<string, PersistedSectionIndex>();
      const toFetch = sections.filter((section) => {
        const previousSection = retained.get(section.id);
        if (previousSection && section.changeStamp != null && previousSection.changeStamp === section.changeStamp &&
            (previousSection.complete || !force)) {
          next.set(section.id, previousSection);
          verified.set(section.id, previousSection);
          return false;
        }
        return true;
      });
      const results = await Promise.allSettled(toFetch.map((section) =>
        this.serverApi.fetchSectionIndex(session.server, session.clientId, section.id),
      ));
      results.forEach((result, i) => {
        const section = toFetch[i]!;
        if (result.status === 'fulfilled') {
          const record: PersistedSectionIndex = {
            changeStamp: section.changeStamp ?? null,
            entries: Object.fromEntries(result.value.entries),
            complete: result.value.complete,
          };
          next.set(section.id, record);
          verified.set(section.id, record);
        } else {
          const previousSection = retained.get(section.id);
          if (previousSection) next.set(section.id, previousSection);
        }
      });
      const completeKinds = new Set(['movie', 'show'].filter((kind) =>
        sections.filter((section) => section.type.toLowerCase() === kind).every((section) => verified.get(section.id)?.complete),
      ));
      const view = { entries: mergeSectionIndices(next), verified: mergeSectionIndices(verified), completeKinds };
      if (epoch !== this.indexEpoch) return emptyIndexView();
      this.cachedIndexCheckedAtMs = this.clock();
      this.cachedIndexSections = sections;
      this.cachedSectionIndices = next;
      this.cachedLibraryIndex = view.entries;
      this.cachedIndexView = view;

      if (results.some((result) => result.status === 'fulfilled') || next.size !== retained.size) {
        this.indexCache?.save({
          serverId, savedAtMs: this.cachedIndexCheckedAtMs, sections: Object.fromEntries(next), accountScope: account,
        });
      }
      return view;
    })();

    const entry = { serverId, account, promise };
    this.indexInFlight = entry;
    try { return await promise; }
    finally { if (this.indexInFlight === entry) this.indexInFlight = null; }
  }

  private async getRawWatchlist(session: CatalogSession): Promise<MediaItem[]> {
    return [...(await this.watchlistStore.read(session)).items];
  }

  private async getWatchlistKeys(session: CatalogSession): Promise<Set<string>> {
    const items = await this.getRawWatchlist(session);
    return new Set(items.flatMap((item) => itemDiscoverRatingKey(item) ?? []));
  }
}

export interface LibraryIndexView {
  entries: ReadonlyMap<string, LibraryIndexEntry>;
  verified: ReadonlyMap<string, LibraryIndexEntry>;
  completeKinds: ReadonlySet<string>;
}

export function emptyIndexView(): LibraryIndexView {
  return { entries: new Map(), verified: new Map(), completeKinds: new Set() };
}

export function enrichIndexedItem(item: MediaItem, index: LibraryIndexView): MediaItem {
  if (itemLibraryRatingKey(item) === item.ratingKey) return item;
  const match = item.guid ? index.verified.get(item.guid.trim()) : undefined;
  const availability = match ? inLibrary(match.ratingKey) :
    item.guid?.trim().toLowerCase().startsWith('plex://') && index.completeKinds.has(item.type)
      ? NOT_IN_LIBRARY : UNKNOWN_AVAILABILITY;
  return { ...item, availability, libraryAddedAt: match?.addedAt ?? null };
}
