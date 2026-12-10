import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useLocation, useNavigate, useNavigationType } from 'react-router-dom';
import {
  buildTranscodePhotoUrl,
  isMetadataShow,
  isMetadataWatched,
  itemDiscoverRatingKey,
  itemLibraryRatingKey,
  itemOpenRoute,
  metadataToMediaItem,
  type MediaItem,
  type PlexMetadataDto,
  type SelectedServer,
} from '../../data/plexModels';
import type {
  Membership,
  MutationState,
  PlexCredit,
  WatchlistSnapshot,
} from '../../data/reelhouseContracts';
import { trailerGuidIdForMetadata } from '../../data/plexTrailers';
import { putSeed, toSeed, type TitleSeed } from '../../nav/entrySeeds';
import { playPath, type TitleEntry } from '../../nav/routes';
import { focusElement } from '../../nav/spatialNav';
import { useAppServices } from '../../services/appServices';
import { PlexBackdrop } from '../components/PlexBackdrop';
import { BadgePill, BadgesRow } from '../kit/BadgesRow';
import { TITLE_PAGE_LOGO_TIMEOUT_MS, TitleArt } from '../kit/TitleArt';
import { ConfirmDialog } from '../kit/ConfirmDialog';
import { KitButton } from '../kit/Controls';
import {
  CheckIcon,
  ChevronLeftIcon,
  EpisodesIcon,
  InfoIcon,
  MoreIcon,
  PlayIcon,
  PlusIcon,
  StartOverIcon,
} from '../kit/Icons';
import { PlexSpinner, SkeletonBlock, SkeletonGroup } from '../kit/Loading';
import { OptionsSheet, type OptionItem } from '../kit/OptionsSheet';
import { TitleActionsSheet } from '../kit/TitleActionsSheet';
import { TitleActionsCopy } from '../kit/titleActions';
import { ToastHost, useToastController } from '../kit/Toast';
import {
  formatCount,
  formatEpisodeCode,
  formatRuntime,
  formatTimeLeft,
  moviePrimaryAction,
  Vocabulary,
} from '../kit/vocabulary';
import { EpisodePanel } from './EpisodePanel';
import { EpisodesPane } from './EpisodesPane';
import { TitleCopy } from './titleCopy';
import {
  applyWatchedOverlayToMetadata,
  applyWatchedOverlayToSeasons,
  availableTitleTabs,
  buildScopedMarkPlan,
  deriveShowActionContext,
  extractTitleMediaBadges,
  extractTitleRatings,
  hasDetailsMetadata,
  pickSeasonAnchorEpisode,
  resolveBackdropPath,
  resolveEffectiveActiveTab,
  resolveShowLanding,
  seasonDisplayName,
  titleDetailRows,
  type ScopedMarkPlan,
  type TitleTab,
} from './titleLogic';
import {
  CastPane,
  DetailsPane,
  MoreLikeThisPane,
  TitleIconAction,
  TitleMoreMenu,
  TitlePaneSwitch,
  TitleTabStrip,
  TrailerIcon,
} from './TitlePanes';
import { TrailerOverlay } from './TrailerOverlay';
import { useDetailLoader } from './useDetailLoader';

interface DetailScreenProps {
  server: SelectedServer;
  entry: TitleEntry;
  seed?: TitleSeed;
}

interface BulkMarkProgress {
  completed: number;
  total: number;
  watched: boolean;
}

function membershipFromSnapshot(snapshot: WatchlistSnapshot, discoverKey: string | null): Membership {
  if (!discoverKey) return 'unknown';
  if (snapshot.items.some((i) => itemDiscoverRatingKey(i) === discoverKey)) return 'member';
  return snapshot.loaded || snapshot.absentKeys.has(discoverKey) ? 'notMember' : 'unknown';
}

interface DetailReturnState {
  selectedSeasonKey: string | null;
  anchoredEpisodeKey: string | null;
  activeTab: TitleTab;
  userPickedTab: boolean;
  rememberedEpBySeason: [string, string][];
  scrollTop: number;
  lastFocusId: string | null;
  handledInitialDetails: boolean;
}

const detailReturnCache = new Map<string, DetailReturnState>();

function saveDetailReturnState(cacheKey: string, state: DetailReturnState) {
  detailReturnCache.delete(cacheKey);
  detailReturnCache.set(cacheKey, state);
  while (detailReturnCache.size > 20) {
    const oldest = detailReturnCache.keys().next().value;
    if (oldest !== undefined) detailReturnCache.delete(oldest);
  }
}

export function DetailScreen({ server, entry, seed }: DetailScreenProps) {
  const { serverApi, catalog, sessionStore } = useAppServices();
  const navigate = useNavigate();
  const location = useLocation();
  const navigationType = useNavigationType();
  const toast = useToastController();
  // Options key / context menu on a More like this poster opens the shared title sheet (R5-HOLD).
  const [titleSheet, setTitleSheet] = useState<MediaItem | null>(null);

  const returnCacheKey = `${server.id}:${location.key && location.key !== 'default' ? location.key : entry.key}`;
  const initialRestored = useMemo(
    () => (navigationType === 'POP' ? detailReturnCache.get(returnCacheKey) ?? null : null),
    // Snapshot once per route mount / key change so POP restores previous page state (CONCEPT 4.8 & 5.1)
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [returnCacheKey],
  );

  const scrollRef = useRef<HTMLElement | null>(null);
  const actorGenRef = useRef(0);
  const lastActorIdRef = useRef<string | null>(null);
  const hasInitialFocusRef = useRef(false);
  const appliedLandingRef = useRef(
    Boolean(initialRestored && (initialRestored.selectedSeasonKey || initialRestored.anchoredEpisodeKey)),
  );
  const handledInitialDetailsRef = useRef(initialRestored?.handledInitialDetails ?? false);
  const rememberedEpBySeasonRef = useRef(
    new Map<string, string>(initialRestored?.rememberedEpBySeason ?? []),
  );
  const lastFocusIdRef = useRef<string | null>(initialRestored?.lastFocusId ?? null);
  const pendingRestoreRef = useRef<{ scrollTop: number; focusId: string | null } | null>(
    initialRestored
      ? { scrollTop: initialRestored.scrollTop, focusId: initialRestored.lastFocusId }
      : null,
  );
  const skipFirstResetRef = useRef(Boolean(initialRestored));

  const [watchlistSnapshot, setWatchlistSnapshot] = useState<WatchlistSnapshot>(() =>
    catalog.watchlistStore.getState(),
  );
  const [isUpdatingWatchlist, setIsUpdatingWatchlist] = useState(false);
  const [mutationState, setMutationState] = useState<MutationState>(() =>
    catalog.mutations.getState(),
  );
  const [bulkProgress, setBulkProgress] = useState<BulkMarkProgress | null>(null);

  const [selectedSeasonKey, setSelectedSeasonKey] = useState<string | null>(
    initialRestored ? initialRestored.selectedSeasonKey : (entry.seasonKey ?? null),
  );
  const [anchoredEpisodeKey, setAnchoredEpisodeKey] = useState<string | null>(
    initialRestored ? initialRestored.anchoredEpisodeKey : (entry.episodeKey ?? null),
  );
  const [activeTab, setActiveTab] = useState<TitleTab>(
    initialRestored
      ? initialRestored.activeTab
      : seed?.type === 'show' || seed?.type === 'season' || seed?.type === 'episode'
        ? 'episodes'
        : 'more',
  );
  const [userPickedTab, setUserPickedTab] = useState(initialRestored?.userPickedTab ?? false);

  const [showMoreMenu, setShowMoreMenu] = useState(false);
  const [optionsEpisode, setOptionsEpisode] = useState<PlexMetadataDto | null>(null);
  const [panelEpisodeKey, setPanelEpisodeKey] = useState<string | null>(null);
  const [confirmPlan, setConfirmPlan] = useState<ScopedMarkPlan | null>(null);
  const [showTrailerOverlay, setShowTrailerOverlay] = useState(false);

  const [moreWithActor, setMoreWithActor] = useState<{
    id: string;
    name: string;
    items: MediaItem[];
  } | null>(null);
  const [moreWithCheckedId, setMoreWithCheckedId] = useState<string | null>(null);

  // Observe shared WatchlistStore and MutationQueue
  useEffect(() => {
    setWatchlistSnapshot(catalog.watchlistStore.getState());
    return catalog.watchlistStore.subscribe(setWatchlistSnapshot);
  }, [catalog]);

  useEffect(() => {
    setMutationState(catalog.mutations.getState());
    return catalog.mutations.subscribe(setMutationState);
  }, [catalog]);

  // Surface deferred mutation commit failures assertively with Retry (CONCEPT 5.3)
  const lastFailureRef = useRef<MutationState['failure']>(null);
  useEffect(() => {
    const failure = mutationState.failure;
    if (!failure || failure === lastFailureRef.current) return;
    lastFailureRef.current = failure;
    const msg =
      failure.action.kind === 'watched'
        ? "Couldn't update watched status."
        : failure.action.kind === 'removeWatchlist'
          ? "Couldn't remove from your watchlist."
          : "Couldn't remove from Continue Watching.";
    toast.show(msg, {
      actionLabel: Vocabulary.RETRY,
      onAction: () => {
        catalog.mutations.retry();
      },
      assertive: true,
    });
  }, [mutationState.failure, catalog.mutations, toast]);

  const {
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
  } = useDetailLoader({
    server,
    entry,
    serverApi,
    catalog,
    sessionStore,
    onEmptyKey: () => navigate('/', { replace: true }),
    onEntryChange: (nextEntry) => {
      if (skipFirstResetRef.current) {
        skipFirstResetRef.current = false;
      } else {
        setSelectedSeasonKey(nextEntry.seasonKey ?? null);
        setAnchoredEpisodeKey(nextEntry.episodeKey ?? null);
        setPanelEpisodeKey(null);
        setUserPickedTab(false);
        appliedLandingRef.current = false;
        handledInitialDetailsRef.current = false;
      }
    },
    onFreshLoadReset: () => {
      setMoreWithActor(null);
      lastActorIdRef.current = null;
      hasInitialFocusRef.current = false;
      if (!pendingRestoreRef.current) {
        appliedLandingRef.current = false;
        handledInitialDetailsRef.current = false;
      }
    },
  });

  // Track last focused element inside this screen and persist return state for POP navigation
  useEffect(() => {
    const el = scrollRef.current;
    if (!el) return;
    const onFocusIn = (ev: FocusEvent) => {
      const target = ev.target as HTMLElement | null;
      if (!target || target.closest('[data-focus-modal="true"]')) return;
      const focusNode = target.closest<HTMLElement>('[data-focus-id]');
      if (focusNode?.dataset.focusId) {
        lastFocusIdRef.current = focusNode.dataset.focusId;
      }
    };
    el.addEventListener('focusin', onFocusIn);
    return () => el.removeEventListener('focusin', onFocusIn);
  }, []);

  useEffect(() => {
    const persist = () => {
      saveDetailReturnState(returnCacheKey, {
        selectedSeasonKey,
        anchoredEpisodeKey,
        activeTab,
        userPickedTab,
        rememberedEpBySeason: Array.from(rememberedEpBySeasonRef.current.entries()),
        scrollTop: scrollRef.current?.scrollTop ?? 0,
        lastFocusId: lastFocusIdRef.current,
        handledInitialDetails: handledInitialDetailsRef.current,
      });
    };
    persist();
    return persist;
  }, [returnCacheKey, selectedSeasonKey, anchoredEpisodeKey, activeTab, userPickedTab]);

  const effectiveMetadata = useMemo(() => {
    if (!metadata) return null;
    return isMetadataShow(metadata)
      ? metadata
      : applyWatchedOverlayToMetadata(metadata, mutationState);
  }, [metadata, mutationState]);

  const effectiveSeasons = useMemo(
    () => applyWatchedOverlayToSeasons(seasons, mutationState),
    [seasons, mutationState],
  );

  const isShow = effectiveMetadata
    ? isMetadataShow(effectiveMetadata)
    : seed?.type === 'show' || seed?.type === 'season' || seed?.type === 'episode';

  const displayTitle = effectiveMetadata?.title ?? seed?.title ?? '';

  // Document title per CONCEPT 1.1
  useEffect(() => {
    if (displayTitle) {
      document.title = `${displayTitle} · Reelhouse`;
    }
    return () => {
      document.title = 'Reelhouse';
    };
  }, [displayTitle]);

  // Resolve show landing target (season, episode anchor, auto-open Episode Details)
  useEffect(() => {
    if (!isShow) return;
    const landing = resolveShowLanding(resolvedEntry, effectiveSeasons, onDeckEpisode);
    if (!appliedLandingRef.current) {
      if (landing.seasonKey) setSelectedSeasonKey(landing.seasonKey);
      if (landing.episodeKey) setAnchoredEpisodeKey(landing.episodeKey);
      if (episodesLoaded || (landing.seasonKey && landing.episodeKey)) {
        appliedLandingRef.current = true;
      }
    } else if (!selectedSeasonKey && landing.seasonKey) {
      setSelectedSeasonKey(landing.seasonKey);
      setAnchoredEpisodeKey(landing.episodeKey);
    }

    const detailsKey = resolvedEntry.episodeKey?.trim() || (landing.openDetails ? landing.episodeKey : null);
    if (!handledInitialDetailsRef.current && detailsKey) {
      setPanelEpisodeKey(detailsKey);
      handledInitialDetailsRef.current = true;
    }
  }, [isShow, resolvedEntry, effectiveSeasons, onDeckEpisode, episodesLoaded, selectedSeasonKey]);

  const tabs = useMemo(
    () =>
      availableTitleTabs({
        isShow,
        episodesLoading: isLoadingEpisodes,
        episodesError,
        hasSeasons: effectiveSeasons.length > 0,
        hasRelated: related.length > 0,
        hasCastOrCrew: Boolean(
          effectiveMetadata &&
            ((effectiveMetadata.roles?.length ?? 0) > 0 ||
              (effectiveMetadata.directors?.length ?? 0) > 0 ||
              (effectiveMetadata.writers?.length ?? 0) > 0),
        ),
        hasDetails: hasDetailsMetadata(effectiveMetadata),
      }),
    [isShow, isLoadingEpisodes, episodesError, effectiveSeasons.length, related.length, effectiveMetadata],
  );

  const effectiveTab = resolveEffectiveActiveTab(activeTab, tabs);

  useEffect(() => {
    if (tabs.length === 0) return;
    if (!userPickedTab || !tabs.includes(activeTab)) {
      setActiveTab(tabs[0]!);
    }
  }, [tabs, userPickedTab, activeTab]);

  // Initial keyboard focus on primary action (or restored focus/scroll on Back from player)
  useEffect(() => {
    const pending = pendingRestoreRef.current;
    if (pending && effectiveMetadata) {
      const needsEpisodes =
        isShow &&
        (pending.focusId === 'detail-tab-anchor' ||
          pending.focusId?.startsWith('episode-') ||
          pending.focusId?.startsWith('season-'));
      if (needsEpisodes && !episodesLoaded && !episodesError) return;
      pendingRestoreRef.current = null;
      hasInitialFocusRef.current = true;
      if (scrollRef.current && pending.scrollTop > 0) {
        scrollRef.current.scrollTop = pending.scrollTop;
      }
      const target =
        (pending.focusId
          ? document.querySelector<HTMLElement>(`[data-focus-id="${pending.focusId}"]`)
          : null) ??
        (pending.focusId?.startsWith('episode-')
          ? document.querySelector<HTMLElement>('[data-focus-id="detail-tab-anchor"]')
          : null) ??
        document.querySelector<HTMLElement>('[data-focus-id="detail-primary"]');
      focusElement(target, { scroll: false });
      return;
    }

    if (effectiveMetadata && !hasInitialFocusRef.current) {
      hasInitialFocusRef.current = true;
      focusElement(document.querySelector<HTMLElement>('[data-focus-id="detail-primary"]'), {
        scroll: false,
      });
    } else if (!effectiveMetadata && !seed && error) {
      focusElement(document.querySelector<HTMLElement>('[data-focus-id="detail-retry"]'), {
        scroll: false,
      });
    }
  }, [effectiveMetadata, seed, error, isShow, episodesLoaded, episodesError]);

  // Intercept Back/Escape from tabs or content zone to scroll top and focus primary action (CONCEPT 4.8)
  const anyOverlayOpen =
    showMoreMenu ||
    optionsEpisode !== null ||
    panelEpisodeKey !== null ||
    confirmPlan !== null ||
    showTrailerOverlay;

  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if (anyOverlayOpen) return;
      const active = document.activeElement as HTMLElement | null;
      if (!active) return;

      // T2: Down from the actions goes to the tab strip; Down from the strip goes into the pane.
      if (e.key === 'ArrowDown' && active.closest('[data-focus-row="detail-actions"]')) {
        const target = document.querySelector<HTMLElement>('[data-focus-id="detail-active-tab"]');
        if (target) {
          e.preventDefault();
          e.stopPropagation();
          focusElement(target, { scroll: false });
        }
        return;
      }

      // Details pane holds nothing focusable: Down on the strip stays put.
      if (
        e.key === 'ArrowDown' &&
        effectiveTab === 'details' &&
        active.closest('[data-focus-row="detail-tabs"]')
      ) {
        e.preventDefault();
        e.stopPropagation();
        return;
      }

      // Back from the tabs or the pane focuses the primary. Nothing moves (the hero never scrolls).
      if (e.key !== 'Escape' && e.key !== 'Backspace') return;
      // The cast pane handles Back first while "More with" shows (it returns to the person).
      if (document.querySelector('[data-title-more-with="open"]')) return;
      if (active.closest('[data-title-zone="tabs"], [data-title-zone="content"]')) {
        e.preventDefault();
        e.stopPropagation();
        focusElement(document.querySelector<HTMLElement>('[data-focus-id="detail-primary"]'), {
          scroll: false,
        });
      }
    };
    window.addEventListener('keydown', onKeyDown, true);
    return () => window.removeEventListener('keydown', onKeyDown, true);
  }, [effectiveTab, anyOverlayOpen]);

  const handleBack = useCallback(() => {
    if (window.history.length > 1) navigate(-1);
    else navigate('/');
  }, [navigate]);

  const handlePlay = useCallback(
    (playKey: string, fromStart: boolean) => {
      catalog.mutations.cancelWatched(playKey);
      navigate(playPath(playKey, { fromStart }));
    },
    [catalog.mutations, navigate],
  );

  const focusSeasonChips = useCallback(() => {
    setUserPickedTab(true);
    setActiveTab('episodes');
    window.setTimeout(() => {
      focusElement(
        document.querySelector<HTMLElement>('[data-focus-id="detail-season-picker"]') ??
          document.querySelector<HTMLElement>('[data-focus-id="detail-tab-anchor"]'),
        { scroll: false },
      );
    }, 120);
  }, []);

  const handleOpenItem = useCallback(
    (nextItem: MediaItem) => {
      putSeed(toSeed(nextItem));
      navigate(itemOpenRoute(nextItem));
    },
    [navigate],
  );

  const handleToggleWatchlist = useCallback(async () => {
    if (!effectiveMetadata || isUpdatingWatchlist) return;
    const item = metadataToMediaItem(effectiveMetadata);
    const discoverKey = itemDiscoverRatingKey(item);
    if (!discoverKey) return;
    const membership = membershipFromSnapshot(watchlistSnapshot, discoverKey);
    if (membership === 'unknown') return;

    if (membership === 'member') {
      try {
        await catalog.mutations.enqueue({ kind: 'removeWatchlist', item });
        toast.show(Vocabulary.TOAST_WATCHLIST_REMOVED, {
          actionLabel: Vocabulary.UNDO,
          onAction: () => {
            catalog.mutations.undo();
          },
        });
      } catch {
        toast.show("Couldn't remove from your watchlist.", { assertive: true });
      }
      return;
    }

    const pending = catalog.mutations.getState().pending;
    if (
      pending?.kind === 'removeWatchlist' &&
      (itemDiscoverRatingKey(pending.item) ?? pending.item.ratingKey) === discoverKey
    ) {
      catalog.mutations.undo();
      toast.show(Vocabulary.TOAST_WATCHLIST_SAVED);
      return;
    }

    setIsUpdatingWatchlist(true);
    try {
      await catalog.addToWatchlist(item);
      toast.show(Vocabulary.TOAST_WATCHLIST_SAVED);
    } catch {
      toast.show("Couldn't save to your watchlist. Try again.", { assertive: true });
    } finally {
      setIsUpdatingWatchlist(false);
    }
  }, [catalog, effectiveMetadata, isUpdatingWatchlist, toast, watchlistSnapshot]);

  const enqueueWatched = useCallback(
    async (targetKey: string, watched: boolean, toastText: string) => {
      try {
        await catalog.mutations.enqueue({ kind: 'watched', key: targetKey, watched });
        toast.show(toastText, {
          actionLabel: Vocabulary.UNDO,
          onAction: () => {
            catalog.mutations.undo();
          },
        });
      } catch {
        toast.show("Couldn't update watched status.", { assertive: true });
      }
    },
    [catalog.mutations, toast],
  );

  const executeScopedMark = useCallback(
    async (plan: ScopedMarkPlan) => {
      if (bulkProgress) return;
      const total = plan.episodesToWrite.length;
      if (total === 0) return;
      let doneCount = 0;
      setBulkProgress({ completed: 0, total, watched: plan.targetWatched });
      try {
        await catalog.markEpisodes(plan.episodesToWrite, plan.targetWatched, (done) => {
          doneCount = done;
          setBulkProgress({ completed: done, total, watched: plan.targetWatched });
        });
        setBulkProgress(null);
        const verb = plan.targetWatched ? 'watched' : 'unwatched';
        const unit = total === 1 ? 'episode' : 'episodes';
        toast.show(`Marked ${total} ${unit} ${verb}`);
        void refresh(true);
      } catch {
        setBulkProgress(null);
        toast.show(`Marked ${doneCount} of ${total}. Couldn't finish.`, { assertive: true });
        void refresh(true);
      }
    },
    [bulkProgress, catalog, refresh, toast],
  );

  const loadMoreWithActor = useCallback(
    async (actor: PlexCredit) => {
      const actorId = actor.id?.trim();
      const actorName = actor.tag.trim();
      if (!actorId || !actorName) return;
      if (lastActorIdRef.current === actorId && moreWithActor?.id === actorId) return;
      lastActorIdRef.current = actorId;
      setMoreWithCheckedId(null);

      const gen = ++actorGenRef.current;
      const currentKey = effectiveMetadata?.ratingKey ?? entry.key;
      const desiredType = isShow ? 'show' : 'movie';
      try {
        const sections = await catalog.sections();
        const matching = sections.filter((s) => s.type.toLowerCase() === desiredType);
        const targets = matching.length > 0 ? matching : sections;
        const collected: MediaItem[] = [];
        const seen = new Set<string>();
        for (const section of targets) {
          const page = await catalog.fetchByActor(section.id, actorId, 0, 20);
          for (const candidate of page.items) {
            const key = itemLibraryRatingKey(candidate) ?? candidate.ratingKey;
            if (key !== currentKey && !seen.has(key)) {
              seen.add(key);
              collected.push(candidate);
            }
          }
          if (collected.length >= 15) break;
        }
        if (actorGenRef.current === gen) {
          setMoreWithActor(collected.length > 0 ? { id: actorId, name: actorName, items: collected.slice(0, 15) } : null);
          setMoreWithCheckedId(actorId);
        }
      } catch {
        // The cast pane tells the viewer nothing else was found and stays on the person.
        if (actorGenRef.current === gen) setMoreWithCheckedId(actorId);
      }
    },
    [catalog, effectiveMetadata?.ratingKey, entry.key, isShow, moreWithActor?.id],
  );

  const currentSeason = useMemo(
    () =>
      effectiveSeasons.find((s) => s.metadata.ratingKey === selectedSeasonKey) ??
      effectiveSeasons[0] ??
      null,
    [effectiveSeasons, selectedSeasonKey],
  );

  const panelEpisode = useMemo(() => {
    if (!panelEpisodeKey) return null;
    const fromSeasons = effectiveSeasons
      .flatMap((s) => s.episodes)
      .find((ep) => ep.ratingKey === panelEpisodeKey);
    if (fromSeasons) return fromSeasons;
    if (onDeckEpisode?.ratingKey === panelEpisodeKey) {
      return applyWatchedOverlayToMetadata(onDeckEpisode, mutationState);
    }
    if (entryEpisode?.ratingKey === panelEpisodeKey) {
      return applyWatchedOverlayToMetadata(entryEpisode, mutationState);
    }
    return null;
  }, [panelEpisodeKey, effectiveSeasons, onDeckEpisode, entryEpisode, mutationState]);

  const showActionCtx = useMemo(() => {
    if (!effectiveMetadata || !isMetadataShow(effectiveMetadata)) return null;
    return deriveShowActionContext(effectiveMetadata, effectiveSeasons, onDeckEpisode, mutationState);
  }, [effectiveMetadata, effectiveSeasons, onDeckEpisode, mutationState]);

  const ratings = useMemo(() => extractTitleRatings(effectiveMetadata), [effectiveMetadata]);
  const mediaBadges = useMemo(() => {
    const fallbackEp = showActionCtx?.targetEpisode ?? effectiveSeasons[0]?.episodes[0] ?? null;
    return extractTitleMediaBadges(effectiveMetadata, fallbackEp);
  }, [effectiveMetadata, showActionCtx?.targetEpisode, effectiveSeasons]);

  const displayArtPath = resolveBackdropPath(
    effectiveMetadata?.art,
    seed?.artPath,
    effectiveMetadata?.thumb ?? effectiveMetadata?.grandparentThumb,
    seed?.posterPath,
  );
  const displayLogoPath = effectiveMetadata?.clearLogoPath ?? seed?.logoPath ?? null;
  const displayLogoUrl = useMemo(
    () => buildTranscodePhotoUrl(server.baseUrl, displayLogoPath, server.accessToken, 720, 220),
    [server.baseUrl, server.accessToken, displayLogoPath],
  );
  const phoneArtUrl = useMemo(
    () => buildTranscodePhotoUrl(server.baseUrl, displayArtPath, server.accessToken, 960, 540),
    [server.baseUrl, server.accessToken, displayArtPath],
  );

  const discoverKey = useMemo(() => {
    if (!effectiveMetadata) return null;
    return itemDiscoverRatingKey(metadataToMediaItem(effectiveMetadata));
  }, [effectiveMetadata]);
  const trailerGuidId = useMemo(
    () => (effectiveMetadata ? trailerGuidIdForMetadata(effectiveMetadata) : null),
    [effectiveMetadata],
  );
  const membership = membershipFromSnapshot(watchlistSnapshot, discoverKey);
  const isSaved = membership === 'member';
  const watchlistPending = isUpdatingWatchlist || membership === 'unknown';

  const movieOffset = !isShow ? Math.max(0, effectiveMetadata?.viewOffset ?? 0) : 0;
  const movieDuration = !isShow ? Math.max(0, effectiveMetadata?.duration ?? 0) : 0;
  const movieInProgress =
    !isShow && movieOffset > 0 && (movieDuration <= 0 || movieOffset < movieDuration);
  const movieRemainingMs =
    movieInProgress && movieDuration > movieOffset ? movieDuration - movieOffset : 0;

  const primaryTargetKey = isShow
    ? (showActionCtx?.targetEpisode?.ratingKey ?? null)
    : (effectiveMetadata?.ratingKey ?? null);
  const primaryLabel = isShow
    ? (showActionCtx?.buttonLabel ?? Vocabulary.PLAY)
    : moviePrimaryAction(movieInProgress);
  const primarySublabel = isShow
    ? (showActionCtx?.buttonSublabel ?? null)
    : movieInProgress && movieRemainingMs > 0
      ? formatTimeLeft(movieRemainingMs)
      : formatRuntime(movieDuration);
  const primaryProgress = isShow
    ? (showActionCtx?.progressFraction ?? null)
    : movieInProgress && movieDuration > 0
      ? Math.min(1, Math.max(0, movieOffset / movieDuration))
      : null;

  const moreOptions = useMemo<OptionItem[]>(() => {
    if (!effectiveMetadata) return [];
    if (!isShow) {
      const watched = isMetadataWatched(effectiveMetadata);
      const startOver: OptionItem[] = movieInProgress
        ? [
            {
              id: 'movie-start-over',
              label: Vocabulary.START_OVER,
              icon: <StartOverIcon />,
              onClick: () => {
                setShowMoreMenu(false);
                handlePlay(effectiveMetadata.ratingKey, true);
              },
            },
          ]
        : [];
      return [
        ...startOver,
        {
          id: 'movie-watched',
          label: watched ? 'Mark unwatched' : 'Mark watched',
          icon: <CheckIcon />,
          onClick: () => {
            setShowMoreMenu(false);
            const nextWatched = !watched;
            void enqueueWatched(
              effectiveMetadata.ratingKey,
              nextWatched,
              nextWatched ? 'Marked watched' : 'Marked unwatched',
            );
          },
        },
      ];
    }

    const opts: OptionItem[] = [];
    if (!episodesLoaded) {
      opts.push(
        {
          id: 'loading-season',
          label: 'Mark season watched',
          sublabel: 'Loading episodes…',
          icon: <CheckIcon />,
          enabled: false,
          onClick: () => {},
        },
        {
          id: 'loading-show',
          label: 'Mark show watched',
          sublabel: 'Loading episodes…',
          icon: <CheckIcon />,
          enabled: false,
          onClick: () => {},
        },
      );
      return opts;
    }

    if (currentSeason) {
      const seasonLabel = seasonDisplayName(currentSeason);
      const seasonComplete =
        currentSeason.episodes.length > 0 && currentSeason.episodes.every(isMetadataWatched);
      const seasonPlan = buildScopedMarkPlan(
        'season',
        seasonLabel,
        effectiveMetadata.title,
        currentSeason.episodes,
        !seasonComplete,
      );
      if (seasonPlan) {
        opts.push({
          id: 'mark-season',
          label: seasonComplete
            ? `Mark ${seasonLabel} unwatched`
            : `Mark ${seasonLabel} watched`,
          sublabel: formatCount(seasonPlan.episodesToWrite.length, 'episode', 'episodes'),
          icon: <CheckIcon />,
          enabled: !bulkProgress,
          onClick: () => {
            setShowMoreMenu(false);
            setConfirmPlan(seasonPlan);
          },
        });
      }
    }

    const allEpisodes = effectiveSeasons.flatMap((s) => s.episodes);
    const showComplete = allEpisodes.length > 0 && allEpisodes.every(isMetadataWatched);
    const showPlan = buildScopedMarkPlan(
      'show',
      effectiveMetadata.title,
      effectiveMetadata.title,
      allEpisodes,
      !showComplete,
    );
    if (showPlan) {
      opts.push({
        id: 'mark-show',
        label: showComplete ? 'Mark show unwatched' : 'Mark show watched',
        sublabel: formatCount(showPlan.episodesToWrite.length, 'episode', 'episodes'),
        icon: <CheckIcon />,
        enabled: !bulkProgress,
        onClick: () => {
          setShowMoreMenu(false);
          setConfirmPlan(showPlan);
        },
      });
    }

    const regularSeasons = effectiveSeasons.filter((s) => s.metadata.index !== 0);
    const firstEp = (regularSeasons.length > 0 ? regularSeasons : effectiveSeasons)[0]?.episodes[0];
    if (firstEp) {
      const code = formatEpisodeCode(firstEp.parentIndex, firstEp.index) ?? 'S1 E1';
      opts.push({
        id: 'play-s1e1',
        label: `Play from ${code}`,
        icon: <StartOverIcon />,
        onClick: () => {
          setShowMoreMenu(false);
          handlePlay(firstEp.ratingKey, true);
        },
      });
    }

    if (effectiveSeasons.length > 1) {
      opts.push({
        id: 'go-to-season',
        label: 'Go to season',
        icon: <EpisodesIcon />,
        onClick: () => {
          setShowMoreMenu(false);
          focusSeasonChips();
        },
      });
    }

    return opts;
  }, [
    bulkProgress,
    currentSeason,
    effectiveMetadata,
    effectiveSeasons,
    enqueueWatched,
    episodesLoaded,
    handlePlay,
    isShow,
    movieInProgress,
    focusSeasonChips,
  ]);

  const episodeOptions = useMemo<OptionItem[]>(() => {
    if (!optionsEpisode) return [];
    const watched = isMetadataWatched(optionsEpisode);
    return [
      // Same words as the shared title sheet (R5-HOLD); episodes keep their own panel rows.
      {
        id: 'ep-play',
        label: (optionsEpisode.viewOffset ?? 0) > 0 ? TitleActionsCopy.RESUME : TitleActionsCopy.PLAY,
        icon: <PlayIcon />,
        onClick: () => {
          const key = optionsEpisode.ratingKey;
          setOptionsEpisode(null);
          handlePlay(key, false);
        },
      },
      {
        id: 'ep-details',
        label: 'Details',
        icon: <InfoIcon />,
        onClick: () => {
          setPanelEpisodeKey(optionsEpisode.ratingKey);
          setOptionsEpisode(null);
        },
      },
      {
        id: 'ep-start-over',
        label: Vocabulary.START_OVER,
        icon: <StartOverIcon />,
        onClick: () => {
          const key = optionsEpisode.ratingKey;
          setOptionsEpisode(null);
          handlePlay(key, true);
        },
      },
      {
        id: 'ep-watched',
        label: watched ? TitleActionsCopy.MARK_UNWATCHED : TitleActionsCopy.MARK_WATCHED,
        icon: <CheckIcon />,
        onClick: () => {
          const target = optionsEpisode;
          setOptionsEpisode(null);
          const nextWatched = !watched;
          const code = formatEpisodeCode(target.parentIndex, target.index) ?? target.title;
          const verb = nextWatched ? 'watched' : 'unwatched';
          void enqueueWatched(target.ratingKey, nextWatched, `Marked ${code} ${verb}`);
        },
      },
      {
        id: 'ep-go-to-season',
        label: 'Go to season',
        icon: <EpisodesIcon />,
        onClick: () => {
          setOptionsEpisode(null);
          focusSeasonChips();
        },
      },
    ].filter((opt) => opt.id !== 'ep-go-to-season' || effectiveSeasons.length > 1);
  }, [optionsEpisode, effectiveSeasons, enqueueWatched, handlePlay, focusSeasonChips]);

  const closeMoreMenu = useCallback(() => setShowMoreMenu(false), []);
  const closeEpisodePanel = useCallback(() => {
    setPanelEpisodeKey(null);
    // Return to the row that opened it (the anchor follows focus), else the primary.
    const fromRow = lastFocusIdRef.current === 'detail-tab-anchor' || lastFocusIdRef.current?.startsWith('episode-');
    window.setTimeout(() => {
      focusElement(
        (fromRow ? document.querySelector<HTMLElement>('[data-focus-id="detail-tab-anchor"]') : null) ??
          document.querySelector<HTMLElement>('[data-focus-id="detail-primary"]'),
        { scroll: false },
      );
    }, 200);
  }, []);
  const showNothingMoreWith = useCallback(
    (name: string) => toast.show(TitleCopy.nothingMoreWith(name)),
    [toast],
  );
  const detailRows = useMemo(() => titleDetailRows(effectiveMetadata), [effectiveMetadata]);

  // Hard failure with no seed
  if (!effectiveMetadata && !seed && error) {
    return (
      <main className="detail-screen detail-screen-empty">
        <div className="detail-top-nav">
          <button type="button" className="title-back-mouse" onClick={handleBack}>
            <ChevronLeftIcon />
            <span>{TitleCopy.BACK}</span>
          </button>
        </div>
        <div className="detail-error-center">
          <div className="t-body-large">{error}</div>
          <KitButton
            label={Vocabulary.RETRY}
            variant="primary"
            focusId="detail-retry"
            onClick={() => void refresh(false)}
          />
        </div>
      </main>
    );
  }

  const seasonCountLabel = isShow
    ? (() => {
        const count =
          effectiveSeasons.filter((s) => s.metadata.index !== 0).length ||
          effectiveMetadata?.childCount ||
          0;
        return count > 0 ? formatCount(count, 'season', 'seasons') : null;
      })()
    : formatRuntime(effectiveMetadata?.duration ?? 0);

  const synopsis = effectiveMetadata?.summary?.trim() || seed?.summary?.trim() || '';

  return (
    <main
      ref={scrollRef}
      className={`detail-screen title-t2${isShow ? ' is-show' : ''}${navigationType === 'POP' ? ' is-return' : ''}`}
      data-scroll-vertical="true"
    >
      <div className="title-ambient-backdrop" aria-hidden="true" />
      <PlexBackdrop
        imagePath={displayArtPath}
        server={server}
        fadeEnd={1}
        trailerGuidId={trailerGuidId}
        trailerTargetKey={effectiveMetadata?.ratingKey ?? entry.key}
        trailerActive={!anyOverlayOpen}
      />

      {/* Phone 390 top art banner (desktop uses full-screen PlexBackdrop) */}
      <div className="title-phone-banner" aria-hidden="true">
        {phoneArtUrl && <img src={phoneArtUrl} alt="" decoding="async" />}
        <div className="title-phone-banner-fade" />
      </div>

      {/* Back for the mouse and touch only; never a keyboard stop (the remote has Back). */}
      <div className="detail-top-nav">
        <button type="button" className="title-back-mouse" tabIndex={-1} aria-label={TitleCopy.BACK} onClick={handleBack}>
          <ChevronLeftIcon />
          <span>{TitleCopy.BACK}</span>
        </button>
      </div>

      <div className="title-t2-layout">
        {/* Band 1: the hero. Fixed in the top half; it never scrolls. */}
        <section className="title-hero title-band" style={{ '--band': 0 } as React.CSSProperties} data-title-zone="actions">
          <TitleArt title={displayTitle} logoUrl={displayLogoUrl} logoKnown={Boolean(effectiveMetadata)}
            className="title-hero-name" timeoutMs={TITLE_PAGE_LOGO_TIMEOUT_MS} />

          <DetailMetaLine
            year={effectiveMetadata?.year ?? seed?.year ?? null}
            contentRating={effectiveMetadata?.contentRating}
            durationOrSeasons={seasonCountLabel}
            genres={(effectiveMetadata?.genres ?? []).map((g) => g.tag).filter(Boolean).slice(0, 3)}
          />

          {ratings.length > 0 || mediaBadges.length > 0 ? (
            <BadgesRow
              ratings={ratings}
              contentRating={null}
              mediaBadges={mediaBadges}
              className="title-hero-badges"
            />
          ) : (
            !effectiveMetadata && <div className="title-hero-badges-slot" aria-hidden="true" />
          )}

          {/* Movies: two lines of synopsis. Shows: a strip hero; episode rows carry the text. */}
          {!isShow && <p className="title-hero-synopsis clamp-2">{synopsis}</p>}

          {!effectiveMetadata ? (
            <div className="title-actions-skeleton-wrap">
              <SkeletonGroup delayMs={150} className="title-actions-skeleton">
                <SkeletonBlock width="172px" height="44px" radius="var(--r-ctrl)" />
                <SkeletonBlock width="44px" height="44px" radius="50%" />
                <SkeletonBlock width="44px" height="44px" radius="50%" />
                <SkeletonBlock width="44px" height="44px" radius="50%" />
              </SkeletonGroup>
            </div>
          ) : (
            <div className="title-actions" data-focus-row="detail-actions">
              {primaryTargetKey && (
                <KitButton
                  label={primaryLabel}
                  sublabel={primarySublabel}
                  icon={<PlayIcon />}
                  variant="primary"
                  progressFraction={primaryProgress}
                  focusId="detail-primary"
                  className="title-primary-btn"
                  onClick={() => handlePlay(primaryTargetKey, showActionCtx?.restartingShow === true)}
                />
              )}
              {trailerGuidId && (
                <TitleIconAction
                  icon={<TrailerIcon />}
                  label={TitleCopy.TRAILER}
                  focusId={primaryTargetKey ? 'detail-trailer' : 'detail-primary'}
                  onClick={() => setShowTrailerOverlay(true)}
                />
              )}
              {discoverKey && (
                <TitleIconAction
                  icon={isSaved ? <CheckIcon /> : <PlusIcon />}
                  label={isSaved ? TitleCopy.SAVED : TitleCopy.ADD_TO_WATCHLIST}
                  disabled={watchlistPending}
                  focusId={!primaryTargetKey && !trailerGuidId ? 'detail-primary' : 'detail-watchlist'}
                  onClick={() => void handleToggleWatchlist()}
                />
              )}
              <span className="title-more-anchor">
                <TitleIconAction
                  icon={<MoreIcon />}
                  label={TitleCopy.MORE}
                  focusId={!primaryTargetKey && !trailerGuidId && !discoverKey ? 'detail-primary' : 'detail-more'}
                  onClick={() => setShowMoreMenu(true)}
                />
                <TitleMoreMenu
                  open={showMoreMenu}
                  options={moreOptions}
                  onDismiss={closeMoreMenu}
                  returnFocusId={!primaryTargetKey && !trailerGuidId && !discoverKey ? 'detail-primary' : 'detail-more'}
                />
              </span>
              {isShow && showActionCtx?.headingLine && (
                <span className="title-heading-line clamp-1">{showActionCtx.headingLine}</span>
              )}
            </div>
          )}

          {bulkProgress && (
            <div className="t-caption title-bulk-progress" role="status" aria-live="polite">
              <PlexSpinner size={14} strokeWidth={2} label="Updating" />
              <span>
                Marking {bulkProgress.completed} of {bulkProgress.total}{' '}
                {bulkProgress.watched ? 'watched' : 'unwatched'}…
              </span>
            </div>
          )}

          {error && (
            <div className="title-inline-error">
              <span className="t-body-medium">{error}</span>
              <KitButton label={Vocabulary.RETRY} variant="ghost" onClick={() => void refresh(true)} />
            </div>
          )}
        </section>

        {tabs.length > 0 && (
          <>
            {/* Band 2: the tab strip. Band 3: the pane that switches with it. */}
            <div className="title-band" style={{ '--band': 1 } as React.CSSProperties}>
              <TitleTabStrip
                tabs={tabs}
                activeTab={effectiveTab}
                onSelect={(tab) => {
                  setUserPickedTab(true);
                  setActiveTab(tab);
                }}
              />
            </div>

            <div className="title-pane title-band" style={{ '--band': 2 } as React.CSSProperties} data-title-zone="content">
              {effectiveTab === 'episodes' && (
                <TitlePaneSwitch paneKey="episodes">
                  <EpisodesPane
                    seasons={effectiveSeasons}
                    selectedSeasonKey={currentSeason?.metadata.ratingKey ?? null}
                    anchoredEpisodeKey={anchoredEpisodeKey}
                    upNextKey={showActionCtx?.targetEpisode?.ratingKey ?? null}
                    isLoading={isLoadingEpisodes}
                    error={episodesError}
                    server={server}
                    onSelectSeason={(seasonKey) => {
                      setSelectedSeasonKey(seasonKey);
                      const nextSeason = effectiveSeasons.find((s) => s.metadata.ratingKey === seasonKey);
                      if (nextSeason) {
                        const anchor = pickSeasonAnchorEpisode(
                          nextSeason,
                          rememberedEpBySeasonRef.current.get(seasonKey) ?? null,
                        );
                        setAnchoredEpisodeKey(anchor?.ratingKey ?? null);
                      }
                    }}
                    onFocusEpisode={(ep) => {
                      setAnchoredEpisodeKey(ep.ratingKey);
                      if (currentSeason) {
                        rememberedEpBySeasonRef.current.set(currentSeason.metadata.ratingKey, ep.ratingKey);
                      }
                    }}
                    onPlay={handlePlay}
                    onEpisodeOptions={(ep) => setOptionsEpisode(ep)}
                    onRetry={retryEpisodes}
                  />
                </TitlePaneSwitch>
              )}

              {effectiveTab === 'more' && (
                <TitlePaneSwitch paneKey="more">
                  <MoreLikeThisPane items={related} server={server} onOpen={handleOpenItem}
                    onOptions={setTitleSheet} />
                </TitlePaneSwitch>
              )}

              {effectiveTab === 'cast' && effectiveMetadata && (
                <CastPane
                  metadata={effectiveMetadata}
                  server={server}
                  moreWith={moreWithActor}
                  moreWithCheckedId={moreWithCheckedId}
                  onRequestMoreWith={loadMoreWithActor}
                  onNothingMoreWith={showNothingMoreWith}
                  onOpen={handleOpenItem}
                  onOptions={setTitleSheet}
                />
              )}

              {effectiveTab === 'details' && effectiveMetadata && (
                <DetailsPane
                  rows={detailRows}
                  lead={isShow ? effectiveMetadata.summary : effectiveMetadata.tagline}
                  leadLines={isShow ? 3 : 1}
                />
              )}
            </div>
          </>
        )}
      </div>

      {/* Overlays */}
      <OptionsSheet
        open={optionsEpisode !== null}
        title={
          optionsEpisode
            ? [formatEpisodeCode(optionsEpisode.parentIndex, optionsEpisode.index), optionsEpisode.title]
                .filter(Boolean)
                .join(' · ')
            : ''
        }
        subtitle={displayTitle || null}
        options={episodeOptions}
        onDismiss={() => setOptionsEpisode(null)}
      />

      <EpisodePanel
        episode={panelEpisode}
        open={panelEpisodeKey !== null}
        error={panelEpisodeKey === resolvedEntry.episodeKey?.trim() ? entryEpisodeError : null}
        onRetry={retryEntryEpisode}
        showTitle={displayTitle}
        server={server}
        onDismiss={closeEpisodePanel}
        onPlay={handlePlay}
        onToggleWatched={(ep, targetWatched) => {
          const code = formatEpisodeCode(ep.parentIndex, ep.index) ?? ep.title;
          const verb = targetWatched ? 'watched' : 'unwatched';
          void enqueueWatched(ep.ratingKey, targetWatched, `Marked ${code} ${verb}`);
        }}
      />

      <ConfirmDialog
        open={confirmPlan !== null}
        title={confirmPlan?.confirmTitle ?? ''}
        body={confirmPlan?.confirmBody ?? ''}
        confirmLabel={confirmPlan?.confirmActionLabel ?? 'Confirm'}
        onCancel={() => setConfirmPlan(null)}
        onConfirm={() => {
          const plan = confirmPlan;
          setConfirmPlan(null);
          if (plan) void executeScopedMark(plan);
        }}
      />

      <TrailerOverlay
        open={showTrailerOverlay}
        title={displayTitle}
        discoverId={trailerGuidId}
        onDismiss={() => setShowTrailerOverlay(false)}
      />

      <TitleActionsSheet
        target={titleSheet ? { item: titleSheet } : null}
        onClose={() => setTitleSheet(null)}
        onOpen={handleOpenItem}
        onPlay={(key) => handlePlay(key, false)}
        toast={toast}
      />
      <ToastHost controller={toast} />
    </main>
  );
}

export function DetailMetaLine({
  year,
  contentRating,
  durationOrSeasons,
  genres,
}: {
  year: number | null;
  contentRating?: string | null;
  durationOrSeasons: string | null;
  genres: readonly string[];
}) {
  const cleanYear = year && year > 0 ? String(year) : null;
  const cleanRating = contentRating?.trim() || null;
  const genreText = genres.length > 0 ? genres.join(', ') : null;
  const parts: React.ReactNode[] = [];
  if (cleanYear) parts.push(<span key="year">{cleanYear}</span>);
  if (cleanRating) parts.push(<BadgePill key="rating" text={cleanRating} soft={false} />);
  if (durationOrSeasons) parts.push(<span key="dur">{durationOrSeasons}</span>);
  if (genreText) parts.push(<span key="genres">{genreText}</span>);
  if (parts.length === 0) return null;

  return (
    <div className="title-meta-row t-body-medium">
      {parts.map((part, idx) => (
        <span key={idx} className="title-meta-seg">
          {idx > 0 && (
            <span className="title-meta-dot" aria-hidden="true">
              ·
            </span>
          )}
          {part}
        </span>
      ))}
    </div>
  );
}
