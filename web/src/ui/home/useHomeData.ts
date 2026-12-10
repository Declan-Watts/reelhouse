import { useCallback, useEffect, useRef, useState } from 'react';
import type { CatalogRepository } from '../../data/catalogRepository';
import { classifyPlexError, userMessageForError } from '../../data/http';
import {
  HOME_BACKDROP_SIZE, HOME_CONTINUE_SIZE, homeArtDescriptor, type HomeSnapshot,
} from '../../data/homeSnapshotStore';
import {
  buildTranscodePhotoUrl, itemLibraryRatingKey, itemPrimaryTitle, type MediaRow, type SelectedServer,
} from '../../data/plexModels';
import type { WatchlistSnapshot } from '../../data/reelhouseContracts';
import {
  buildGenreRowCandidates, buildTopPicks, continueWatchingTitles, discoverSlugForGenre, genreAffinity,
  mergeWatchedTitles, orderHomeWatchlist, selectTopPickSeeds, topGenres, watchedKeys,
} from '../../data/homeRecommendations';
import { ROW_CONTINUE_WATCHING, ROW_ON_DECK } from '../../data/plexServerApi';
import { useAppServices, useOnlineStatus } from '../../services/appServices';
import { takeHomePlaybackStop, waitForHomePlaybackStop } from './homePlaybackReturn';
import { assembleHomeRows, collectHomeGenres, relatedSeedDiscoverKey, selectRelatedSeed } from './homeRows';
import { tonightBand } from './tonightBand';

const SECONDARY_MAX_AGE_MS = 15 * 60 * 1000;
/** Top picks and genre rows refresh on the same 10-minute window as TV. */
export const RECOMMENDATIONS_MAX_AGE_MS = 10 * 60 * 1000;

export function homeRequestBudget(snapshot: HomeSnapshot | null, now: number, force = false) {
  const fresh = (savedAtMs: number | undefined, maxAgeMs: number) => {
    const age = now - (savedAtMs ?? 0);
    return !force && age >= 0 && age < maxAgeMs;
  };
  const reuse = fresh(snapshot?.secondarySavedAtMs, SECONDARY_MAX_AGE_MS);
  return {
    reloadSecondaries: !reuse,
    reloadRecommendations: !fresh(snapshot?.recommendationsSavedAtMs, RECOMMENDATIONS_MAX_AGE_MS),
    relatedSeedKey: reuse ? snapshot?.relatedSeedKey : undefined,
  };
}

export function homeArtUrl(server: SelectedServer, path: string | null | undefined, size: { width: number; height: number }) {
  return buildTranscodePhotoUrl(server.baseUrl, path, server.accessToken, size.width, size.height);
}

const emptySnapshot = (serverId: string): HomeSnapshot => ({
  serverId, savedAtMs: 0, libraryRows: [], discoverRows: [], watchlist: [],
  becauseYouWatchedTitle: null, relatedItems: [], genres: [],
});

/**
 * Top picks and genre rows from the user's watches. Each row publishes on its own; a failed or empty one stays hidden.
 */
export async function loadRecommendations(
  catalog: Pick<CatalogRepository, 'watchHistory' | 'related' | 'discoverGenreItems' | 'serverGenreItems'>,
  libraryRows: readonly MediaRow[],
  signal: AbortSignal,
  merge: (patch: Partial<HomeSnapshot>) => void,
  current: () => HomeSnapshot,
  nowEpochSec = Math.floor(Date.now() / 1000),
): Promise<void> {
  const continueItems = libraryRows
    .filter((row) => row.id === ROW_CONTINUE_WATCHING || row.id === ROW_ON_DECK)
    .flatMap((row) => row.items);
  const history = await catalog.watchHistory(signal).catch(() => []);
  if (signal.aborted) return;
  const watched = mergeWatchedTitles([...continueWatchingTitles(continueItems), ...history]);
  const top = topGenres(genreAffinity(watched, nowEpochSec));
  const keys = watchedKeys(watched);
  const previous = current().genreRows ?? [];
  merge({
    topGenreSlugs: top.map((genre) => genre.slug),
    genreRows: top.map((genre) => previous.find((row) => row.slug === genre.slug) ?? { slug: genre.slug, label: genre.label, items: [] }),
  });

  const genreLoads = top.map(async (genre) => {
    const discoverSlug = discoverSlugForGenre(genre.label);
    const [discover, server] = await Promise.all([
      discoverSlug ? catalog.discoverGenreItems(discoverSlug).catch(() => []) : [],
      catalog.serverGenreItems(genre.slug, genre.types, signal).catch(() => []),
    ]);
    const items = buildGenreRowCandidates(discover, server, keys, genre.types);
    if (!signal.aborted) {
      merge({ genreRows: (current().genreRows ?? []).map((row) => row.slug === genre.slug ? { ...row, items } : row) });
    }
    return items;
  });
  const related = await Promise.all(selectTopPickSeeds(watched).map((seed) =>
    catalog.related(seed.item, signal).catch(() => [])));
  const firstGenre = await (genreLoads[0] ?? Promise.resolve([]));
  if (!signal.aborted) merge({ topPicks: buildTopPicks(related, firstGenre, keys) });
  await Promise.all(genreLoads);
}

export function useHomeData(server: SelectedServer, authToken: string, removedKeys: ReadonlySet<string>) {
  const { serverApi, sessionStore, catalog, homeSnapshotStore, connectionManager } = useAppServices();
  const online = useOnlineStatus();
  const [activeServer, setActiveServer] = useState(server);
  const [saved] = useState(() => homeSnapshotStore.load(server.id, authToken));
  const [snapshot, setSnapshot] = useState(() => saved ?? emptySnapshot(server.id));
  const [loading, setLoading] = useState(!saved);
  const [error, setError] = useState<string | null>(null);
  const [banner, setBanner] = useState<string | null>(null);
  const latest = useRef(snapshot);
  const persistTimer = useRef<number | null>(null);
  const watchlistStarted = useRef(false);
  const request = useRef<AbortController | null>(null);
  const serverRef = useRef(server);
  serverRef.current = server;
  const onlineRef = useRef(online);
  onlineRef.current = online;
  const removedRef = useRef(removedKeys);
  removedRef.current = removedKeys;

  const publish = useCallback((next: HomeSnapshot) => {
    latest.current = next;
    setSnapshot(next);
  }, []);

  const persist = useCallback((next: HomeSnapshot) => {
    if (persistTimer.current !== null) window.clearTimeout(persistTimer.current);
    persistTimer.current = window.setTimeout(() => {
      persistTimer.current = null;
      const rows = assembleHomeRows(next);
      const pick = tonightBand(rows, Math.floor(Date.now() / 1000)).cards[0];
      const continueItems = next.libraryRows.find((row) => row.id === ROW_CONTINUE_WATCHING)?.items ?? [];
      const session = sessionStore.getState();
      if (session.authToken !== authToken || session.selectedServer?.id !== next.serverId) return;
      homeSnapshotStore.save({
        ...next,
        savedAtMs: Date.now(),
        heroArt: homeArtDescriptor(pick?.item.artPath ?? null, HOME_BACKDROP_SIZE),
        continueArt: continueItems.slice(0, 4).flatMap((item) =>
          homeArtDescriptor(item.landscapePath, HOME_CONTINUE_SIZE) ?? []),
      }, authToken);
    }, 100);
  }, [authToken, homeSnapshotStore, sessionStore]);

  const merge = useCallback((patch: Partial<HomeSnapshot>) => {
    const next = { ...latest.current, ...patch };
    homeSnapshotStore.remember(next, authToken);
    publish(next);
    persist(next);
  }, [authToken, homeSnapshotStore, persist, publish]);

  const refresh = useCallback(async (force = false, returnFromPlayer = false) => {
    request.current?.abort();
    const controller = new AbortController();
    request.current = controller;
    const { signal } = controller;
    const currentServer = connectionManager.currentServerFor(serverRef.current);
    const clientId = sessionStore.getOrCreateClientId();
    const budget = homeRequestBudget(latest.current, Date.now(), force);
    setActiveServer(currentServer);
    if (latest.current.libraryRows.length === 0) {
      setLoading(true);
      setError(null);
    }

    const stop = returnFromPlayer ? takeHomePlaybackStop(currentServer.id) : null;
    if (stop && !await waitForHomePlaybackStop(stop)) {
      if (signal.aborted) return;
      publish({
        ...latest.current,
        libraryRows: latest.current.libraryRows.map((row) => row.id !== ROW_CONTINUE_WATCHING ? row : {
          ...row,
          items: row.items.map((item) => itemLibraryRatingKey(item) !== stop.ratingKey ? item : {
            ...item, viewOffsetMs: stop.positionMs, durationMs: stop.durationMs || item.durationMs,
          }),
        }),
      });
      await stop.stopped.catch(() => {});
    }
    if (signal.aborted) return;

    if (stop && latest.current.libraryRows.length > 0) {
      try {
        const row = await serverApi.fetchContinueWatching(currentServer, clientId, signal);
        if (signal.aborted) return;
        setActiveServer(connectionManager.currentServerFor(currentServer));
        const otherRows = latest.current.libraryRows.filter((item) => item.id !== ROW_CONTINUE_WATCHING);
        merge({ libraryRows: row ? [row, ...otherRows] : otherRows });
        setLoading(false);
        setError(null);
        setBanner(null);
      } catch {
        if (!signal.aborted) setBanner('Could not refresh Continue Watching.');
      }
      return;
    }

    try {
      const libraryRows = await serverApi.fetchHomeRows(currentServer, clientId, signal);
      if (signal.aborted) return;
      setActiveServer(connectionManager.currentServerFor(currentServer));
      merge({ libraryRows: libraryRows.map((row) => row.id !== ROW_CONTINUE_WATCHING ? row : {
        ...row, items: row.items.filter((item) => !removedRef.current.has(item.ratingKey)),
      }) });
      setLoading(false);
      setError(null);
      setBanner(null);

      // Let the rows commit and their visible art start before the secondary requests.
      await new Promise<void>((resolve) => window.setTimeout(resolve, 250));
      if (signal.aborted) return;

      void connectionManager.reprobeIfRelay(currentServer, clientId)
        .then((upgraded) => { if (upgraded && !signal.aborted) setActiveServer(upgraded); })
        .catch(() => {});

      watchlistStarted.current = true;
      const watchlistVersion = catalog.watchlistStore.getState().version;
      void catalog.watchlist().then((items) => {
        if (!signal.aborted && catalog.watchlistStore.getState().version === watchlistVersion) {
          merge({ watchlist: orderHomeWatchlist(items) });
        }
      }).catch(() => {});

      if (budget.reloadSecondaries) void Promise.all([
        catalog.discoverRows().then((discoverRows) => { if (!signal.aborted) merge({ discoverRows }); }),
        catalog.sections().then(async (sections) => {
          const sorted = [...sections].sort((a, b) => Number(b.type === 'movie') - Number(a.type === 'movie'));
          const pairs = await Promise.all(sorted.map(async (section) => [section, await catalog.genres(section.id)] as const));
          if (!signal.aborted) merge({ genres: collectHomeGenres(pairs) });
        }),
      ]).then(() => { if (!signal.aborted) merge({ secondarySavedAtMs: Date.now() }); }).catch(() => {});

      if (budget.reloadRecommendations) {
        void loadRecommendations(catalog, libraryRows, signal, merge, () => latest.current)
          .then(() => { if (!signal.aborted) merge({ recommendationsSavedAtMs: Date.now() }); }).catch(() => {});
      }

      const seed = selectRelatedSeed(libraryRows);
      const key = seed && relatedSeedDiscoverKey(seed);
      if (!seed || !key) {
        merge({ becauseYouWatchedTitle: null, relatedItems: [], relatedSeedKey: null });
      } else if (key !== budget.relatedSeedKey) {
        void catalog.related(seed, signal).then((relatedItems) => {
          if (!signal.aborted) merge({ becauseYouWatchedTitle: itemPrimaryTitle(seed), relatedItems, relatedSeedKey: key });
        }).catch(() => {});
      }
    } catch (err) {
      if (signal.aborted) return;
      setLoading(false);
      if (latest.current.libraryRows.length > 0) {
        setBanner(onlineRef.current
          ? `Could not reach ${currentServer.name}. Showing saved library.`
          : 'Offline. Showing saved library.');
      } else {
        setError(userMessageForError(classifyPlexError(err, onlineRef.current), currentServer.name));
      }
    }
  }, [catalog, connectionManager, merge, publish, serverApi, sessionStore]);

  useEffect(() => {
    let disposed = false;
    const onWatchlist = (state: WatchlistSnapshot) => {
      if (!watchlistStarted.current || !(state.loaded || state.items.length || state.absentKeys.size)) return;
      const currentScope = () => {
        const session = sessionStore.getState();
        return !disposed && session.authToken === authToken && session.selectedServer?.id === server.id;
      };
      if (!currentScope()) return;
      void catalog.watchlist().then((items) => {
        if (currentScope() && catalog.watchlistStore.getState().version === state.version) {
          merge({ watchlist: orderHomeWatchlist(items) });
        }
      }).catch(() => {});
    };
    const detach = catalog.watchlistStore.subscribe(onWatchlist);
    const frame = saved ? requestAnimationFrame(() => {
      watchlistStarted.current = true;
      onWatchlist(catalog.watchlistStore.getState());
    }) : 0;
    return () => {
      disposed = true;
      cancelAnimationFrame(frame);
      detach();
    };
  }, [authToken, catalog, merge, saved, server.id, sessionStore]);

  useEffect(() => {
    // A cache miss needs the PMS read immediately. Saved rows paint before revalidation.
    let first = 0;
    let second = 0;
    if (!saved) void refresh(false, true);
    else first = requestAnimationFrame(() => {
      second = requestAnimationFrame(() => void refresh(false, true));
    });
    return () => {
      cancelAnimationFrame(first);
      cancelAnimationFrame(second);
      request.current?.abort();
    };
  }, [refresh, saved]);

  const wasOnline = useRef(online);
  useEffect(() => {
    if (!wasOnline.current && online && (error || banner)) void refresh(true);
    wasOnline.current = online;
  }, [online, error, banner, refresh]);

  const forgetContinue = useCallback((key: string) => {
    const libraryRows: MediaRow[] = latest.current.libraryRows.map((row) => row.id !== ROW_CONTINUE_WATCHING
      ? row : { ...row, items: row.items.filter((item) => item.ratingKey !== key) });
    merge({ libraryRows });
  }, [merge]);

  return { activeServer, snapshot, loading, error, banner, refresh, forgetContinue };
}
