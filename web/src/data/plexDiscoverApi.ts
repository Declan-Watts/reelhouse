import { mergeGenreGroups } from './libraryBrowse';
import type { GenreGroup } from './reelhouseContracts';
import { scopeFingerprint } from './sessionStore';
import { orderSavedTitles, type WatchlistContents } from './watchlistStore';
import type { AuthRecoveryCoordinator } from './authRecoveryCoordinator';
import {
  fetchWithTimeout,
  parseRetryAfterSeconds,
  PlexHttpError,
  retryIdempotentGet,
} from './http';
import { buildPlexHeaders, PLEX_DEFAULT_DEVICE_NAME } from './plexClientHeaders';
import {
  itemDiscoverRatingKey,
  metadataToMediaItem,
  NOT_IN_LIBRARY,
  UNKNOWN_AVAILABILITY,
  parseHubDto,
  parseMetadataContainer,
  parseMetadataDto,
  type MediaItem,
  type MediaRow,
  type PlexHubDto,
  type PlexMetadataDto,
  type PlexUserStateDto,
} from './plexModels';

export const DISCOVER_BASE_URL = 'https://discover.provider.plex.tv';
export const METADATA_BASE_URL = 'https://metadata.provider.plex.tv';
export const DEFAULT_DISCOVER_SEARCH_LIMIT = 20;
export const DEFAULT_MAX_HOME_HUBS = 3;
export const DEFAULT_HUB_PAGE_SIZE = 30;
export const DISCOVER_GENRE_ART_PAGE_SIZE = 10;
export const WATCHLIST_PAGE_SIZE = 100;
export const MAX_WATCHLIST_ITEMS = 1000;
const DISCOVER_TIMEOUT_MS = 12_000;

export const DISCOVER_GENRE_SLUGS = [
  'action',
  'animation',
  'anime',
  'comedy',
  'crime',
  'documentary',
  'drama',
  'family',
  'horror',
  'music',
  'news',
  'reality',
  'romance',
  'sci-fi-and-fantasy',
  'thriller',
  'war',
  'western',
] as const;

export type DiscoverGenreSlug = (typeof DISCOVER_GENRE_SLUGS)[number];

const DISCOVER_GENRE_SLUG_SET: ReadonlySet<string> = new Set<string>(DISCOVER_GENRE_SLUGS);

const DISCOVER_GENRE_ALIASES: Readonly<Record<string, DiscoverGenreSlug>> = {
  adventure: 'action',
  'science-fiction': 'sci-fi-and-fantasy',
  'sci-fi': 'sci-fi-and-fantasy',
  fantasy: 'sci-fi-and-fantasy',
  mystery: 'thriller',
  suspense: 'thriller',
  kids: 'family',
  children: 'family',
  musical: 'music',
  'reality-tv': 'reality',
};

export function mapGenreTitleToDiscoverSlug(title: string): DiscoverGenreSlug | null {
  const normalized = title
    .trim()
    .toLowerCase()
    .replace(/&/g, ' and ')
    .replace(/\s+/g, '-')
    .replace(/-+/g, '-')
    .replace(/^-|-$/g, '');
  if (normalized.length === 0) return null;
  const candidate = DISCOVER_GENRE_ALIASES[normalized] ?? normalized;
  return DISCOVER_GENRE_SLUG_SET.has(candidate) ? (candidate as DiscoverGenreSlug) : null;
}

export interface DiscoverGenre {
  slug: string;
  title: string;
  group: GenreGroup;
}

export const DISCOVER_GENRE_SHELVES = [
  { key: 'trending', label: 'Trending' },
  { key: 'genre-popular', label: 'Fan favorites' },
  { key: 'top-watchlisted', label: 'Most watchlisted this week' },
  { key: 'recently-released', label: 'New releases' },
] as const;

export type DiscoverGenreShelf = (typeof DISCOVER_GENRE_SHELVES)[number];
export interface DiscoverShelfContents { title: string; items: MediaItem[] }

export function discoverShelfEndpoint(slug: string, shelf: DiscoverGenreShelf): string {
  return shelf.key === 'trending' ? `trending-${slug}` : shelf.key;
}

export function parseDiscoverGenres(body: string): DiscoverGenre[] {
  const root = JSON.parse(body) as {
    MediaContainer?: { Directory?: Array<{ key?: unknown; title?: unknown }> };
  };
  if (!root?.MediaContainer) throw new Error('Discover genre directory is missing');

  const genres = new Map<string, DiscoverGenre>();
  for (const entry of root.MediaContainer.Directory ?? []) {
    if (typeof entry?.key !== 'string' || typeof entry.title !== 'string') continue;
    const matches = /^\/library\/categories\/([a-z0-9]+(?:-[a-z0-9]+)*)$/.exec(entry.key);
    const slug = matches?.[1];
    const title = entry.title.trim();
    if (!slug || !title || genres.has(slug)) continue;
    const [group] = mergeGenreGroups([{ id: slug, title: slug.replaceAll('-', ' ') }]);
    if (group) genres.set(slug, { slug, title, group: { ...group, label: title, tagIds: [] } });
  }
  return [...genres.values()];
}

export function parseDiscoverGenreShelf(body: string, shelf: DiscoverGenreShelf): DiscoverShelfContents {
  const root = JSON.parse(body) as { MediaContainer?: { title?: unknown } };
  if (!root?.MediaContainer) throw new Error('Discover genre shelf is missing');
  const title = typeof root.MediaContainer.title === 'string' ? root.MediaContainer.title.trim() : '';
  return { title: title || shelf.label, items: parseDiscoverItems(body) };
}

export const PREFERRED_HOME_HUB_IDS = [
  'home.trending-plex',
  'home.top_watchlisted',
  'home.coming-soon',
  'home.highly-anticipated-movies',
] as const;

const DISCOVER_TITLE_TYPES = new Set(['movie', 'show']);
const EXCLUDED_HUB_TYPES = new Set(['clip', 'directory']);
const EXCLUDED_HUB_STYLES = new Set(['button', 'availabilityPlatforms']);

function isDiscoverTitle(dto: PlexMetadataDto): boolean {
  return (
    dto.ratingKey.trim().length > 0 &&
    dto.title.trim().length > 0 &&
    DISCOVER_TITLE_TYPES.has(dto.type.toLowerCase())
  );
}

function isMediaHub(hub: PlexHubDto): boolean {
  if (!hub.title || hub.title.trim().length === 0) return false;
  if (hub.type && EXCLUDED_HUB_TYPES.has(hub.type.toLowerCase())) return false;
  if (hub.style && EXCLUDED_HUB_STYLES.has(hub.style)) return false;
  return hub.metadata.length > 0 || Boolean(hub.key && hub.key.trim().length > 0);
}

export function selectDiscoverHomeHubs(
  hubs: PlexHubDto[],
  maxHubs: number = DEFAULT_MAX_HOME_HUBS,
): PlexHubDto[] {
  const eligible = hubs.filter(isMediaHub);
  const preferredRank = new Map<string, number>();
  PREFERRED_HOME_HUB_IDS.forEach((id, index) => preferredRank.set(id, index));

  const ordered = eligible
    .map((hub, index) => ({ hub, index }))
    .sort((a, b) => {
      const rankA = a.hub.hubIdentifier ? (preferredRank.get(a.hub.hubIdentifier) ?? Number.MAX_SAFE_INTEGER) : Number.MAX_SAFE_INTEGER;
      const rankB = b.hub.hubIdentifier ? (preferredRank.get(b.hub.hubIdentifier) ?? Number.MAX_SAFE_INTEGER) : Number.MAX_SAFE_INTEGER;
      if (rankA !== rankB) return rankA - rankB;
      return a.index - b.index;
    })
    .map((entry) => entry.hub);

  return ordered.slice(0, Math.max(0, maxHubs));
}

export function parseDiscoverSearch(json: string): MediaItem[] {
  if (!json.trim()) return [];
  const root = JSON.parse(json) as {
    MediaContainer?: {
      SearchResults?: Array<{
        SearchResult?: Array<{ Metadata?: unknown }>;
      }>;
    };
  };
  const groups = root.MediaContainer?.SearchResults ?? [];
  const items: MediaItem[] = [];
  for (const group of groups) {
    for (const res of group.SearchResult ?? []) {
      const dto = parseMetadataDto(res.Metadata);
      if (dto && isDiscoverTitle(dto)) {
        items.push(metadataToMediaItem(dto, NOT_IN_LIBRARY));
      }
    }
  }
  return items;
}

export function parseDiscoverHubs(json: string): PlexHubDto[] {
  if (!json.trim()) return [];
  const root = JSON.parse(json) as { MediaContainer?: { Hub?: unknown[] } };
  const hubs = root.MediaContainer?.Hub ?? [];
  return hubs.map(parseHubDto).filter((h): h is PlexHubDto => h !== null);
}

export function parseDiscoverItems(json: string, onWatchlist = false): MediaItem[] {
  return parseMetadataContainer(json)
    .filter(isDiscoverTitle)
    .map((dto) => metadataToMediaItem(dto, NOT_IN_LIBRARY, onWatchlist));
}

interface WatchlistPage {
  valid: boolean;
  items: MediaItem[];
  rawCount: number;
  totalSize: number | null;
}

function parseWatchlistPage(json: string): WatchlistPage {
  if (!json.trim()) return { items: [], rawCount: 0, totalSize: null, valid: false };
  const root = JSON.parse(json) as {
    MediaContainer?: {
      size?: number;
      totalSize?: number;
      Metadata?: unknown[];
      Hub?: unknown[];
    };
  };
  const container = root.MediaContainer;
  if (!container) return { items: [], rawCount: 0, totalSize: null, valid: false };
  const direct = Array.isArray(container.Metadata) ? container.Metadata : [];
  const rawDtos =
    direct.length > 0
      ? direct.map(parseMetadataDto).filter((d): d is PlexMetadataDto => d !== null)
      : (Array.isArray(container.Hub) ? container.Hub : [])
          .map(parseHubDto)
          .filter((h): h is PlexHubDto => h !== null)
          .flatMap((h) => h.metadata);
  const items = rawDtos
    .filter(isDiscoverTitle)
    .map((dto) => metadataToMediaItem(dto, UNKNOWN_AVAILABILITY, true));
  const rawCount = typeof container.size === 'number' ? container.size : rawDtos.length;
  const totalSize = typeof container.totalSize === 'number' ? container.totalSize : null;
  return { items, rawCount, totalSize, valid: true };
}

export function parseUserState(json: string): PlexUserStateDto | null {
  if (!json.trim()) return null;
  const root = JSON.parse(json) as {
    MediaContainer?: {
      UserState?: Array<{
        ratingKey?: string;
        type?: string;
        viewCount?: number;
        viewOffset?: number;
        watchlistedAt?: number;
      }>;
    };
  };
  const found = (root.MediaContainer?.UserState ?? []).find(
    (s) => typeof s.ratingKey === 'string' && s.ratingKey.trim().length > 0,
  );
  if (!found || !found.ratingKey) return null;
  return {
    ratingKey: found.ratingKey,
    type: found.type,
    viewCount: found.viewCount ?? 0,
    viewOffset: found.viewOffset ?? 0,
    watchlistedAt: found.watchlistedAt,
  };
}

/** Genre shelves refresh like Discover rows instead of living until the tab closes. */
export const GENRE_CACHE_TTL_MS = 10 * 60 * 1000;

interface GenreCacheEntry<T> {
  value: Promise<T>;
  at: number;
}

export class PlexDiscoverApi {
  private readonly deviceName: string;
  private readonly discoverUrl: URL;
  private readonly fetchFn: typeof fetch;
  private readonly authRecovery?: AuthRecoveryCoordinator;
  private readonly clock: () => number;

  constructor(options?: {
    deviceName?: string;
    discoverBaseUrl?: string;
    fetchFn?: typeof fetch;
    authRecovery?: AuthRecoveryCoordinator;
    clock?: () => number;
  }) {
    this.deviceName = options?.deviceName ?? PLEX_DEFAULT_DEVICE_NAME;
    this.discoverUrl = new URL((options?.discoverBaseUrl ?? DISCOVER_BASE_URL).replace(/\/+$/, ''));
    this.fetchFn = options?.fetchFn ?? ((input, init) => fetch(input, init));
    this.authRecovery = options?.authRecovery;
    this.clock = options?.clock ?? Date.now;
  }

  async search(
    accountToken: string,
    clientId: string,
    query: string,
    limit: number = DEFAULT_DISCOVER_SEARCH_LIMIT,
    signal?: AbortSignal,
  ): Promise<MediaItem[]> {
    const trimmed = query.trim();
    if (trimmed.length === 0) return [];
    const url = new URL('/library/search', this.discoverUrl);
    url.searchParams.set('query', trimmed);
    url.searchParams.set('limit', String(limit));
    url.searchParams.set('searchTypes', 'movies,tv');
    url.searchParams.set('searchProviders', 'discover');
    url.searchParams.set('includeMetadata', '1');
    return parseDiscoverSearch(await this.fetchBody(accountToken, clientId, url, false, signal));
  }

  async fetchHomeHubs(
    accountToken: string,
    clientId: string,
    signal?: AbortSignal,
  ): Promise<PlexHubDto[]> {
    const url = new URL('/hubs/sections/home', this.discoverUrl);
    return parseDiscoverHubs(await this.fetchBody(accountToken, clientId, url, false, signal));
  }

  async fetchHubItems(
    accountToken: string,
    clientId: string,
    hubKey: string,
    signal?: AbortSignal,
  ): Promise<MediaItem[]> {
    const url = this.resolveSafeUrl(this.discoverUrl, hubKey);
    if (!url.searchParams.has('X-Plex-Container-Size')) {
      url.searchParams.set('X-Plex-Container-Start', '0');
      url.searchParams.set('X-Plex-Container-Size', String(DEFAULT_HUB_PAGE_SIZE));
    }
    return parseDiscoverItems(await this.fetchBody(accountToken, clientId, url, true, signal));
  }

  async fetchTrending(
    accountToken: string,
    clientId: string,
    signal?: AbortSignal,
  ): Promise<MediaItem[]> {
    return this.fetchHubItems(accountToken, clientId, '/hubs/sections/home/trending-plex', signal);
  }

  async fetchDiscoverRows(
    accountToken: string,
    clientId: string,
    maxHubs: number = DEFAULT_MAX_HOME_HUBS,
    signal?: AbortSignal,
  ): Promise<MediaRow[]> {
    const selectedHubs = selectDiscoverHomeHubs(
      await this.fetchHomeHubs(accountToken, clientId, signal),
      maxHubs,
    );
    if (selectedHubs.length === 0) return [];

    const results = await Promise.allSettled(
      selectedHubs.map(async (hub): Promise<MediaRow | null> => {
        const title = (hub.title ?? '').trim();
        const rowId =
          (hub.hubIdentifier && hub.hubIdentifier.trim().length > 0 ? hub.hubIdentifier : null) ??
          (hub.key && hub.key.trim().length > 0 ? hub.key : null) ??
          title;
        if (hub.metadata.length > 0) {
          const items = hub.metadata
            .filter(isDiscoverTitle)
            .map((dto) => metadataToMediaItem(dto, NOT_IN_LIBRARY));
          return items.length > 0
            ? { id: rowId, title, cardStyle: 'POSTER_2_3', items }
            : null;
        }
        if (!hub.key) return null;
        const items = await this.fetchHubItems(accountToken, clientId, hub.key, signal);
        return items.length > 0
          ? { id: rowId, title, cardStyle: 'POSTER_2_3', items }
          : null;
      }),
    );

    if (results.every((r) => r.status === 'rejected')) {
      const firstRejected = results[0];
      if (firstRejected && firstRejected.status === 'rejected') {
        throw firstRejected.reason;
      }
    }

    const rows: MediaRow[] = [];
    for (const r of results) {
      if (r.status === 'fulfilled' && r.value !== null) {
        rows.push(r.value);
      }
    }
    return rows;
  }

  async fetchTitle(
    accountToken: string,
    clientId: string,
    discoverKey: string,
    signal?: AbortSignal,
  ): Promise<PlexMetadataDto> {
    const url = new URL(`/library/metadata/${encodeURIComponent(discoverKey)}`, this.discoverUrl);
    const body = await this.fetchBody(accountToken, clientId, url, false, signal);
    const found = parseMetadataContainer(body).find(
      (dto) => dto.title.trim().length > 0 && (dto.type === 'movie' || dto.type === 'show'),
    );
    if (!found) {
      throw new Error('Title details were missing');
    }
    return found;
  }

  async fetchRelated(
    accountToken: string,
    clientId: string,
    discoverRatingKey: string,
    signal?: AbortSignal,
  ): Promise<MediaItem[]> {
    const id = discoverRatingKey.trim();
    if (id.length === 0) return [];
    const url = new URL(`/library/metadata/${encodeURIComponent(id)}/more-from-credits`, this.discoverUrl);
    const items = parseDiscoverItems(await this.fetchBody(accountToken, clientId, url, true, signal));
    const seen = new Set<string>();
    const filtered: MediaItem[] = [];
    for (const item of items) {
      if (itemDiscoverRatingKey(item) === id) continue;
      const dedupKey = item.guid && item.guid.trim().length > 0 ? item.guid : item.ratingKey;
      if (seen.has(dedupKey)) continue;
      seen.add(dedupKey);
      filtered.push(item);
    }
    return filtered;
  }

  async fetchWatchlist(accountToken: string, clientId: string, signal?: AbortSignal): Promise<MediaItem[]> {
    return (await this.fetchWatchlistContents(accountToken, clientId, signal)).items;
  }

  async fetchWatchlistContents(accountToken: string, clientId: string, signal?: AbortSignal): Promise<WatchlistContents> {
    const collected = new Map<string, MediaItem>();
    let start = 0;
    let complete = false;
    while (start < MAX_WATCHLIST_ITEMS) {
      const url = new URL('/library/sections/watchlist/all', this.discoverUrl);
      url.searchParams.set('X-Plex-Container-Start', String(start));
      url.searchParams.set('X-Plex-Container-Size', String(WATCHLIST_PAGE_SIZE));
      url.searchParams.set('includeUserState', '1');
      const body = await this.fetchBody(accountToken, clientId, url, false, signal);
      const page = parseWatchlistPage(body);
      const previousCount = collected.size;
      for (const item of page.items) {
        const key = itemDiscoverRatingKey(item) ?? item.ratingKey;
        if (!collected.has(key)) collected.set(key, item);
      }
      const next = start + page.rawCount;
      const total = page.totalSize;
      const repeated = page.rawCount > 0 && collected.size === previousCount;
      complete = page.valid && !repeated && (total !== null ? next === total : page.rawCount < WATCHLIST_PAGE_SIZE);
      if (complete || page.rawCount <= 0 || repeated) break;
      start = next;
    }
    return {
      items: orderSavedTitles([...collected.values()].slice(0, MAX_WATCHLIST_ITEMS)),
      complete: complete && collected.size <= MAX_WATCHLIST_ITEMS,
    };
  }

  async addToWatchlist(
    accountToken: string,
    clientId: string,
    discoverRatingKey: string,
    signal?: AbortSignal,
  ): Promise<void> {
    const id = discoverRatingKey.trim();
    if (id.length === 0) throw new Error('discoverRatingKey must not be blank');
    const url = new URL('/actions/addToWatchlist', this.discoverUrl);
    url.searchParams.set('ratingKey', id);
    await this.sendPut(accountToken, clientId, url, signal);
  }

  async removeFromWatchlist(
    accountToken: string,
    clientId: string,
    discoverRatingKey: string,
    signal?: AbortSignal,
  ): Promise<void> {
    const id = discoverRatingKey.trim();
    if (id.length === 0) throw new Error('discoverRatingKey must not be blank');
    const url = new URL('/actions/removeFromWatchlist', this.discoverUrl);
    url.searchParams.set('ratingKey', id);
    await this.sendPut(accountToken, clientId, url, signal);
  }

  private readonly genreDirectories = new Map<string, GenreCacheEntry<DiscoverGenre[]>>();
  private readonly genreShelves = new Map<string, GenreCacheEntry<DiscoverShelfContents>>();

  clearGenreCache(): void {
    this.genreDirectories.clear();
    this.genreShelves.clear();
  }

  fetchGenreDirectory(accountToken: string, clientId: string): Promise<DiscoverGenre[]> {
    return this.readGenreCache(this.genreDirectories, scopeFingerprint(accountToken), async () => {
      const url = new URL('/library/categories', this.discoverUrl);
      return parseDiscoverGenres(await this.fetchBody(accountToken, clientId, url));
    });
  }

  fetchGenreShelf(
    accountToken: string,
    clientId: string,
    slug: string,
    shelf: DiscoverGenreShelf,
  ): Promise<DiscoverShelfContents> {
    const key = `${scopeFingerprint(accountToken)}:${slug}:${shelf.key}`;
    return this.readGenreCache(this.genreShelves, key, async () => {
      const url = new URL(
        `/library/categories/${encodeURIComponent(slug)}/${encodeURIComponent(discoverShelfEndpoint(slug, shelf))}`,
        this.discoverUrl,
      );
      return parseDiscoverGenreShelf(await this.fetchBody(accountToken, clientId, url), shelf);
    });
  }

  private readGenreCache<T>(
    cache: Map<string, GenreCacheEntry<T>>, key: string, load: () => Promise<T>,
  ): Promise<T> {
    const now = this.clock();
    for (const [cachedKey, entry] of cache) {
      if (now - entry.at >= GENRE_CACHE_TTL_MS) cache.delete(cachedKey);
    }
    const existing = cache.get(key);
    if (existing) return existing.value;
    const value = load().catch((error: unknown) => {
      if (cache.get(key)?.value === value) cache.delete(key);
      throw error;
    });
    cache.set(key, { value, at: now });
    return value;
  }

  async fetchGenreArtCandidates(
    accountToken: string,
    clientId: string,
    slug: DiscoverGenreSlug,
    signal?: AbortSignal,
  ): Promise<string[]> {
    const encoded = encodeURIComponent(slug);
    const url = new URL(`/library/categories/${encoded}/trending-${encoded}`, this.discoverUrl);
    url.searchParams.set('X-Plex-Container-Start', '0');
    url.searchParams.set('X-Plex-Container-Size', String(DISCOVER_GENRE_ART_PAGE_SIZE));
    const items = parseMetadataContainer(
      await this.fetchBody(accountToken, clientId, url, true, signal),
    );
    const seen = new Set<string>();
    const urls: string[] = [];
    for (const dto of items) {
      const art = dto.art?.trim() ?? '';
      const lower = art.toLowerCase();
      if ((lower.startsWith('https://') || lower.startsWith('http://')) && !seen.has(art)) {
        seen.add(art);
        urls.push(art);
      }
    }
    return urls;
  }

  async fetchUserState(
    accountToken: string,
    clientId: string,
    discoverRatingKey: string,
    signal?: AbortSignal,
  ): Promise<PlexUserStateDto | null> {
    const id = discoverRatingKey.trim();
    if (id.length === 0) return null;
    const url = new URL(`/library/metadata/${encodeURIComponent(id)}/userState`, this.discoverUrl);
    return parseUserState(await this.fetchBody(accountToken, clientId, url, true, signal));
  }

  private async fetchBody(
    accountToken: string,
    clientId: string,
    url: URL,
    allowNotFound = false,
    signal?: AbortSignal,
  ): Promise<string> {
    try {
      return await retryIdempotentGet(
        async () => {
          const response = await fetchWithTimeout(
            this.fetchFn,
            url.toString(),
            {
              method: 'GET',
              headers: buildPlexHeaders(clientId, this.deviceName, accountToken),
            },
            { timeoutMs: DISCOVER_TIMEOUT_MS, signal },
          );
          if (allowNotFound && response.status === 404) return '{}';
          if (!response.ok) {
            throw new PlexHttpError({
              status: response.status,
              target: 'discover',
              message: `Plex catalogue returned HTTP ${response.status} for ${url.pathname}`,
              path: url.pathname,
              retryAfterSeconds: parseRetryAfterSeconds(response),
            });
          }
          return response.text();
        },
        { signal },
      );
    } catch (error) {
      if (error instanceof PlexHttpError && error.status === 401) {
        await this.authRecovery?.handleAccountUnauthorized(clientId, accountToken);
      }
      throw error;
    }
  }

  private async sendPut(
    accountToken: string,
    clientId: string,
    url: URL,
    signal?: AbortSignal,
  ): Promise<void> {
    const response = await fetchWithTimeout(
      this.fetchFn,
      url.toString(),
      {
        method: 'PUT',
        headers: buildPlexHeaders(clientId, this.deviceName, accountToken),
      },
      { timeoutMs: DISCOVER_TIMEOUT_MS, signal },
    );
    if (!response.ok) {
      if (response.status === 401) {
        await this.authRecovery?.handleAccountUnauthorized(clientId, accountToken);
      }
      throw new PlexHttpError({
        status: response.status,
        target: 'discover',
        message: `Plex catalogue returned HTTP ${response.status} for ${url.pathname}`,
        path: url.pathname,
        retryAfterSeconds: parseRetryAfterSeconds(response),
      });
    }
  }

  private resolveSafeUrl(base: URL, path: string): URL {
    const trimmed = path.trim();
    if (!trimmed.startsWith('/') || trimmed.startsWith('//')) {
      throw new Error('Refusing to follow non-relative path');
    }
    const resolved = new URL(trimmed, base);
    if (resolved.protocol !== base.protocol || resolved.host !== base.host) {
      throw new Error('Refusing to send Plex token to unexpected host');
    }
    return resolved;
  }
}
