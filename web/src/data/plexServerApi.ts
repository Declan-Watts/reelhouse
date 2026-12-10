import type { TitleEntry } from '../nav/routes';
import type { AuthRecoveryCoordinator } from './authRecoveryCoordinator';
import {
  fetchWithTimeout,
  parseRetryAfterSeconds,
  PlexHttpError,
  readWithTimeout,
  retryIdempotentGet,
} from './http';
import {
  forgetTranscodeSession,
  rememberedTranscodeSessions,
  rememberTranscodeSession,
} from './transcodeSessions';
import { buildPlexHeaders, PLEX_DEFAULT_DEVICE_NAME } from './plexClientHeaders';
import { parseWatchHistory, WATCH_HISTORY_PAGE_SIZE, type WatchedTitle } from './homeRecommendations';
import {
  isMetadataEpisode,
  isMetadataShow,
  parseLibraryGenres,
  parseLibraryGuidIndex,
  parseLibrarySearchHubs,
  parseLibrarySections,
  parseSectionIndex,
  parseMediaContainer,
  parseMetadataContainer,
  type LibraryGenre,
  type LibraryIndexEntry,
  type LibrarySection,
  type MediaItem,
  type MediaRow,
  type PlexMetadataDto,
  type SelectedServer,
  type SectionIndex,
} from './plexModels';
import {
  buildTimelineRequest,
  PlaybackRequestError,
  transcodeDecisionUrl,
  type TimelineState,
  type TranscodeOptions,
} from './plexPlayback';
import { parseApprovedDecision } from './playbackMetadata';
import { applyLibraryQuery, parseFirstCharacters, parseLibraryPage } from './libraryBrowse';
import type { FirstCharacter, LibraryPage, LibraryQuery, ShowHeader, TranscodeDecision } from './reelhouseContracts';
import type { PlexDetail, PlexSeason } from './plexShow';
import type { ServerConnectionManager } from './serverConnectionManager';
import { parseTmdbGuidIndex } from './tmdbLibrary';

export const ROW_CONTINUE_WATCHING = 'continue_watching';
export const ROW_ON_DECK = 'on_deck';
export const ROW_RECENTLY_ADDED = 'recently_added';
export const DEFAULT_SERVER_SEARCH_LIMIT = 10;
export const HOME_HUB_PAGE_SIZE = 30;
const CONTINUE_WATCHING_HUB = '/hubs/continueWatching';
const ON_DECK_HUB = '/library/onDeck';
const FAST_TIMEOUT_MS = 10_000;
const DEFAULT_TIMEOUT_MS = 15_000;
const INDEX_TIMEOUT_MS = 25_000;

export const INDEX_EXCLUDE_ELEMENTS =
  'Media,Genre,Director,Writer,Role,Country,Collection,Similar,Guid,UltraBlurColors,Image';
export const INDEX_EXCLUDE_FIELDS =
  'summary,tagline,thumb,art,studio,contentRating,contentRatingAge,audienceRating,' +
  'audienceRatingImage,rating,ratingImage,originallyAvailableAt,primaryExtraKey,' +
  'chapterSource,slug,loudnessAnalysisVersion,mediaCount,mediaCountOptimized,' +
  'duration,year,updatedAt';

const VIDEO_RECENTLY_ADDED_TYPES = new Set(['movie', 'show', 'season', 'episode']);

export function filterVideoMediaItems(items: readonly MediaItem[]): MediaItem[] {
  return items.filter((item) => VIDEO_RECENTLY_ADDED_TYPES.has(item.type.toLowerCase()));
}

function continueWatchingRow(items: MediaItem[]): MediaRow | null {
  return items.length === 0 ? null : {
    id: ROW_CONTINUE_WATCHING,
    title: 'Continue Watching',
    cardStyle: 'LANDSCAPE_16_9',
    items,
  };
}

export function assembleSeasonsFromLeaves(
  seasons: readonly PlexMetadataDto[],
  allEpisodes: readonly PlexMetadataDto[],
): PlexSeason[] {
  const byParentKey = new Map<string, PlexMetadataDto[]>();
  const byParentIndex = new Map<number, PlexMetadataDto[]>();
  for (const ep of allEpisodes) {
    const parentKey = ep.parentRatingKey?.trim();
    if (parentKey) {
      const list = byParentKey.get(parentKey) ?? [];
      list.push(ep);
      byParentKey.set(parentKey, list);
    } else if (ep.parentIndex !== undefined) {
      const list = byParentIndex.get(ep.parentIndex) ?? [];
      list.push(ep);
      byParentIndex.set(ep.parentIndex, list);
    }
  }
  return seasons.map((season) => {
    const raw =
      byParentKey.get(season.ratingKey) ??
      (season.index !== undefined ? byParentIndex.get(season.index) : undefined) ??
      [];
    const episodes = raw
      .slice()
      .sort((a, b) => (a.index ?? Number.MAX_SAFE_INTEGER) - (b.index ?? Number.MAX_SAFE_INTEGER))
      .map((ep) => (ep.parentIndex != null ? ep : { ...ep, parentIndex: season.index }));
    return { metadata: season, episodes };
  });
}

async function mapWithConcurrency<T, R>(
  items: T[],
  limit: number,
  fn: (item: T) => Promise<R>,
): Promise<R[]> {
  const results = new Array<R>(items.length);
  let nextIndex = 0;

  async function worker(): Promise<void> {
    while (nextIndex < items.length) {
      const idx = nextIndex++;
      const item = items[idx];
      if (item !== undefined) {
        results[idx] = await fn(item);
      }
    }
  }

  const workers = Array.from({ length: Math.min(limit, items.length) }, () => worker());
  await Promise.all(workers);
  return results;
}

export class PlexServerApi {
  private readonly deviceName: string;
  private readonly fetchFn: typeof fetch;
  private readonly connectionManager?: ServerConnectionManager;
  private readonly authRecovery?: AuthRecoveryCoordinator;

  constructor(options?: {
    deviceName?: string;
    fetchFn?: typeof fetch;
    connectionManager?: ServerConnectionManager;
    authRecovery?: AuthRecoveryCoordinator;
  }) {
    this.deviceName = options?.deviceName ?? PLEX_DEFAULT_DEVICE_NAME;
    this.fetchFn = options?.fetchFn ?? ((input, init) => fetch(input, init));
    this.connectionManager = options?.connectionManager;
    this.authRecovery = options?.authRecovery;
  }

  async fetchHomeRows(
    server: SelectedServer,
    clientId: string,
    signal?: AbortSignal,
  ): Promise<MediaRow[]> {
    return this.withServer(
      server,
      clientId,
      async (activeServer) => {
        const [cwResult, recentResult] = await Promise.allSettled([
          this.fetchHomeHub(activeServer, clientId, CONTINUE_WATCHING_HUB, signal),
          this.fetchHomeHub(activeServer, clientId, '/library/recentlyAdded', signal),
        ]);

        const cwFromHub = cwResult.status === 'fulfilled' ? cwResult.value : [];
        let onDeckResult: PromiseSettledResult<MediaItem[]>;
        if (cwFromHub.length === 0) {
          try {
            const onDeck = await this.fetchHomeHub(activeServer, clientId, ON_DECK_HUB, signal);
            onDeckResult = { status: 'fulfilled', value: onDeck };
          } catch (reason) {
            onDeckResult = { status: 'rejected', reason };
          }
        } else {
          onDeckResult = { status: 'fulfilled', value: [] };
        }

        if (
          cwResult.status === 'rejected' &&
          onDeckResult.status === 'rejected' &&
          recentResult.status === 'rejected'
        ) {
          throw cwResult.reason ?? new Error(`Unable to load library from ${activeServer.name}`);
        }

        const allOnDeck = onDeckResult.status === 'fulfilled' ? onDeckResult.value : [];
        const cwItems = cwFromHub.length > 0 ? cwFromHub : allOnDeck;
        const shownKeys = new Set(cwItems.map((i) => i.ratingKey));
        const onDeckItems = allOnDeck.filter((i) => !shownKeys.has(i.ratingKey));
        const recentlyAddedItems = filterVideoMediaItems(
          recentResult.status === 'fulfilled' ? recentResult.value : [],
        );

        const rows: MediaRow[] = [];
        const continueRow = continueWatchingRow(cwItems);
        if (continueRow) rows.push(continueRow);
        if (onDeckItems.length > 0) {
          rows.push({
            id: ROW_ON_DECK,
            title: 'On Deck',
            cardStyle: 'POSTER_2_3',
            items: onDeckItems,
          });
        }
        if (recentlyAddedItems.length > 0) {
          rows.push({
            id: ROW_RECENTLY_ADDED,
            title: 'Recently Added',
            cardStyle: 'POSTER_2_3',
            items: recentlyAddedItems,
          });
        }
        return rows;
      },
      signal,
    );
  }

  async fetchContinueWatching(
    server: SelectedServer,
    clientId: string,
    signal?: AbortSignal,
  ): Promise<MediaRow | null> {
    return this.withServer(server, clientId, async (activeServer) => {
      const hub = await this.fetchHomeHub(activeServer, clientId, CONTINUE_WATCHING_HUB, signal);
      const items = hub.length > 0 ? hub : await this.fetchHomeHub(activeServer, clientId, ON_DECK_HUB, signal);
      signal?.throwIfAborted();
      return continueWatchingRow(items);
    }, signal);
  }

  private fetchHomeHub(
    server: SelectedServer,
    clientId: string,
    path: string,
    signal?: AbortSignal,
  ): Promise<MediaItem[]> {
    return this.fetchContainer(
      server,
      clientId,
      `${path}?X-Plex-Container-Start=0&X-Plex-Container-Size=${HOME_HUB_PAGE_SIZE}`,
      true,
      FAST_TIMEOUT_MS,
      signal,
    );
  }

  async fetchDetail(
    server: SelectedServer,
    clientId: string,
    ratingKey: string,
    signal?: AbortSignal,
  ): Promise<PlexDetail> {
    const selected = await this.fetchMetadata(server, clientId, ratingKey, { includeOnDeck: true, signal });
    const entry = entryForMetadata(selected);
    const header = entry && entry.key !== ratingKey
      ? await this.fetchShowHeader(server, clientId, entry.key, signal)
      : { metadata: selected, onDeckEpisode: selected.onDeckEpisode ?? null };
    const seasons = isMetadataShow(header.metadata)
      ? await this.fetchShowEpisodes(server, clientId, header.metadata.ratingKey, signal)
      : [];
    return { ...header, seasons };
  }

  /** Normalizes a library item to its title route and preserves selected child keys. */
  async resolveEntry(server: SelectedServer, clientId: string, anyKey: string, signal?: AbortSignal): Promise<TitleEntry> {
    const metadata = await this.fetchMetadata(server, clientId, anyKey, { signal });
    const entry = entryForMetadata(metadata);
    if (entry) return entry;
    if (isMetadataEpisode(metadata) && metadata.parentRatingKey?.trim()) {
      const seasonKey = metadata.parentRatingKey;
      const season = await this.fetchMetadata(server, clientId, seasonKey, { signal });
      if (season.parentRatingKey?.trim()) return { key: season.parentRatingKey, seasonKey, episodeKey: metadata.ratingKey };
    }
    throw new Error("Plex did not return this item's title key");
  }

  /** One metadata request for the title and its On Deck entry. */
  async fetchShowHeader(server: SelectedServer, clientId: string, showKey: string, signal?: AbortSignal): Promise<ShowHeader> {
    const metadata = await this.fetchMetadata(server, clientId, showKey, { includeOnDeck: true, signal });
    const episode = metadata.onDeckEpisode ?? null;
    const onDeckEpisode = episode && metadata.clearLogoPath
      ? { ...episode, clearLogoPath: metadata.clearLogoPath }
      : episode;
    return { metadata, onDeckEpisode };
  }

  /** Seasons and allLeaves are requested in parallel. An unavailable allLeaves falls back to children. */
  async fetchShowEpisodes(server: SelectedServer, clientId: string, showKey: string, signal?: AbortSignal): Promise<PlexSeason[]> {
    return this.withServer(server, clientId, async (activeServer) => {
      const [seasons, leaves] = await Promise.all([
        this.fetchChildren(activeServer, clientId, showKey, 'season', signal),
        this.fetchAllLeaves(activeServer, clientId, showKey, signal).catch((error) => {
          if (signal?.aborted) throw error;
          return [];
        }),
      ]);
      if (leaves.length > 0) return assembleSeasonsFromLeaves(seasons, leaves);
      return mapWithConcurrency(seasons, 4, async (season) => {
        const episodes = await this.fetchChildren(activeServer, clientId, season.ratingKey, 'episode', signal);
        return { metadata: season, episodes: episodes.map((ep) => ({ ...ep, parentIndex: ep.parentIndex ?? season.index })) };
      });
    }, signal);
  }

  async fetchMetadata(
    server: SelectedServer,
    clientId: string,
    ratingKey: string,
    options?: { includeOnDeck?: boolean; includePlaybackDetails?: boolean; signal?: AbortSignal },
  ): Promise<PlexMetadataDto> {
    return this.withServer(
      server,
      clientId,
      async (activeServer) => {
        const url = this.endpoint(activeServer, `library/metadata/${encodeURIComponent(ratingKey)}`);
        if (options?.includeOnDeck) {
          url.searchParams.set('includeOnDeck', '1');
        }
        if (options?.includePlaybackDetails) {
          url.searchParams.set('includeMarkers', '1');
          url.searchParams.set('includeChapters', '1');
        }
        const body = await this.fetchBody(
          activeServer,
          clientId,
          url.toString(),
          false,
          DEFAULT_TIMEOUT_MS,
          options?.signal,
        );
        const found = parseMetadataContainer(body).find((m) => m.ratingKey === ratingKey);
        if (!found) {
          throw new Error("Plex did not return this item's metadata");
        }
        return found;
      },
      options?.signal,
    );
  }

  async fetchNextEpisode(
    server: SelectedServer,
    clientId: string,
    episode: PlexMetadataDto,
  ): Promise<PlexMetadataDto | null> {
    return this.withServer(server, clientId, async (activeServer) => {
      const seasonKey = episode.parentRatingKey?.trim() || null;
      const showKey = episode.grandparentRatingKey?.trim() || null;

      const nextInSeason = async (key: string, seasonNumber?: number): Promise<PlexMetadataDto | null> => {
        const episodes = await this.fetchChildren(activeServer, clientId, key, 'episode');
        const idx = episodes.findIndex((e) => e.ratingKey === episode.ratingKey);
        const next = idx >= 0 ? episodes[idx + 1] : undefined;
        return next ? { ...next, parentIndex: next.parentIndex ?? seasonNumber } : null;
      };

      if (seasonKey) {
        const next = await nextInSeason(seasonKey, episode.parentIndex);
        if (next) return next;
      }
      if (!showKey) return null;

      const seasons = await this.fetchChildren(activeServer, clientId, showKey, 'season');
      const idx = seasons.findIndex(
        (s) =>
          s.ratingKey === seasonKey ||
          (episode.parentIndex !== undefined && s.index === episode.parentIndex),
      );
      if (idx < 0) return null;

      if (!seasonKey) {
        const currentSeason = seasons[idx];
        if (currentSeason) {
          const next = await nextInSeason(currentSeason.ratingKey, currentSeason.index);
          if (next) return next;
        }
      }

      for (const season of seasons.slice(idx + 1)) {
        const first = (await this.fetchChildren(activeServer, clientId, season.ratingKey, 'episode'))[0];
        if (first) {
          return { ...first, parentIndex: first.parentIndex ?? season.index };
        }
      }
      return null;
    });
  }

  private async fetchAllLeaves(
    server: SelectedServer,
    clientId: string,
    showRatingKey: string,
    signal?: AbortSignal,
  ): Promise<PlexMetadataDto[]> {
    const url = this.endpoint(server, `library/metadata/${encodeURIComponent(showRatingKey)}/allLeaves`);
    const body = await this.fetchBody(server, clientId, url.toString(), true, DEFAULT_TIMEOUT_MS, signal);
    return parseMetadataContainer(body).filter((m) => m.type === 'episode');
  }

  private async fetchChildren(
    server: SelectedServer,
    clientId: string,
    ratingKey: string,
    type: string,
    signal?: AbortSignal,
  ): Promise<PlexMetadataDto[]> {
    const url = this.endpoint(server, `library/metadata/${encodeURIComponent(ratingKey)}/children`);
    const body = await this.fetchBody(server, clientId, url.toString(), false, DEFAULT_TIMEOUT_MS, signal);
    return parseMetadataContainer(body)
      .filter((m) => m.type === type)
      .sort((a, b) => (a.index ?? Number.MAX_SAFE_INTEGER) - (b.index ?? Number.MAX_SAFE_INTEGER));
  }

  async fetchSections(
    server: SelectedServer,
    clientId: string,
    signal?: AbortSignal,
  ): Promise<LibrarySection[]> {
    return this.withServer(
      server,
      clientId,
      async (activeServer) => {
        const url = this.endpoint(activeServer, 'library/sections');
        return parseLibrarySections(
          await this.fetchBody(activeServer, clientId, url.toString(), false, FAST_TIMEOUT_MS, signal),
        );
      },
      signal,
    );
  }

  async fetchGenres(
    server: SelectedServer,
    clientId: string,
    sectionId: string,
    signal?: AbortSignal,
  ): Promise<LibraryGenre[]> {
    return this.withServer(
      server,
      clientId,
      async (activeServer) => {
        const url = this.endpoint(activeServer, `library/sections/${encodeURIComponent(sectionId)}/genre`);
        return parseLibraryGenres(
          await this.fetchBody(activeServer, clientId, url.toString(), false, FAST_TIMEOUT_MS, signal),
        );
      },
      signal,
    );
  }

  async fetchGenreArtCandidates(
    server: SelectedServer,
    clientId: string,
    sectionId: string,
    genreId: string,
    signal?: AbortSignal,
  ): Promise<string[]> {
    return this.withServer(
      server,
      clientId,
      async (activeServer) => {
        const url = this.endpoint(activeServer, `library/sections/${encodeURIComponent(sectionId)}/all`);
        url.searchParams.set('genre', genreId);
        url.searchParams.set('sort', 'audienceRating:desc');
        url.searchParams.set('X-Plex-Container-Start', '0');
        url.searchParams.set('X-Plex-Container-Size', '3');
        const items = parseMetadataContainer(
          await this.fetchBody(activeServer, clientId, url.toString(), false, FAST_TIMEOUT_MS, signal),
        );
        const seen = new Set<string>();
        const paths: string[] = [];
        for (const dto of items) {
          const candidate = dto.art?.trim() || dto.thumb?.trim() || '';
          if (candidate.length > 0 && !seen.has(candidate)) {
            seen.add(candidate);
            paths.push(candidate);
          }
        }
        return paths;
      },
      signal,
    );
  }

  async fetchSectionItems(
    server: SelectedServer,
    clientId: string,
    sectionId: string,
    genreId?: string | null,
    sort = 'addedAt:desc',
    signal?: AbortSignal,
  ): Promise<MediaItem[]> {
    return this.withServer(
      server,
      clientId,
      async (activeServer) => {
        const url = this.endpoint(activeServer, `library/sections/${encodeURIComponent(sectionId)}/all`);
        if (genreId && genreId.trim().length > 0) {
          url.searchParams.set('genre', genreId);
        }
        if (sort.trim().length > 0) {
          url.searchParams.set('sort', sort);
        }
        return parseMediaContainer(
          await this.fetchBody(activeServer, clientId, url.toString(), false, DEFAULT_TIMEOUT_MS, signal),
        );
      },
      signal,
    );
  }

  /** Recently watched movies or shows in a section, newest first (`lastViewedAt>>=0`; the parser also drops unwatched). */
  async fetchWatchHistory(
    server: SelectedServer, clientId: string, sectionId: string, signal?: AbortSignal,
  ): Promise<WatchedTitle[]> {
    return this.withServer(server, clientId, async (activeServer) => {
      const url = this.endpoint(activeServer, `library/sections/${encodeURIComponent(sectionId)}/all`);
      url.searchParams.set('sort', 'lastViewedAt:desc');
      url.searchParams.set('lastViewedAt>>', '0');
      url.searchParams.set('X-Plex-Container-Start', '0');
      url.searchParams.set('X-Plex-Container-Size', String(WATCH_HISTORY_PAGE_SIZE));
      return parseWatchHistory(await this.fetchBody(activeServer, clientId, url.toString(), false, DEFAULT_TIMEOUT_MS, signal));
    }, signal);
  }

  /** Unwatched titles tagged with any of the genre tags, highest audience rating first. */
  async fetchUnwatchedInGenre(
    server: SelectedServer, clientId: string, sectionId: string, genreIds: readonly string[], limit: number,
    signal?: AbortSignal,
  ): Promise<MediaItem[]> {
    if (genreIds.length === 0) return [];
    return this.withServer(server, clientId, async (activeServer) => {
      const url = this.endpoint(activeServer, `library/sections/${encodeURIComponent(sectionId)}/all`);
      url.searchParams.set('genre', genreIds.join(','));
      url.searchParams.set('unwatched', '1');
      url.searchParams.set('sort', 'audienceRating:desc');
      url.searchParams.set('X-Plex-Container-Start', '0');
      url.searchParams.set('X-Plex-Container-Size', String(limit));
      return parseMediaContainer(await this.fetchBody(activeServer, clientId, url.toString(), false, DEFAULT_TIMEOUT_MS, signal));
    }, signal);
  }

  async fetchLibraryPage(
    server: SelectedServer, clientId: string, sectionId: string, query: LibraryQuery = {},
    offset = 0, limit = 60, signal?: AbortSignal, seenKeys: ReadonlySet<string> = new Set(),
  ): Promise<LibraryPage> {
    return this.withServer(server, clientId, async (activeServer) => {
      const url = this.endpoint(activeServer, `library/sections/${encodeURIComponent(sectionId)}/all`);
      applyLibraryQuery(url, query);
      return this.fetchPage(activeServer, clientId, url, offset, limit, signal, seenKeys);
    }, signal);
  }

  async fetchFirstCharacters(
    server: SelectedServer, clientId: string, sectionId: string, query: LibraryQuery = {}, signal?: AbortSignal,
  ): Promise<FirstCharacter[]> {
    if (query.sort && query.sort !== 'titleSort') return [];
    return this.withServer(server, clientId, async (activeServer) => {
      const url = this.endpoint(activeServer, `library/sections/${encodeURIComponent(sectionId)}/firstCharacter`);
      applyLibraryQuery(url, query);
      return parseFirstCharacters(await this.fetchBody(activeServer, clientId, url.toString(), false, DEFAULT_TIMEOUT_MS, signal));
    }, signal);
  }

  async fetchCollections(server: SelectedServer, clientId: string, sectionId: string, signal?: AbortSignal): Promise<MediaItem[]> {
    return this.withServer(server, clientId, (activeServer) =>
      this.fetchContainer(activeServer, clientId, `/library/sections/${encodeURIComponent(sectionId)}/collections`, false, DEFAULT_TIMEOUT_MS, signal),
    signal);
  }

  async fetchCollectionPage(
    server: SelectedServer, clientId: string, collectionKey: string, offset = 0, limit = 60,
    signal?: AbortSignal, seenKeys: ReadonlySet<string> = new Set(),
  ): Promise<LibraryPage> {
    return this.withServer(server, clientId, (activeServer) => {
      const url = this.endpoint(activeServer, `library/collections/${encodeURIComponent(collectionKey)}/children`);
      return this.fetchPage(activeServer, clientId, url, offset, limit, signal, seenKeys);
    }, signal);
  }

  private async fetchPage(
    server: SelectedServer, clientId: string, url: URL, offset: number, limit: number,
    signal: AbortSignal | undefined, seenKeys: ReadonlySet<string>,
  ): Promise<LibraryPage> {
    if (!Number.isSafeInteger(offset) || offset < 0 || !Number.isInteger(limit) || limit < 1 || limit > 200) {
      throw new RangeError('Invalid Plex pagination range');
    }
    const headers = { 'X-Plex-Container-Start': String(offset), 'X-Plex-Container-Size': String(limit) };
    const body = await this.fetchBody(server, clientId, url.toString(), false, DEFAULT_TIMEOUT_MS, signal, headers);
    return parseLibraryPage(body, offset, limit, seenKeys);
  }

  async searchLibrary(
    server: SelectedServer,
    clientId: string,
    query: string,
    limit: number = DEFAULT_SERVER_SEARCH_LIMIT,
    signal?: AbortSignal,
  ): Promise<MediaItem[]> {
    const trimmed = query.trim();
    if (trimmed.length === 0) return [];
    return this.withServer(
      server,
      clientId,
      async (activeServer) => {
        const url = this.endpoint(activeServer, 'hubs/search');
        url.searchParams.set('query', trimmed);
        url.searchParams.set('limit', String(limit));
        return parseLibrarySearchHubs(
          await this.fetchBody(activeServer, clientId, url.toString(), false, FAST_TIMEOUT_MS, signal),
        );
      },
      signal,
    );
  }

  async fetchSectionGuidIndex(
    server: SelectedServer,
    clientId: string,
    sectionId: string,
    signal?: AbortSignal,
  ): Promise<Map<string, LibraryIndexEntry>> {
    return (await this.fetchSectionIndex(server, clientId, sectionId, signal)).entries;
  }

  async fetchSectionIndex(server: SelectedServer, clientId: string, sectionId: string, signal?: AbortSignal): Promise<SectionIndex> {
    return this.withServer(
      server,
      clientId,
      async (activeServer) => {
        const url = this.endpoint(activeServer, `library/sections/${encodeURIComponent(sectionId)}/all`);
        url.searchParams.set('excludeElements', INDEX_EXCLUDE_ELEMENTS);
        url.searchParams.set('excludeFields', INDEX_EXCLUDE_FIELDS);
        return parseSectionIndex(
          await this.fetchBody(activeServer, clientId, url.toString(), false, INDEX_TIMEOUT_MS, signal),
        );
      },
      signal,
    );
  }

  /** `movie:<tmdb id>` / `tv:<tmdb id>` to ratingKey for one section, read from its tmdb:// Guid elements. */
  async fetchSectionTmdbIndex(server: SelectedServer, clientId: string, sectionId: string, signal?: AbortSignal): Promise<Map<string, string>> {
    return this.withServer(
      server,
      clientId,
      async (activeServer) => {
        const url = this.endpoint(activeServer, `library/sections/${encodeURIComponent(sectionId)}/all`);
        url.searchParams.set('includeGuids', '1');
        url.searchParams.set('excludeElements', INDEX_EXCLUDE_ELEMENTS.split(',').filter((name) => name !== 'Guid').join(','));
        url.searchParams.set('excludeFields', INDEX_EXCLUDE_FIELDS);
        return parseTmdbGuidIndex(
          await this.fetchBody(activeServer, clientId, url.toString(), false, INDEX_TIMEOUT_MS, signal),
        );
      },
      signal,
    );
  }

  async fetchSimilar(
    server: SelectedServer,
    clientId: string,
    ratingKey: string,
    signal?: AbortSignal,
  ): Promise<MediaItem[]> {
    return this.withServer(
      server,
      clientId,
      async (activeServer) =>
        this.fetchContainer(
          activeServer,
          clientId,
          `/library/metadata/${encodeURIComponent(ratingKey.trim())}/similar?count=20`,
          true,
          FAST_TIMEOUT_MS,
          signal,
        ),
      signal,
    );
  }

  async findByGuid(
    server: SelectedServer,
    clientId: string,
    guid: string,
    signal?: AbortSignal,
  ): Promise<LibraryIndexEntry | null> {
    const normalized = guid.trim();
    if (normalized.length === 0) return null;
    return this.withServer(
      server,
      clientId,
      async (activeServer) => {
        const url = this.endpoint(activeServer, 'library/all');
        url.searchParams.set('guid', normalized);
        const index = parseLibraryGuidIndex(
          await this.fetchBody(activeServer, clientId, url.toString(), true, FAST_TIMEOUT_MS, signal),
        );
        return index.get(normalized) ?? index.values().next().value ?? null;
      },
      signal,
    );
  }

  async setWatched(
    server: SelectedServer,
    clientId: string,
    ratingKey: string,
    watched: boolean,
  ): Promise<void> {
    return this.withServer(server, clientId, async (activeServer) => {
      const action = watched ? 'scrobble' : 'unscrobble';
      const url = this.endpoint(activeServer, `:/${action}`);
      url.searchParams.set('key', ratingKey);
      url.searchParams.set('identifier', 'com.plexapp.plugins.library');
      await this.sendPlaybackRequest(
        url.toString(),
        buildPlexHeaders(clientId, this.deviceName, activeServer.accessToken),
      );
    });
  }

  async removeFromContinueWatching(server: SelectedServer, clientId: string, ratingKey: string): Promise<void> {
    const active = this.connectionManager?.currentServerFor(server) ?? server;
    const url = this.endpoint(active, 'actions/removeFromContinueWatching');
    url.searchParams.set('ratingKey', ratingKey);
    await this.sendPlaybackRequest(url.toString(), buildPlexHeaders(clientId, this.deviceName, active.accessToken), { method: 'PUT' });
  }

  async reportTimeline(
    server: SelectedServer,
    clientId: string,
    sessionId: string,
    ratingKey: string,
    state: TimelineState,
    positionMs: number,
    durationMs: number,
  ): Promise<void> {
    await this.withServer(server, clientId, async (active) => {
      const req = buildTimelineRequest(
        active,
        clientId,
        this.deviceName,
        sessionId,
        ratingKey,
        state,
        positionMs,
        durationMs,
      );
      await this.sendPlaybackRequest(req.url, req.headers);
    });
  }

  async stopTranscode(
    server: SelectedServer,
    clientId: string,
    sessionId: string,
    options?: { keepalive?: boolean },
  ): Promise<void> {
    await this.withServer(server, clientId, async (active) => {
      const url = this.endpoint(active, 'video/:/transcode/universal/stop');
      url.searchParams.set('session', sessionId);
      const headers = buildPlexHeaders(clientId, this.deviceName, active.accessToken, {
        'X-Plex-Session-Identifier': sessionId,
      });
      try {
        await this.sendPlaybackRequest(url.toString(), headers, { keepalive: options?.keepalive });
      } catch (error) {
        if (!(error instanceof PlaybackRequestError && [404, 410].includes(error.status))) throw error;
      }
    });
    forgetTranscodeSession(sessionId);
  }

  /** Stops transcodes this browser started earlier but never stopped (for example a closed tab). */
  async stopLeftoverTranscodes(server: SelectedServer, clientId: string): Promise<void> {
    const active = this.currentServerFor(server);
    const leftovers = new Set([
      ...rememberedTranscodeSessions(server.baseUrl),
      ...rememberedTranscodeSessions(active.baseUrl),
    ]);
    await Promise.all(
      [...leftovers].map((id) => this.stopTranscode(server, clientId, id).catch(() => {})),
    );
  }

  async fetchTranscodeDecision(
    server: SelectedServer,
    clientId: string,
    ratingKey: string,
    positionMs: number,
    sessionId: string,
    options?: TranscodeOptions,
  ): Promise<TranscodeDecision> {
    return this.withServer(server, clientId, async (active) => {
      rememberTranscodeSession(active.baseUrl, sessionId);
      const url = transcodeDecisionUrl(active, clientId, ratingKey, positionMs, sessionId, {
        ...options,
        deviceName: this.deviceName,
      });
      const headers = buildPlexHeaders(clientId, this.deviceName, active.accessToken, {
        'X-Plex-Session-Identifier': sessionId,
      });
      return this.readPlaybackResponse(url, headers, { timeoutMs: 15_000 }, async (response) =>
        parseApprovedDecision(await response.json()),
      );
    });
  }

  async pingTranscode(server: SelectedServer, clientId: string, sessionId: string): Promise<void> {
    await this.withServer(server, clientId, async (active) => {
      const url = this.endpoint(active, 'video/:/transcode/universal/ping');
      url.searchParams.set('session', sessionId);
      await this.sendPlaybackRequest(url.toString(), buildPlexHeaders(clientId, this.deviceName, active.accessToken, {
        'X-Plex-Session-Identifier': sessionId,
      }));
    });
  }

  async selectPartStreams(
    server: SelectedServer,
    clientId: string,
    partId: number,
    selection: { audioStreamId?: number; subtitleStreamId?: number },
  ): Promise<void> {
    await this.withServer(server, clientId, async (active) => {
      const url = this.endpoint(active, `library/parts/${encodeURIComponent(String(partId))}`);
      if (selection.audioStreamId !== undefined) {
        url.searchParams.set('audioStreamID', String(selection.audioStreamId));
      }
      if (selection.subtitleStreamId !== undefined) {
        url.searchParams.set('subtitleStreamID', String(selection.subtitleStreamId));
      }
      await this.sendPlaybackRequest(
        url.toString(), buildPlexHeaders(clientId, this.deviceName, active.accessToken), { method: 'PUT' },
      );
    });
  }

  private async sendPlaybackRequest(
    url: string,
    headers: Record<string, string>,
    options: { keepalive?: boolean; method?: 'GET' | 'PUT'; timeoutMs?: number } = {},
  ): Promise<void> {
    return this.readPlaybackResponse(url, headers, options, async () => {});
  }

  private async readPlaybackResponse<T>(
    url: string,
    headers: Record<string, string>,
    options: { keepalive?: boolean; method?: 'GET' | 'PUT'; timeoutMs?: number; signal?: AbortSignal },
    read: (response: Response) => Promise<T>,
  ): Promise<T> {
    return readWithTimeout(this.fetchFn, url, {
      method: options.method ?? 'GET',
      headers,
      keepalive: options.keepalive,
    }, async (response) => {
      if (!response.ok) throw new PlaybackRequestError(response.status);
      return read(response);
    }, { timeoutMs: options.timeoutMs ?? 5000, signal: options.signal });
  }

  currentServerFor(server: SelectedServer): SelectedServer {
    return this.connectionManager?.currentServerFor(server) ?? server;
  }

  searchOnlineSubtitles(
    server: SelectedServer, clientId: string, ratingKey: string, language: string, signal: AbortSignal,
  ): Promise<unknown> {
    return this.requestOnlineSubtitles(
      server, clientId, ratingKey, { language, hearingImpaired: '0', forced: '0' }, 'GET', signal,
      (response) => response.json(),
    );
  }

  async downloadOnlineSubtitle(
    server: SelectedServer, clientId: string, ratingKey: string, key: string, signal: AbortSignal,
  ): Promise<void> {
    await this.requestOnlineSubtitles(
      server, clientId, ratingKey, { key }, 'PUT', signal, async () => {},
    );
  }

  private requestOnlineSubtitles<T>(
    server: SelectedServer, clientId: string, ratingKey: string, params: Record<string, string>,
    method: 'GET' | 'PUT', signal: AbortSignal, read: (response: Response) => Promise<T>,
  ): Promise<T> {
    return this.withServer(server, clientId, (active) => {
      const url = this.endpoint(active, `library/metadata/${encodeURIComponent(ratingKey)}/subtitles`);
      url.search = new URLSearchParams(params).toString();
      return this.readPlaybackResponse(
        url.toString(), buildPlexHeaders(clientId, this.deviceName, active.accessToken),
        { method, timeoutMs: DEFAULT_TIMEOUT_MS, signal }, read,
      );
    }, signal);
  }

  private async withServer<T>(
    server: SelectedServer,
    clientId: string,
    block: (activeServer: SelectedServer) => Promise<T>,
    signal?: AbortSignal,
  ): Promise<T> {
    if (this.connectionManager) {
      return this.connectionManager.executeWithFailover(server, clientId, block, signal);
    }
    try {
      return await block(server);
    } catch (error) {
      if (error instanceof PlexHttpError && error.status === 401 && error.target === 'server' && this.authRecovery) {
        const refreshed = await this.authRecovery.handleServerUnauthorized(server, clientId);
        if (refreshed) {
          return await block(refreshed);
        }
      }
      throw error;
    }
  }

  private async fetchContainer(
    server: SelectedServer,
    clientId: string,
    path: string,
    allowNotFound: boolean,
    timeoutMs: number = DEFAULT_TIMEOUT_MS,
    signal?: AbortSignal,
  ): Promise<MediaItem[]> {
    const base = server.baseUrl.replace(/\/+$/, '');
    const body = await this.fetchBody(server, clientId, `${base}${path}`, allowNotFound, timeoutMs, signal);
    return parseMediaContainer(body);
  }

  private async fetchBody(
    server: SelectedServer,
    clientId: string,
    url: string,
    allowNotFound = false,
    timeoutMs: number = DEFAULT_TIMEOUT_MS,
    signal?: AbortSignal,
    extraHeaders?: Record<string, string>,
  ): Promise<string> {
    return retryIdempotentGet(
      async () => {
        const response = await fetchWithTimeout(
          this.fetchFn,
          url,
          {
            method: 'GET',
            headers: buildPlexHeaders(clientId, this.deviceName, server.accessToken, extraHeaders),
          },
          { timeoutMs, signal },
        );
        if (allowNotFound && response.status === 404) return '{}';
        if (!response.ok) {
          const parsed = new URL(url);
          throw new PlexHttpError({
            status: response.status,
            target: 'server',
            message: `Plex returned HTTP ${response.status} for ${parsed.pathname}`,
            path: parsed.pathname,
            retryAfterSeconds: parseRetryAfterSeconds(response),
          });
        }
        return response.text();
      },
      { signal },
    );
  }

  private endpoint(server: SelectedServer, path: string): URL {
    const base = server.baseUrl.replace(/\/+$/, '');
    const cleanPath = path.replace(/^\/+/, '');
    return new URL(`${base}/${cleanPath}`);
  }
}

function entryForMetadata(metadata: PlexMetadataDto): TitleEntry | null {
  const key = metadata.ratingKey;
  const parent = metadata.parentRatingKey?.trim() || undefined;
  if (isMetadataEpisode(metadata)) {
    const show = metadata.grandparentRatingKey?.trim();
    return show ? { key: show, seasonKey: parent, episodeKey: key } : null;
  }
  if (metadata.type === 'season') return parent ? { key: parent, seasonKey: key } : null;
  return { key };
}
