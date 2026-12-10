import { useCallback, useEffect, useRef, useState } from 'react';
import {
  isMetadataShow,
  itemDiscoverRatingKey,
  metadataToMediaItem,
  type MediaItem,
  type PlexMetadataDto,
  type SelectedServer,
} from '../../data/plexModels';
import type { PlexSeason } from '../../data/plexShow';
import type { Membership, ShowHeader, WatchlistSnapshot } from '../../data/reelhouseContracts';
import type { TitleEntry } from '../../nav/routes';
import { orderSeasonsSpecialsLast } from './titleLogic';

export interface DetailLoaderServerApi {
  fetchShowHeader(
    server: SelectedServer,
    clientId: string,
    showKey: string,
    signal?: AbortSignal,
  ): Promise<ShowHeader>;
  resolveEntry(
    server: SelectedServer,
    clientId: string,
    anyKey: string,
    signal?: AbortSignal,
  ): Promise<TitleEntry>;
  fetchShowEpisodes(
    server: SelectedServer,
    clientId: string,
    showKey: string,
    signal?: AbortSignal,
  ): Promise<PlexSeason[]>;
  fetchMetadata?(
    server: SelectedServer,
    clientId: string,
    ratingKey: string,
    options?: { includeOnDeck?: boolean; includePlaybackDetails?: boolean; signal?: AbortSignal },
  ): Promise<PlexMetadataDto>;
}

export interface DetailLoaderCatalog {
  readonly watchlistStore: { getState(): WatchlistSnapshot };
  related(item: MediaItem, signal?: AbortSignal): Promise<MediaItem[]>;
  membership(discoverKey: string): Promise<Membership>;
}

export interface DetailLoaderSessionStore {
  getOrCreateClientId(): string;
}

export interface UseDetailLoaderOptions {
  server: SelectedServer;
  entry: TitleEntry;
  serverApi: DetailLoaderServerApi;
  catalog: DetailLoaderCatalog;
  sessionStore: DetailLoaderSessionStore;
  onEmptyKey: () => void;
  onEntryChange?: (entry: TitleEntry) => void;
  onFreshLoadReset?: () => void;
}

export interface DetailLoaderState {
  resolvedEntry: TitleEntry;
  metadata: PlexMetadataDto | null;
  onDeckEpisode: PlexMetadataDto | null;
  entryEpisode: PlexMetadataDto | null;
  entryEpisodeError: string | null;
  retryEntryEpisode: () => void;
  seasons: PlexSeason[];
  isLoadingEpisodes: boolean;
  episodesLoaded: boolean;
  episodesError: string | null;
  error: string | null;
  related: MediaItem[];
  refresh: (preserveExisting?: boolean) => Promise<void>;
  retryEpisodes: () => void;
}

function membershipFromSnapshot(snapshot: WatchlistSnapshot, discoverKey: string | null): Membership {
  if (!discoverKey) return 'unknown';
  if (snapshot.items.some((i) => itemDiscoverRatingKey(i) === discoverKey)) return 'member';
  return snapshot.loaded || snapshot.absentKeys.has(discoverKey) ? 'notMember' : 'unknown';
}

/**
 * Staged loader for library DetailScreen (header -> episodes, related, membership).
 * Keeps callback identities independent of loaded state and fresh entry object literals
 * so each show entry loads its header and seasons once.
 */
export function useDetailLoader({
  server,
  entry,
  serverApi,
  catalog,
  sessionStore,
  onEmptyKey,
  onEntryChange,
  onFreshLoadReset,
}: UseDetailLoaderOptions): DetailLoaderState {
  const entryKey = entry.key;
  const entrySeasonKey = entry.seasonKey;
  const entryEpisodeKey = entry.episodeKey;
  const entryOpenDetails = Boolean(entry.openDetails);
  const serverId = server.id;
  const serverBaseUrl = server.baseUrl;
  const serverAccessToken = server.accessToken;

  const serverRef = useRef(server);
  serverRef.current = server;
  const onEmptyKeyRef = useRef(onEmptyKey);
  onEmptyKeyRef.current = onEmptyKey;
  const onEntryChangeRef = useRef(onEntryChange);
  onEntryChangeRef.current = onEntryChange;
  const onFreshLoadResetRef = useRef(onFreshLoadReset);
  onFreshLoadResetRef.current = onFreshLoadReset;

  const genRef = useRef(0);
  const headerAbortRef = useRef<AbortController | null>(null);
  const episodesAbortRef = useRef<AbortController | null>(null);
  const entryEpisodeAbortRef = useRef<AbortController | null>(null);
  const episodesLoadedRef = useRef(false);

  const [resolvedEntry, setResolvedEntry] = useState<TitleEntry>(() => ({
    key: entryKey,
    seasonKey: entrySeasonKey,
    episodeKey: entryEpisodeKey,
    openDetails: entryOpenDetails,
  }));
  const [metadata, setMetadata] = useState<PlexMetadataDto | null>(null);
  const [onDeckEpisode, setOnDeckEpisode] = useState<PlexMetadataDto | null>(null);
  const [entryEpisode, setEntryEpisode] = useState<PlexMetadataDto | null>(null);
  const [entryEpisodeError, setEntryEpisodeError] = useState<string | null>(null);
  const [seasons, setSeasons] = useState<PlexSeason[]>([]);
  const [isLoadingEpisodes, setIsLoadingEpisodes] = useState(false);
  const [episodesLoaded, setEpisodesLoaded] = useState(false);
  const [episodesError, setEpisodesError] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [related, setRelated] = useState<MediaItem[]>([]);

  const loadEpisodes = useCallback(
    async (clientId: string, showKey: string, gen: number) => {
      episodesAbortRef.current?.abort();
      const controller = new AbortController();
      episodesAbortRef.current = controller;
      const { signal } = controller;

      if (!episodesLoadedRef.current) {
        setIsLoadingEpisodes(true);
      }
      setEpisodesError(null);
      try {
        const activeServer = serverRef.current;
        const loaded = orderSeasonsSpecialsLast(
          await serverApi.fetchShowEpisodes(activeServer, clientId, showKey, signal),
        );
        if (genRef.current !== gen || signal.aborted) return;
        episodesLoadedRef.current = true;
        setSeasons(loaded);
        setEpisodesLoaded(true);
        setIsLoadingEpisodes(false);
      } catch {
        if (genRef.current !== gen || signal.aborted) return;
        setIsLoadingEpisodes(false);
        setEpisodesError(`Couldn't load episodes from ${serverRef.current.name}.`);
      }
    },
    [serverApi],
  );

  const loadEntryEpisode = useCallback(async (clientId: string, key: string, gen: number) => {
    entryEpisodeAbortRef.current?.abort();
    const controller = new AbortController();
    entryEpisodeAbortRef.current = controller;
    const { signal } = controller;
    setEntryEpisodeError(null);
    try {
      const episode = await serverApi.fetchMetadata?.(serverRef.current, clientId, key, { signal });
      if (gen !== genRef.current || signal.aborted) return;
      if (episode?.type !== 'episode' || episode.ratingKey !== key) throw new Error('Invalid episode');
      setEntryEpisode(episode);
    } catch {
      if (gen === genRef.current && !signal.aborted) setEntryEpisodeError("Couldn't load this episode.");
    }
  }, [serverApi]);

  const refresh = useCallback(
    async (preserveExisting = false) => {
      if (!entryKey) {
        onEmptyKeyRef.current();
        return;
      }
      headerAbortRef.current?.abort();
      episodesAbortRef.current?.abort();
      entryEpisodeAbortRef.current?.abort();
      const controller = new AbortController();
      headerAbortRef.current = controller;
      const { signal } = controller;
      const gen = ++genRef.current;

      setError(null);
      setEntryEpisodeError(null);
      if (!preserveExisting) {
        episodesLoadedRef.current = false;
        setMetadata(null);
        setOnDeckEpisode(null);
        setEntryEpisode(null);
        setSeasons([]);
        setIsLoadingEpisodes(false);
        setEpisodesLoaded(false);
        setEpisodesError(null);
        setRelated([]);
        onFreshLoadResetRef.current?.();
      }

      const activeServer = serverRef.current;
      try {
        const clientId = sessionStore.getOrCreateClientId();
        let activeEntry: TitleEntry = {
          key: entryKey,
          seasonKey: entrySeasonKey,
          episodeKey: entryEpisodeKey,
          openDetails: entryOpenDetails,
        };
        let header = await serverApi.fetchShowHeader(activeServer, clientId, activeEntry.key, signal);
        if (genRef.current !== gen || signal.aborted) return;

        let resolvedEntryEpisode: PlexMetadataDto | null = null;
        if (!isMetadataShow(header.metadata) && header.metadata.type !== 'movie') {
          if (header.metadata.type === 'episode') {
            resolvedEntryEpisode = header.metadata;
          }
          const normalized = await serverApi.resolveEntry(activeServer, clientId, activeEntry.key, signal);
          if (genRef.current !== gen || signal.aborted) return;
          activeEntry = {
            ...normalized,
            seasonKey: activeEntry.seasonKey ?? normalized.seasonKey,
            episodeKey: activeEntry.episodeKey ?? normalized.episodeKey,
            openDetails: Boolean(activeEntry.openDetails || normalized.openDetails),
          };
          header = await serverApi.fetchShowHeader(activeServer, clientId, activeEntry.key, signal);
          if (genRef.current !== gen || signal.aborted) return;
        }

        setResolvedEntry(activeEntry);
        setMetadata(header.metadata);
        setOnDeckEpisode(header.onDeckEpisode);
        if (resolvedEntryEpisode) {
          setEntryEpisode(resolvedEntryEpisode);
        }

        if (isMetadataShow(header.metadata)) {
          void loadEpisodes(clientId, header.metadata.ratingKey, gen);
          const targetEpisodeKey = activeEntry.episodeKey?.trim() || null;
          const alreadyHaveEpisode =
            targetEpisodeKey !== null &&
            (resolvedEntryEpisode?.ratingKey === targetEpisodeKey ||
              header.onDeckEpisode?.ratingKey === targetEpisodeKey);
          if (targetEpisodeKey && !alreadyHaveEpisode) {
            void loadEntryEpisode(clientId, targetEpisodeKey, gen);
          }
        }

        const item = metadataToMediaItem(header.metadata);
        const discoverKey = itemDiscoverRatingKey(item);
        void catalog
          .related(item, signal)
          .then((rel) => {
            if (genRef.current === gen && !signal.aborted) setRelated(rel);
          })
          .catch(() => {});

        if (discoverKey && membershipFromSnapshot(catalog.watchlistStore.getState(), discoverKey) === 'unknown') {
          void catalog.membership(discoverKey).catch(() => {});
        }
      } catch {
        if (genRef.current !== gen || signal.aborted) return;
        setError(`Could not load details from ${activeServer.name}.`);
      }
    },
    [
      catalog,
      entryEpisodeKey,
      entryKey,
      entryOpenDetails,
      entrySeasonKey,
      loadEpisodes,
      loadEntryEpisode,
      serverAccessToken,
      serverBaseUrl,
      serverId,
      serverApi,
      sessionStore,
    ],
  );

  useEffect(() => {
    const nextEntry: TitleEntry = {
      key: entryKey,
      seasonKey: entrySeasonKey,
      episodeKey: entryEpisodeKey,
      openDetails: entryOpenDetails,
    };
    setResolvedEntry((prev) =>
      prev.key === nextEntry.key &&
      prev.seasonKey === nextEntry.seasonKey &&
      prev.episodeKey === nextEntry.episodeKey &&
      Boolean(prev.openDetails) === Boolean(nextEntry.openDetails)
        ? prev
        : nextEntry,
    );
    onEntryChangeRef.current?.(nextEntry);
    void refresh(false);
    return () => {
      headerAbortRef.current?.abort();
      episodesAbortRef.current?.abort();
      entryEpisodeAbortRef.current?.abort();
    };
  }, [entryKey, entrySeasonKey, entryEpisodeKey, entryOpenDetails, refresh]);

  const retryEpisodes = useCallback(() => {
    if (metadata && isMetadataShow(metadata)) {
      void loadEpisodes(sessionStore.getOrCreateClientId(), metadata.ratingKey, genRef.current);
    }
  }, [loadEpisodes, metadata, sessionStore]);

  const retryEntryEpisode = useCallback(() => {
    const key = resolvedEntry.episodeKey?.trim();
    if (key) void loadEntryEpisode(sessionStore.getOrCreateClientId(), key, genRef.current);
  }, [loadEntryEpisode, resolvedEntry.episodeKey, sessionStore]);

  return {
    resolvedEntry,
    metadata,
    onDeckEpisode,
    entryEpisode,
    entryEpisodeError,
    retryEntryEpisode,
    seasons,
    isLoadingEpisodes,
    episodesLoaded,
    episodesError,
    error,
    related,
    refresh,
    retryEpisodes,
  };
}
