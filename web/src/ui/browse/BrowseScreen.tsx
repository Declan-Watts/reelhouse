import {
  useCallback,
  useEffect,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
} from 'react';
import { useLocation, useSearchParams } from 'react-router-dom';
import {
  buildTranscodePhotoUrl,
  type LibrarySection,
  type MediaItem,
  type SelectedServer,
} from '../../data/plexModels';
import { mapGenreTitleToDiscoverSlug } from '../../data/plexDiscoverApi';
import { mergeBrowseGenres } from './discoverBrowse';
import type { FirstCharacter, GenreGroup, LibrarySort } from '../../data/reelhouseContracts';
import { browseRouteFocusKeys } from '../../nav/backNavigation';
import {
  clearPointerHover,
  focusElement,
  getFirstContentFocusable,
  hasActiveContentFocus,
  isTopTabsFocused,
  rememberRouteFocus,
  restoreFirstMatchingRouteFocus,
  restoreRouteFocus,
  trackPointerHover,
} from '../../nav/spatialNav';
import { useAppServices } from '../../services/appServices';
import { GenreTile } from '../components/BadgeComponents';
import { useGenreRowArtwork } from '../components/useGenreRowArtwork';
import { BackButton, Chip, KitButton, SegmentedControl, type SegmentOption } from '../kit/Controls';
import { FallbackTile } from '../kit/FallbackTile';
import { ChevronDownIcon, InfoIcon, SearchIcon } from '../kit/Icons';
import { browseDetailLine, BrowseCopy, orderGenresByCount, type BrowseDetailLine } from './browseDetail';
import { BigLetter, BrowseDetailStrip, createValueStore, focusRailAt, isRowEnd, LetterRail } from './BrowseStrip';
import {
  PlexSpinner,
  SkeletonGenreGrid,
  SkeletonGroup,
  SkeletonPosterGrid,
} from '../kit/Loading';
import { PosterCard } from '../kit/MediaCard';
import { OptionsSheet, type OptionItem } from '../kit/OptionsSheet';
import { formatCount, Vocabulary } from '../kit/vocabulary';
import { useReportScroll } from '../shellContext';
import {
  browseScopeKey,
  buildBrowseGridScrollKey,
  buildBrowseQueryKey,
  readBrowseSession,
  writeBrowseSession,
} from './browseSessionCache';

/** B3 genre counts for this session, per scope and section (one tiny request per genre). */
const genreCountCache = new Map<string, Record<string, number>>();
const GENRE_COUNT_PARALLEL = 4;
import {
  appendBrowsePage,
  applyFirstBrowsePage,
  availableSortOptions,
  barStateFromSaved,
  barStateFromSearchParams,
  barStateToSearchParams,
  BROWSE_PAGE_SIZE,
  BROWSE_VIEW_OPTIONS,
  EMPTY_BROWSE_PAGE_STATE,
  failBrowseLoadMore,
  formatBrowseCount,
  formatBrowsePosterDisplay,
  INITIAL_BROWSE_BAR_STATE,
  isInCollectionDetail,
  isInGenreResults,
  normalizeFirstCharacters,
  parseTmdbList,
  reduceBrowseBar,
  resolveGenreGroup,
  resolveLetterJump,
  sameTmdbList,
  sortChipLabel,
  supportsAz,
  supportsSort,
  toLibraryQuery,
  toSavedBrowseState,
  type BrowseBarState,
  type BrowsePageState,
  type BrowseView,
} from './browseState';

import { DiscoverGenrePage, useDiscoverGenreDirectory } from './DiscoverGenrePage';
import { TmdbSeeAllPage, useResolveTmdbTitle, useTmdbEnabled } from './TmdbGenre';
import { tmdbKindsFor, TMDB_ROWS, type TmdbSort } from '../../data/tmdbGenres';
import type { TmdbTitle } from '../../data/tmdbApi';
import type { DiscoverGenre } from '../../data/plexDiscoverApi';
import type { MediaAvailability } from '../../data/plexModels';
import { TitleActionsSheet } from '../kit/TitleActionsSheet';
import { ToastHost, useToastController } from '../kit/Toast';

/** Resolves the tile art key: Discover trending art for Discover-mapped genres, else server tag ID. */
export function browseGenreArtKey(group: GenreGroup): string | null {
  if (mapGenreTitleToDiscoverSlug(group.label) !== null) {
    return `discover:${group.slug}`;
  }
  const tagId = group.tagIds[0]?.trim();
  return tagId ? tagId : null;
}

interface BrowseScreenProps {
  server: SelectedServer;
  onOpen: (item: MediaItem) => void;
}

export function BrowseScreen(props: BrowseScreenProps) {
  const { sessionStore } = useAppServices();
  const scopeKey = browseScopeKey(props.server.id, sessionStore.getAuthToken());
  return <ScopedBrowseScreen key={scopeKey} {...props} scopeKey={scopeKey} />;
}

function ScopedBrowseScreen({ server, onOpen, scopeKey }: BrowseScreenProps & { scopeKey: string }) {
  const { catalog, sessionStore } = useAppServices();
  const directory = useDiscoverGenreDirectory();
  const location = useLocation();
  const [searchParams, setSearchParams] = useSearchParams();
  const scrollRef = useRef<HTMLDivElement | null>(null);
  const loadMoreSentinelRef = useRef<HTMLDivElement | null>(null);

  useReportScroll(scrollRef);

  const cachedOnMount = useMemo(() => readBrowseSession(scopeKey), [scopeKey]);

  const [sections, setSections] = useState<LibrarySection[] | null>(
    () => cachedOnMount?.sections ?? null,
  );
  const [sectionsLoading, setSectionsLoading] = useState<boolean>(
    () => cachedOnMount?.sections == null,
  );
  const [sectionsError, setSectionsError] = useState<string | null>(null);

  const [bar, setBar] = useState<BrowseBarState>(
    () => cachedOnMount?.bar ?? INITIAL_BROWSE_BAR_STATE,
  );
  const [genresBySection, setGenresBySection] = useState<
    Record<string, { groups: GenreGroup[]; rawCount: number }>
  >(() => cachedOnMount?.genresBySection ?? {});
  const [genresLoading, setGenresLoading] = useState(false);
  const [genresError, setGenresError] = useState<string | null>(null);

  const [collectionsBySection, setCollectionsBySection] = useState<
    Record<string, MediaItem[]>
  >(() => cachedOnMount?.collectionsBySection ?? {});
  const [collectionsLoading, setCollectionsLoading] = useState(false);
  const [collectionsError, setCollectionsError] = useState<string | null>(null);

  const [criticSupportBySection, setCriticSupportBySection] = useState<Record<string, boolean>>(
    () => cachedOnMount?.criticSupportBySection ?? {},
  );
  const [rememberedSectionByType, setRememberedSectionByType] = useState<Record<string, string>>(
    () => cachedOnMount?.rememberedSectionByType ?? {},
  );
  const [lastGenreBySection, setLastGenreBySection] = useState<Record<string, string>>(
    () => cachedOnMount?.lastGenreBySection ?? {},
  );
  const [lastCollectionBySection, setLastCollectionBySection] = useState<Record<string, string>>(
    () => cachedOnMount?.lastCollectionBySection ?? {},
  );

  const [page, setPage] = useState<BrowsePageState>(() =>
    cachedOnMount ? cachedOnMount.page : EMPTY_BROWSE_PAGE_STATE,
  );
  const [mutationVersion, setMutationVersion] = useState(0);

  useEffect(() => {
    return catalog.mutations.subscribe(() => {
      setMutationVersion((v) => v + 1);
    });
  }, [catalog.mutations]);

  const overlaidItems = useMemo(
    () => (page.items.length > 0 ? catalog.applyMutationOverlay(page.items) : page.items),
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [catalog, page.items, mutationVersion],
  );
  const [firstCharacters, setFirstCharacters] = useState<FirstCharacter[]>(
    () => cachedOnMount?.firstCharacters ?? [],
  );

  const [sortSheetOpen, setSortSheetOpen] = useState(false);
  const [librarySheetOpen, setLibrarySheetOpen] = useState(false);

  // B2: the strip and the rail follow focus through small stores, so a focus move never re-renders the grid.
  const lineStore = useMemo(() => createValueStore<BrowseDetailLine | null>(null), []);
  const positionStore = useMemo(() => createValueStore<number>(0), []);
  const [bigLetter, setBigLetter] = useState<{ label: string; nonce: number } | null>(null);
  const gridWrapRef = useRef<HTMLDivElement | null>(null);
  const [genreCounts, setGenreCounts] = useState<Record<string, Record<string, number>>>({});

  const [pendingFocusId, setPendingFocusId] = useState<string | null>(null);
  const pendingScrollTopRef = useRef<number | null>(cachedOnMount?.scrollTop ?? null);
  const scrollByGridKeyRef = useRef<Record<string, number>>({
    ...(cachedOnMount?.scrollByGridKey ?? {}),
  });
  const anchorKeyRef = useRef<string | null>(cachedOnMount?.anchorKey ?? null);
  const loadedQueryKeyRef = useRef<string | null>(cachedOnMount?.queryKey ?? null);
  const initializedRef = useRef<boolean>(false);
  const probedCriticRef = useRef<Set<string>>(
    new Set(Object.keys(cachedOnMount?.criticSupportBySection ?? {})),
  );

  const pageAbortRef = useRef<AbortController | null>(null);
  const loadMoreAbortRef = useRef<AbortController | null>(null);
  const azAbortRef = useRef<AbortController | null>(null);
  const pageGenRef = useRef(0);
  const azGenRef = useRef(0);
  const genresGenRef = useRef(0);
  const collectionsGenRef = useRef(0);

  const defaultSectionId = sections?.[0]?.id ?? null;
  const activeSection = useMemo(
    () => sections?.find((s) => s.id === bar.sectionId) ?? sections?.[0] ?? null,
    [sections, bar.sectionId],
  );
  const activeGenreSection = activeSection ? genresBySection[activeSection.id] ?? null : null;
  const activeGenreGroup = useMemo(
    () => (activeGenreSection ? resolveGenreGroup(activeGenreSection.groups, bar.genreSlug) : null),
    [activeGenreSection, bar.genreSlug],
  );
  const countKey = activeSection ? `${scopeKey}|${activeSection.id}` : null;
  const activeGenreCounts = countKey ? genreCounts[countKey] ?? null : null;
  const mergedGenres = useMemo(
    () => mergeBrowseGenres(
      orderGenresByCount(activeGenreSection?.groups ?? [], activeGenreCounts ?? {}),
      directory.genres ?? [],
    ),
    [activeGenreSection, activeGenreCounts, directory.genres],
  );
  const countedGenres = Boolean(activeGenreCounts && Object.keys(activeGenreCounts).length > 0);
  const discoverOnlyCount = mergedGenres.length - (activeGenreSection?.groups.length ?? 0);
  const openGenreGroup = activeGenreGroup ?? resolveGenreGroup(mergedGenres, bar.genreSlug);
  const discoverGenre = directory.genres?.find(({ group }) => group.slug === openGenreGroup?.slug);
  const tmdbEnabled = useTmdbEnabled();
  const tmdbKinds = useMemo(
    () => (openGenreGroup ? tmdbKindsFor(openGenreGroup.slug, activeSection?.type) : []),
    [activeSection?.type, openGenreGroup],
  );
  // Genres Plex Discover lacks (Biography, Sport, ...) get a TMDB-only genre page when TMDB is on.
  const tmdbOnlyGenre = useMemo<DiscoverGenre | null>(
    () => (!discoverGenre && tmdbEnabled && openGenreGroup && tmdbKinds.length > 0
      ? { slug: openGenreGroup.slug, title: openGenreGroup.label, group: openGenreGroup } : null),
    [discoverGenre, openGenreGroup, tmdbEnabled, tmdbKinds.length],
  );
  const pageGenre = discoverGenre ?? tmdbOnlyGenre;
  const catalogueGenre = bar.genreServer ? null : pageGenre;
  const tmdbList = useMemo(() => {
    const list = parseTmdbList(bar.tmdbList);
    return list && tmdbEnabled && tmdbKinds.includes(list.kind) ? list : null;
  }, [bar.tmdbList, tmdbEnabled, tmdbKinds]);
  const tileSectionId = activeSection?.id ?? 'discover';
  const waitingForDirectory = directory.genres === null && !directory.error;
  const waitingForTmdb = Boolean(!discoverGenre && !bar.genreServer && tmdbKinds.length > 0 && tmdbEnabled === null);
  const resolveTmdbTitle = useResolveTmdbTitle();
  const toast = useToastController();
  const activeCollections = activeSection ? collectionsBySection[activeSection.id] ?? null : null;
  const activeCollectionTitle = useMemo(() => {
    if (bar.collectionTitle) return bar.collectionTitle;
    if (bar.collectionKey && activeCollections) {
      return activeCollections.find((c) => c.ratingKey === bar.collectionKey)?.title ?? 'Collection';
    }
    return 'Collection';
  }, [bar.collectionTitle, bar.collectionKey, activeCollections]);
  const activeSupportsCritic = activeSection
    ? Boolean(criticSupportBySection[activeSection.id])
    : false;
  const sectionsOfActiveType = useMemo(() => {
    if (!sections || !activeSection) return [];
    const target = activeSection.type.toLowerCase();
    return sections.filter((s) => s.type.toLowerCase() === target);
  }, [sections, activeSection]);

  const { requestGenreArt, getGenreImageUrl } = useGenreRowArtwork(
    server,
    `browse-${activeSection?.id ?? ''}`,
  );

  useEffect(() => {
    document.title = 'Browse · Reelhouse';
  }, []);

  // Sync URL params cleanly whenever bar changes (after initial hydration).
  const syncUrlAndPrefs = useCallback(
    (nextBar: BrowseBarState, replace = true) => {
      const saved = toSavedBrowseState(nextBar);
      sessionStore.saveBrowseState(saved);
      const nextParams = barStateToSearchParams(nextBar, defaultSectionId);
      if (nextParams.toString() !== searchParams.toString()) {
        setSearchParams(nextParams, { replace });
      }
    },
    [defaultSectionId, searchParams, sessionStore, setSearchParams],
  );

  // Load sections once per server scope.
  const loadSections = useCallback(async () => {
    setSectionsLoading(true);
    setSectionsError(null);
    try {
      const list = await catalog.sections();
      list.sort((a, b) => {
        const aMovie = a.type.toLowerCase() === 'movie' ? 0 : 1;
        const bMovie = b.type.toLowerCase() === 'movie' ? 0 : 1;
        return aMovie - bMovie;
      });
      setSections(list);
      setSectionsLoading(false);
    } catch {
      setSectionsError(`${server.name} did not answer.`);
      setSectionsLoading(false);
    }
  }, [catalog, server.name]);

  useEffect(() => {
    if (sections === null) {
      void loadSections();
    }
  }, [sections, loadSections]);

  // Hydrate bar state once sections are available (URL > same-session cache > saved pref > default Genres).
  useEffect(() => {
    if (!sections && !sectionsError) return;
    const availableSections = sections ?? [];

    const fromUrl = barStateFromSearchParams(searchParams, availableSections);
    if (!initializedRef.current) {
      initializedRef.current = true;
      const cache = readBrowseSession(scopeKey);
      let resolved: BrowseBarState;
      if (fromUrl) {
        resolved = fromUrl;
      } else if (cache) {
        resolved = cache.bar;
      } else {
        const saved = sessionStore.getPreferences().browseState;
        resolved = saved
          ? barStateFromSaved(saved, availableSections)
          : { ...INITIAL_BROWSE_BAR_STATE, sectionId: availableSections[0]?.id ?? null };
      }

      setRememberedSectionByType((prev) => {
        const next = { ...prev };
        for (const sec of availableSections) {
          const k = sec.type.toLowerCase();
          if (!next[k]) next[k] = sec.id;
        }
        const active = availableSections.find((s) => s.id === resolved.sectionId);
        if (active) next[active.type.toLowerCase()] = active.id;
        return next;
      });

      setBar(resolved);
      if (cache) {
        const sameBar =
          cache.bar.sectionId === resolved.sectionId &&
          cache.bar.view === resolved.view &&
          cache.bar.sort === resolved.sort &&
          cache.bar.genreSlug === resolved.genreSlug &&
          cache.bar.genreUnwatched === resolved.genreUnwatched &&
          Boolean(cache.bar.genreServer) === Boolean(resolved.genreServer) &&
          cache.bar.collectionKey === resolved.collectionKey;
        if (!sameBar) {
          const fallbackKey = buildBrowseGridScrollKey(resolved, 0);
          pendingScrollTopRef.current = scrollByGridKeyRef.current[fallbackKey] ?? 0;
          anchorKeyRef.current = null;
        }
      }
      if (!fromUrl) {
        const params = barStateToSearchParams(resolved, availableSections[0]?.id ?? null);
        if (params.toString() !== searchParams.toString()) {
          setSearchParams(params, { replace: true });
        }
      }
      return;
    }

    // Handle external URL changes (e.g. Back from Genre results via backNavigation.ts or Home/Search link).
    const urlBar = fromUrl ?? {
      ...INITIAL_BROWSE_BAR_STATE,
      sectionId: availableSections[0]?.id ?? null,
    };
    const same =
      urlBar.sectionId === bar.sectionId &&
      urlBar.view === bar.view &&
      urlBar.sort === bar.sort &&
      urlBar.genreSlug === bar.genreSlug &&
      urlBar.genreUnwatched === bar.genreUnwatched &&
      Boolean(urlBar.genreServer) === Boolean(bar.genreServer) &&
      sameTmdbList(urlBar, bar) &&
      urlBar.collectionKey === bar.collectionKey;

    if (!same) {
      if (scrollRef.current) {
        scrollByGridKeyRef.current[buildBrowseGridScrollKey(bar, page.windowOffset)] =
          scrollRef.current.scrollTop;
      }
      if (bar.genreSlug && !urlBar.genreSlug) {
        setPendingFocusId(`browse-genre-${tileSectionId}-${bar.genreSlug}`);
        const genresKey = buildBrowseGridScrollKey(urlBar, 0);
        pendingScrollTopRef.current = scrollByGridKeyRef.current[genresKey] ?? 0;
      } else if (bar.genreSlug && bar.genreServer && !urlBar.genreServer && urlBar.genreSlug) {
        setPendingFocusId('browse-on-server');
        pendingScrollTopRef.current = scrollByGridKeyRef.current[buildBrowseGridScrollKey(urlBar, 0)] ?? 0;
      } else if (bar.collectionKey && !urlBar.collectionKey && bar.sectionId) {
        setPendingFocusId(`browse-collection-${bar.sectionId}-${bar.collectionKey}`);
        const colsKey = buildBrowseGridScrollKey(urlBar, 0);
        pendingScrollTopRef.current = scrollByGridKeyRef.current[colsKey] ?? 0;
      }
      setBar(urlBar);
      sessionStore.saveBrowseState(toSavedBrowseState(urlBar));
    }
    // Only react to location.search / sections arrival.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [sections, sectionsError, location.search]);

  // Probe whether the active section has critic ratings once per section.
  useEffect(() => {
    if (!activeSection) return;
    const secId = activeSection.id;
    if (probedCriticRef.current.has(secId)) return;
    probedCriticRef.current.add(secId);

    const controller = new AbortController();
    void catalog
      .fetchLibraryPage(secId, { sort: 'rating:desc' }, 0, 1, controller.signal)
      .then((res) => {
        if (controller.signal.aborted) return;
        const supported = res.items.some((item) => item.rating !== undefined && item.rating !== null);
        setCriticSupportBySection((prev) => ({ ...prev, [secId]: supported }));
        setBar((prev) =>
          prev.sectionId === secId
            ? reduceBrowseBar(prev, { kind: 'applyCapabilities', supportsCriticRating: supported })
            : prev,
        );
      })
      .catch(() => {
        // Leave critic sort hidden when probe fails.
      });
    return () => controller.abort();
  }, [activeSection, catalog]);

  // Load merged genres for active section when needed.
  const loadGenres = useCallback(
    async (secId: string, force = false) => {
      if (!force && genresBySection[secId]) return;
      const gen = ++genresGenRef.current;
      setGenresLoading(true);
      setGenresError(null);
      try {
        const groups = await catalog.genreGroups(secId);
        if (genresGenRef.current !== gen) return;
        setGenresBySection((prev) => ({
          ...prev,
          [secId]: { groups, rawCount: groups.length },
        }));
        setGenresLoading(false);
      } catch {
        if (genresGenRef.current !== gen) return;
        setGenresError(`${server.name} did not answer.`);
        setGenresLoading(false);
      }
    },
    [catalog, genresBySection, server.name],
  );

  // B3: count titles per server genre so the grid can order by it. The grid waits for the counts
  // (tiles never reorder under focus); a failed count leaves that genre uncounted.
  useEffect(() => {
    if (!countKey || !activeSection || !activeGenreSection || genreCounts[countKey]) return;
    const cached = genreCountCache.get(countKey);
    if (cached) {
      setGenreCounts((prev) => ({ ...prev, [countKey]: cached }));
      return;
    }
    const controller = new AbortController();
    const groups = activeGenreSection.groups.filter((g) => g.tagIds.length > 0);
    const counts: Record<string, number> = {};
    let next = 0;
    const worker = async () => {
      while (next < groups.length && !controller.signal.aborted) {
        const group = groups[next++]!;
        try {
          const page = await catalog.fetchLibraryPage(activeSection.id, { genreIds: group.tagIds }, 0, 1, controller.signal);
          if (page.totalSize !== null) counts[group.slug] = page.totalSize;
        } catch {
          // Uncounted genres are listed after the counted ones.
        }
      }
    };
    void Promise.all(Array.from({ length: GENRE_COUNT_PARALLEL }, worker)).then(() => {
      if (controller.signal.aborted) return;
      genreCountCache.set(countKey, counts);
      setGenreCounts((prev) => ({ ...prev, [countKey]: counts }));
    });
    return () => controller.abort();
  }, [activeGenreSection, activeSection, catalog, countKey, genreCounts]);

  // Load collections for active section when needed.
  const loadCollections = useCallback(
    async (secId: string, force = false) => {
      if (!force && collectionsBySection[secId]) return;
      const gen = ++collectionsGenRef.current;
      setCollectionsLoading(true);
      setCollectionsError(null);
      try {
        const list = await catalog.fetchCollections(secId);
        if (collectionsGenRef.current !== gen) return;
        setCollectionsBySection((prev) => ({ ...prev, [secId]: list }));
        setCollectionsLoading(false);
      } catch {
        if (collectionsGenRef.current !== gen) return;
        setCollectionsError(`${server.name} did not answer.`);
        setCollectionsLoading(false);
      }
    },
    [catalog, collectionsBySection, server.name],
  );

  // Fetch firstCharacters when A-Z is supported.
  const loadFirstCharacters = useCallback(
    async (secId: string, barState: BrowseBarState, tagIds: readonly string[]) => {
      azAbortRef.current?.abort();
      const controller = new AbortController();
      azAbortRef.current = controller;
      const gen = ++azGenRef.current;
      try {
        const buckets = await catalog.fetchFirstCharacters(
          secId,
          toLibraryQuery(barState, tagIds),
          controller.signal,
        );
        if (azGenRef.current !== gen || controller.signal.aborted) return;
        setFirstCharacters(normalizeFirstCharacters(buckets));
      } catch {
        if (azGenRef.current !== gen || controller.signal.aborted) return;
        setFirstCharacters([]);
      }
    },
    [catalog],
  );

  // Fetch a library or collection page (initial or A-Z jump).
  const loadGridPage = useCallback(
    async (
      secId: string,
      barState: BrowseBarState,
      tagIds: readonly string[],
      offset: number,
      activeLetter: string | null,
      targetLocalIndex: number | null,
      takeFocus = true,
    ) => {
      pageAbortRef.current?.abort();
      loadMoreAbortRef.current?.abort();
      const controller = new AbortController();
      pageAbortRef.current = controller;
      const gen = ++pageGenRef.current;

      const queryKey = buildBrowseQueryKey(barState, tagIds);
      loadedQueryKeyRef.current = queryKey;
      pendingScrollTopRef.current = null;

      setPage((prev) => ({
        ...EMPTY_BROWSE_PAGE_STATE,
        initialLoading: true,
        windowOffset: offset,
        totalSize: offset > 0 ? prev.totalSize : null,
        activeLetter,
      }));

      if (supportsAz(barState) && offset === 0) {
        void loadFirstCharacters(secId, barState, tagIds);
      } else if (!supportsAz(barState)) {
        setFirstCharacters([]);
      }

      try {
        const fetched = isInCollectionDetail(barState)
          ? await catalog.fetchCollectionPage(
              barState.collectionKey!,
              offset,
              BROWSE_PAGE_SIZE,
              controller.signal,
            )
          : await catalog.fetchLibraryPage(
              secId,
              toLibraryQuery(barState, tagIds),
              offset,
              BROWSE_PAGE_SIZE,
              controller.signal,
            );
        if (pageGenRef.current !== gen || controller.signal.aborted) return;
        const nextPage = applyFirstBrowsePage(fetched, offset, activeLetter);
        setPage(nextPage);

        if (takeFocus && targetLocalIndex !== null && nextPage.items.length > 0) {
          const clamped = Math.min(nextPage.items.length - 1, Math.max(0, targetLocalIndex));
          const targetItem = nextPage.items[clamped];
          if (targetItem) {
            anchorKeyRef.current = targetItem.ratingKey;
            setPendingFocusId(`browse-poster-${targetItem.ratingKey}`);
          }
        }
      } catch {
        if (pageGenRef.current !== gen || controller.signal.aborted) return;
        setPage({
          ...EMPTY_BROWSE_PAGE_STATE,
          initialLoading: false,
          initialError: `${server.name} did not answer. Your filters are kept.`,
        });
      }
    },
    [catalog, loadFirstCharacters, server.name],
  );

  // Trigger data loads whenever active bar / section / resolved genre changes.
  useEffect(() => {
    if (!activeSection || !initializedRef.current) return;
    const secId = activeSection.id;

    if (isInGenreResults(bar)) {
      if (!activeGenreSection) {
        void loadGenres(secId, false);
        return;
      }
      const resolved = resolveGenreGroup(activeGenreSection.groups, bar.genreSlug);
      if (resolved && resolved.slug !== bar.genreSlug) {
        const normalized: BrowseBarState = { ...bar, genreSlug: resolved.slug };
        setBar(normalized);
        syncUrlAndPrefs(normalized, true);
        return;
      }
      if (catalogueGenre || waitingForDirectory || waitingForTmdb) return;
      const tagIds = resolved?.tagIds ?? (bar.genreSlug ? [bar.genreSlug] : []);
      const qKey = buildBrowseQueryKey(bar, tagIds);
      if (loadedQueryKeyRef.current === qKey && !page.initialLoading && page.items.length > 0) {
        return;
      }
      void loadGridPage(secId, bar, tagIds, 0, null, null);
      return;
    }

    if (isInCollectionDetail(bar)) {
      if (!activeCollections) {
        void loadCollections(secId, false);
      }
      const qKey = buildBrowseQueryKey(bar);
      if (loadedQueryKeyRef.current === qKey && !page.initialLoading && page.items.length > 0) {
        return;
      }
      void loadGridPage(secId, bar, [], 0, null, null);
      return;
    }

    if (bar.view === 'genres') {
      void loadGenres(secId, false);
      return;
    }

    if (bar.view === 'collections') {
      void loadCollections(secId, false);
      return;
    }

    // All or Unwatched library grid
    const qKey = buildBrowseQueryKey(bar);
    if (loadedQueryKeyRef.current === qKey && !page.initialLoading && page.items.length > 0) {
      return;
    }
    void loadGridPage(secId, bar, [], 0, null, null);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [
    activeSection?.id,
    bar.view,
    bar.sort,
    bar.genreSlug,
    bar.genreUnwatched,
    bar.collectionKey,
    activeGenreSection,
    catalogueGenre,
    waitingForDirectory,
    waitingForTmdb,
  ]);

  // Load next page (mid-page failure retains already-loaded cards).
  const loadNextPage = useCallback(
    async (fromRetry = false) => {
      if (!activeSection) return;
      if (page.initialLoading || page.loadingMore || page.nextOffset === null) return;

      const nextOffset = page.nextOffset;
      const previousSize = page.items.length;
      const seenKeys = new Set(page.items.map((item) => item.ratingKey));
      const gen = pageGenRef.current;

      loadMoreAbortRef.current?.abort();
      const controller = new AbortController();
      loadMoreAbortRef.current = controller;

      setPage((prev) => ({ ...prev, loadingMore: true, loadMoreError: null }));

      try {
        const fetched = isInCollectionDetail(bar)
          ? await catalog.fetchCollectionPage(
              bar.collectionKey!,
              nextOffset,
              BROWSE_PAGE_SIZE,
              controller.signal,
              seenKeys,
            )
          : await catalog.fetchLibraryPage(
              activeSection.id,
              toLibraryQuery(bar, activeGenreGroup?.tagIds ?? []),
              nextOffset,
              BROWSE_PAGE_SIZE,
              controller.signal,
              seenKeys,
            );
        if (pageGenRef.current !== gen || controller.signal.aborted) return;
        const appended = appendBrowsePage(page, fetched);
        setPage(appended);
        if (fromRetry && appended.items.length > previousSize) {
          const firstNew = appended.items[previousSize];
          if (firstNew) {
            anchorKeyRef.current = firstNew.ratingKey;
            setPendingFocusId(`browse-poster-${firstNew.ratingKey}`);
          }
        }
      } catch {
        if (pageGenRef.current !== gen || controller.signal.aborted) return;
        setPage((prev) => failBrowseLoadMore(prev, "Couldn't load more"));
        if (fromRetry) {
          setPendingFocusId('browse-load-more-retry');
        }
      }
    },
    [activeSection, activeGenreGroup, bar, catalog, page],
  );

  // Observe sentinel at bottom of poster grid to trigger next-page append.
  useEffect(() => {
    const sentinel = loadMoreSentinelRef.current;
    const root = scrollRef.current;
    if (!sentinel || !root || page.nextOffset === null || page.loadingMore || page.loadMoreError) {
      return;
    }
    if (typeof IntersectionObserver === 'undefined') return;
    const observer = new IntersectionObserver(
      (entries) => {
        if (entries.some((e) => e.isIntersecting)) {
          void loadNextPage();
        }
      },
      { root, rootMargin: '360px' },
    );
    observer.observe(sentinel);
    return () => observer.disconnect();
  }, [page.nextOffset, page.loadingMore, page.loadMoreError, page.items.length, loadNextPage]);

  // Persist same-session snapshot continuously so Back from /detail/:key restores exact pages & scroll.
  useEffect(() => {
    if (!initializedRef.current || !activeSection) return;
    const qKey = buildBrowseQueryKey(bar, activeGenreGroup?.tagIds ?? []);
    const gridScrollKey = buildBrowseGridScrollKey(bar, page.windowOffset);
    const currentScrollTop = scrollRef.current?.scrollTop ?? 0;
    scrollByGridKeyRef.current[gridScrollKey] = currentScrollTop;
    writeBrowseSession({
      scopeKey,
      bar,
      queryKey: qKey,
      page,
      firstCharacters,
      scrollTop: currentScrollTop,
      scrollByGridKey: { ...scrollByGridKeyRef.current },
      anchorKey: anchorKeyRef.current,
      lastGenreBySection,
      lastCollectionBySection,
      rememberedSectionByType,
      criticSupportBySection,
      sections,
      genresBySection,
      collectionsBySection,
    });
  }, [
    scopeKey,
    activeSection,
    activeGenreGroup,
    bar,
    page,
    firstCharacters,
    lastGenreBySection,
    lastCollectionBySection,
    rememberedSectionByType,
    criticSupportBySection,
    sections,
    genresBySection,
    collectionsBySection,
  ]);

  // Track scroll position in same-session snapshot.
  useEffect(() => {
    const el = scrollRef.current;
    if (!el) return;
    const onScroll = () => {
      const snap = readBrowseSession(scopeKey);
      if (snap) {
        const gridScrollKey = buildBrowseGridScrollKey(snap.bar, snap.page.windowOffset);
        scrollByGridKeyRef.current[gridScrollKey] = el.scrollTop;
        writeBrowseSession({
          ...snap,
          scrollTop: el.scrollTop,
          scrollByGridKey: { ...scrollByGridKeyRef.current },
        });
      }
    };
    el.addEventListener('scroll', onScroll, { passive: true });
    return () => el.removeEventListener('scroll', onScroll);
  }, [scopeKey]);

  // Restore saved scrollTop on mount from same-session Back or sub-view exit.
  useLayoutEffect(() => {
    if (pendingScrollTopRef.current !== null && scrollRef.current && !page.initialLoading) {
      scrollRef.current.scrollTop = pendingScrollTopRef.current;
      pendingScrollTopRef.current = null;
    }
  }, [page.initialLoading, bar.view, bar.genreSlug, bar.genreServer, bar.collectionKey]);

  // Escape / Back inside collection detail exits back to Collections list.
  const exitCollection = useCallback(() => {
    if (!activeSection) return;
    const restoreKey = bar.collectionKey ?? lastCollectionBySection[activeSection.id] ?? null;
    const nextBar = reduceBrowseBar(bar, { kind: 'exitCollection' });
    if (restoreKey) {
      setPendingFocusId(`browse-collection-${activeSection.id}-${restoreKey}`);
    }
    const colsScrollKey = buildBrowseGridScrollKey(nextBar, 0);
    pendingScrollTopRef.current = scrollByGridKeyRef.current[colsScrollKey] ?? 0;
    setBar(nextBar);
    syncUrlAndPrefs(nextBar, true);
  }, [activeSection, bar, lastCollectionBySection, syncUrlAndPrefs]);

  const exitServerGenre = useCallback(() => {
    setPendingFocusId('browse-on-server');
    const nextBar: BrowseBarState = { ...bar, genreServer: false };
    pendingScrollTopRef.current = scrollByGridKeyRef.current[buildBrowseGridScrollKey(nextBar, 0)] ?? 0;
    setBar(nextBar);
    syncUrlAndPrefs(nextBar, true);
  }, [bar, syncUrlAndPrefs]);

  const serverGenreDrillIn = Boolean(bar.genreSlug && bar.genreServer && pageGenre);

  useEffect(() => {
    if (!isInCollectionDetail(bar) && !serverGenreDrillIn) return;
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key !== 'Escape' && event.key !== 'Backspace' && event.key !== 'BrowserBack') {
        return;
      }
      if (document.querySelector('[data-focus-modal="true"]') || isTopTabsFocused()) return;
      event.preventDefault();
      event.stopImmediatePropagation();
      if (serverGenreDrillIn) exitServerGenre();
      else exitCollection();
    };
    window.addEventListener('keydown', onKeyDown, true);
    return () => window.removeEventListener('keydown', onKeyDown, true);
  }, [bar, exitCollection, exitServerGenre, serverGenreDrillIn]);

  // A new view starts with an empty detail line.
  useEffect(() => {
    lineStore.set(null);
    positionStore.set(0);
  }, [bar.sectionId, bar.view, bar.sort, bar.genreSlug, bar.genreUnwatched, bar.collectionKey, lineStore, positionStore]);

  // Abort pending requests on unmount.
  useEffect(() => {
    return () => {
      pageAbortRef.current?.abort();
      loadMoreAbortRef.current?.abort();
      azAbortRef.current?.abort();
    };
  }, []);

  const focusPreservingScroll = useCallback((el: HTMLElement | null): boolean => {
    if (!el) return false;
    const container = scrollRef.current;
    if (!container) return focusElement(el, { scroll: false });
    const cRect = container.getBoundingClientRect();
    const eRect = el.getBoundingClientRect();
    const fullyVisible = eRect.top >= cRect.top && eRect.bottom <= cRect.bottom;
    return focusElement(el, { scroll: !fullyVisible, instant: true });
  }, []);

  // Focus restoration after transitions, A-Z jump, Back from detail, or Back from genre/collection.
  useLayoutEffect(() => {
    if (sortSheetOpen || librarySheetOpen) return;
    if (isTopTabsFocused()) return;

    if (pendingFocusId) {
      const target = document.querySelector<HTMLElement>(
        `[data-focus-id="${CSS.escape(pendingFocusId)}"]`,
      );
      if (target) {
        setPendingFocusId(null);
        focusPreservingScroll(target);
        return;
      }
    }

    if (hasActiveContentFocus()) return;

    if (catalogueGenre) {
      if (!restoreRouteFocus(location.pathname + location.search)) {
        // Wait for a saved shelf card to mount when returning from its title page.
        if (!anchorKeyRef.current) focusElement(getFirstContentFocusable(), { scroll: false });
      }
      return;
    }

    if (sectionsError && mergedGenres.length === 0) {
      focusElement(document.querySelector<HTMLElement>('[data-focus-id="browse-retry"]'), {
        scroll: false,
      });
      return;
    }

    if (page.initialError || (genresError && mergedGenres.length === 0) || collectionsError) {
      focusElement(document.querySelector<HTMLElement>('[data-focus-id="browse-retry"]'), {
        scroll: false,
      });
      return;
    }

    if (isInGenreResults(bar) || isInCollectionDetail(bar) || bar.view === 'all' || bar.view === 'unwatched') {
      if (!page.initialLoading && page.items.length > 0) {
        if (anchorKeyRef.current) {
          const anchor = document.querySelector<HTMLElement>(
            `[data-focus-id="${CSS.escape(`browse-poster-${anchorKeyRef.current}`)}"]`,
          );
          if (anchor && focusPreservingScroll(anchor)) return;
        }
        const routeKey = location.pathname + location.search;
        if (restoreRouteFocus(routeKey)) return;
        const first =
          document.querySelector<HTMLElement>(
            `[data-focus-id="${CSS.escape(`browse-poster-${page.items[0]!.ratingKey}`)}"]`,
          ) ?? getFirstContentFocusable();
        focusElement(first, { scroll: false });
      } else if (!page.initialLoading && page.items.length === 0) {
        focusElement(document.querySelector<HTMLElement>('[data-focus-id="browse-clear-filters"]'), {
          scroll: false,
        });
      }
      return;
    }

    if (bar.view === 'collections' && activeSection && activeCollections && activeCollections.length > 0) {
      const lastCol = lastCollectionBySection[activeSection.id];
      if (lastCol) {
        const card = document.querySelector<HTMLElement>(
          `[data-focus-id="${CSS.escape(`browse-collection-${activeSection.id}-${lastCol}`)}"]`,
        );
        if (card && focusPreservingScroll(card)) return;
      }
      focusElement(getFirstContentFocusable(), { scroll: false });
      return;
    }

    if (bar.view === 'genres' && mergedGenres.length > 0) {
      const lastSlug = lastGenreBySection[tileSectionId];
      if (lastSlug) {
        const tile = document.querySelector<HTMLElement>(
          `[data-focus-id="${CSS.escape(`browse-genre-${tileSectionId}-${lastSlug}`)}"]`,
        );
        if (tile && focusPreservingScroll(tile)) return;
      }
      const keys = browseRouteFocusKeys(
        location.pathname,
        location.search,
        activeSection?.id ?? null,
        defaultSectionId,
      );
      if (restoreFirstMatchingRouteFocus(keys)) return;
      focusElement(getFirstContentFocusable(), { scroll: false });
    }
  }, [
    location.pathname,
    location.search,
    sortSheetOpen,
    librarySheetOpen,
    pendingFocusId,
    sectionsError,
    genresError,
    collectionsError,
    page.initialLoading,
    page.initialError,
    page.loadMoreError,
    page.items,
    bar,
    activeSection,
    catalogueGenre,
    mergedGenres,
    tileSectionId,
    activeCollections,
    defaultSectionId,
    lastGenreBySection,
    lastCollectionBySection,
    focusPreservingScroll,
  ]);

  // --- User actions ---

  const updateBar = (
    nextBar: BrowseBarState,
    pushHistory = false,
    restoreSavedScroll = false,
  ) => {
    if (scrollRef.current) {
      scrollByGridKeyRef.current[buildBrowseGridScrollKey(bar, page.windowOffset)] =
        scrollRef.current.scrollTop;
    }
    loadedQueryKeyRef.current = null;
    anchorKeyRef.current = null;
    if (restoreSavedScroll) {
      const targetKey = buildBrowseGridScrollKey(nextBar, 0);
      pendingScrollTopRef.current = scrollByGridKeyRef.current[targetKey] ?? 0;
    } else if (scrollRef.current) {
      scrollRef.current.scrollTop = 0;
    }
    setBar(nextBar);
    syncUrlAndPrefs(nextBar, !pushHistory);
  };

  const handleSelectType = (type: string) => {
    if (!sections) return;
    const matching = sections.filter((s) => s.type.toLowerCase() === type.toLowerCase());
    const remembered = rememberedSectionByType[type.toLowerCase()];
    const target = matching.find((s) => s.id === remembered) ?? matching[0];
    if (!target) return;
    setRememberedSectionByType((prev) => ({ ...prev, [type.toLowerCase()]: target.id }));
    const nextBar = reduceBrowseBar(bar, {
      kind: 'selectType',
      type,
      sections,
      rememberedByType: rememberedSectionByType,
      supportsCriticRating: Boolean(criticSupportBySection[target.id]),
    });
    updateBar(nextBar, false);
  };

  const handleSelectSection = (sectionId: string) => {
    const target = sections?.find((s) => s.id === sectionId);
    if (!target) return;
    setRememberedSectionByType((prev) => ({ ...prev, [target.type.toLowerCase()]: target.id }));
    const nextBar = reduceBrowseBar(bar, {
      kind: 'selectSection',
      sectionId,
      supportsCriticRating: Boolean(criticSupportBySection[sectionId]),
    });
    updateBar(nextBar, false);
  };

  const handleSelectView = (view: BrowseView) => {
    const nextBar = reduceBrowseBar(bar, { kind: 'selectView', view });
    updateBar(nextBar, false);
  };

  const handleSelectSort = (sort: LibrarySort) => {
    const nextBar = reduceBrowseBar(bar, {
      kind: 'selectSort',
      sort,
      supportsCriticRating: activeSupportsCritic,
    });
    updateBar(nextBar, false);
  };

  const handleOpenGenre = (group: GenreGroup) => {
    const tileId = `browse-genre-${tileSectionId}-${group.slug}`;
    const keys = browseRouteFocusKeys(location.pathname, location.search, activeSection?.id ?? null, defaultSectionId);
    for (const key of keys) rememberRouteFocus(key, tileId);
    setLastGenreBySection((prev) => ({ ...prev, [tileSectionId]: group.slug }));
    const nextBar = reduceBrowseBar(bar, {
      kind: 'openGenre',
      genreSlug: group.slug,
      sectionId: activeSection?.id,
    });
    updateBar({ ...nextBar, genreServer: false }, true);
  };

  const handleExitGenre = () => {
    const restoreSlug = openGenreGroup?.slug ?? bar.genreSlug ?? lastGenreBySection[tileSectionId];
    if (restoreSlug) setPendingFocusId(`browse-genre-${tileSectionId}-${restoreSlug}`);
    const nextBar = reduceBrowseBar(bar, { kind: 'exitGenre' });
    updateBar({ ...nextBar, genreServer: false }, false, true);
  };

  const handleToggleGenreUnwatched = () => {
    const nextBar = reduceBrowseBar(bar, { kind: 'toggleGenreUnwatched' });
    updateBar(nextBar, false);
  };

  const handleOpenCollection = (col: MediaItem) => {
    if (!activeSection) return;
    setLastCollectionBySection((prev) => ({ ...prev, [activeSection.id]: col.ratingKey }));
    const nextBar = reduceBrowseBar(bar, {
      kind: 'openCollection',
      collectionKey: col.ratingKey,
      collectionTitle: col.title,
    });
    updateBar(nextBar, true);
  };

  const handleClearFilters = () => {
    const nextBar = reduceBrowseBar(bar, { kind: 'clearFilters' });
    updateBar(nextBar, false);
  };

  /**
   * Letter jump from the rail. [takeFocus] false (focus rested on a letter) cuts the grid there and
   * keeps focus on the rail; true (Left or OK) also focuses the first title of that letter.
   */
  const handleJumpToLetter = (bucket: FirstCharacter, takeFocus: boolean) => {
    if (!activeSection || !supportsAz(bar)) return;
    if (!takeFocus) setBigLetter((prev) => ({ label: bucket.label, nonce: (prev?.nonce ?? 0) + 1 }));
    const jump = resolveLetterJump(page.windowOffset, page.items.length, bucket.offset);
    if (jump.kind === 'alreadyLoaded') {
      const target = page.items[jump.localIndex];
      setPage((prev) => ({ ...prev, activeLetter: bucket.label }));
      if (target) {
        const focusId = `browse-poster-${target.ratingKey}`;
        const el = document.querySelector<HTMLElement>(`[data-focus-id="${CSS.escape(focusId)}"]`);
        if (takeFocus) {
          anchorKeyRef.current = target.ratingKey;
          setPendingFocusId(focusId);
          if (el) {
            el.scrollIntoView({ block: 'center', behavior: 'auto' });
            focusElement(el, { scroll: false });
          }
        } else {
          el?.scrollIntoView({ block: 'center', behavior: 'auto' });
        }
      }
      return;
    }

    if (scrollRef.current) scrollRef.current.scrollTop = 0;
    void loadGridPage(
      activeSection.id,
      bar,
      activeGenreGroup?.tagIds ?? [],
      jump.fetchOffset,
      bucket.label,
      jump.targetLocalIndex,
      takeFocus,
    );
  };

  const handleBackToStart = () => {
    if (!activeSection || page.windowOffset === 0) return;
    if (scrollRef.current) scrollRef.current.scrollTop = 0;
    void loadGridPage(
      activeSection.id,
      bar,
      activeGenreGroup?.tagIds ?? [],
      0,
      null,
      0,
    );
  };

  const handleOpenTmdb = (title: TmdbTitle, availability: MediaAvailability, focusId: string) => {
    void resolveTmdbTitle(title, availability).then((item) => {
      if (item === 'busy') return;
      if (item) handleOpenItem(item, focusId);
      else toast.show(Vocabulary.TMDB_OPEN_FAILED);
    });
  };

  // Options key / context menu on any title opens the shared title sheet (R5-HOLD).
  const [titleSheet, setTitleSheet] = useState<{ item: MediaItem; focusId: string } | null>(null);
  const showTitleSheet = (item: MediaItem, focusId = `browse-poster-${item.ratingKey}`) => {
    anchorKeyRef.current = item.ratingKey;
    setTitleSheet({ item, focusId });
  };
  const handleTmdbOptions = (title: TmdbTitle, availability: MediaAvailability, focusId: string) => {
    void resolveTmdbTitle(title, availability).then((item) => {
      if (item === 'busy') return;
      if (item) showTitleSheet(item, focusId);
      else toast.show(Vocabulary.TMDB_OPEN_FAILED);
    });
  };

  const handleTmdbSort = (sort: TmdbSort) => updateBar({ ...bar, tmdbSort: sort }, false);
  const handleTmdbBack = () => updateBar({ ...bar, tmdbList: null, tmdbSort: null }, false, true);

  const handleOpenItem = (item: MediaItem, focusId = `browse-poster-${item.ratingKey}`) => {
    anchorKeyRef.current = item.ratingKey;
    const routeKey = location.pathname + location.search;
    rememberRouteFocus(routeKey, focusId);
    const snap = readBrowseSession(scopeKey);
    if (snap) {
      writeBrowseSession({
        ...snap,
        anchorKey: item.ratingKey,
        scrollTop: scrollRef.current?.scrollTop ?? snap.scrollTop,
      });
    }
    onOpen(item);
  };

  // Derived UI labels
  const typeSegments: SegmentOption[] = useMemo(() => {
    if (!sections) return [];
    const opts: SegmentOption[] = [];
    if (sections.some((s) => s.type.toLowerCase() === 'movie')) {
      opts.push({ id: 'movie', label: 'Movies' });
    }
    if (sections.some((s) => s.type.toLowerCase() === 'show')) {
      opts.push({ id: 'show', label: 'TV Shows' });
    }
    return opts;
  }, [sections]);

  const sortOptions: OptionItem[] = useMemo(
    () =>
      availableSortOptions(activeSupportsCritic).map((opt) => ({
        id: opt.sort,
        label: opt.label,
        sublabel: opt.sublabel,
        applied: bar.sort === opt.sort,
        onClick: () => {
          setSortSheetOpen(false);
          handleSelectSort(opt.sort);
        },
      })),
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [activeSupportsCritic, bar.sort],
  );

  const libraryOptions: OptionItem[] = useMemo(
    () =>
      sectionsOfActiveType.map((sec) => ({
        id: sec.id,
        label: sec.title,
        applied: sec.id === activeSection?.id,
        onClick: () => {
          setLibrarySheetOpen(false);
          handleSelectSection(sec.id);
        },
      })),
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [sectionsOfActiveType, activeSection?.id],
  );

  const showRail = supportsAz(bar) && firstCharacters.length > 0;
  const sortSheetTitle =
    activeSection?.type.toLowerCase() === 'show' ? 'Sort shows by' : 'Sort movies by';

  const countText = useMemo(() => {
    if (!activeSection) return null;
    if (isInGenreResults(bar)) {
      return formatBrowseCount(page.totalSize, activeSection.type, bar.genreUnwatched);
    }
    if (isInCollectionDetail(bar)) {
      return formatBrowseCount(page.totalSize, activeSection.type, false);
    }
    if (bar.view === 'genres') {
      return activeGenreSection
        ? [
          BrowseCopy.genresHeader(mergedGenres.length, countedGenres),
          BrowseCopy.discoverExtra(discoverOnlyCount),
        ].filter(Boolean).join('   ')
        : null;
    }
    if (bar.view === 'collections') {
      return activeCollections
        ? formatCount(activeCollections.length, 'collection', 'collections')
        : null;
    }
    return formatBrowseCount(page.totalSize, activeSection.type, bar.view === 'unwatched');
  }, [activeSection, activeGenreSection, activeCollections, bar, mergedGenres, countedGenres, discoverOnlyCount, page.totalSize]);

  // Right at the last column enters the letter rail (title-sorted grids) or stays put; Up from the
  // first row goes to Sort. Column-agnostic: a cell is at the edge when nothing follows it on its row.
  useEffect(() => {
    const wrap = gridWrapRef.current;
    if (!wrap) return;
    const onDirection = (event: Event) => {
      const dir = (event as CustomEvent<{ direction: string }>).detail.direction;
      const cell = (event.target as HTMLElement | null)?.closest<HTMLElement>('.browse-poster-cell');
      if (!cell) return;
      const top = cell.getBoundingClientRect().top;
      if (dir === 'right') {
        if (!isRowEnd(cell)) return;
        event.preventDefault();
        if (showRail) focusRailAt(firstCharacters, page.windowOffset + Number(cell.dataset.index ?? 0));
      } else if (dir === 'up' && page.windowOffset === 0) {
        const first = cell.parentElement?.firstElementChild as HTMLElement | null;
        if (!first || Math.abs(first.getBoundingClientRect().top - top) >= 2) return;
        const sort = document.querySelector<HTMLElement>('[data-focus-id="browse-sort-btn"]');
        if (sort && focusElement(sort, { scroll: false })) event.preventDefault();
      }
    };
    wrap.addEventListener('reelhouse:direction', onDirection);
    return () => wrap.removeEventListener('reelhouse:direction', onDirection);
  });

  const onFocusPoster = (item: MediaItem, idx: number) => {
    anchorKeyRef.current = item.ratingKey;
    lineStore.set(browseDetailLine(item));
    positionStore.set(page.windowOffset + idx);
  };

  const renderPosterGrid = (sectionLabel: string, hasFilters: boolean) => {
    if (page.initialError) {
      return (
        <BrowseMessage
          heading={`Could not load ${sectionLabel}`}
          body={page.initialError}
          actionLabel={Vocabulary.RETRY}
          actionFocusId="browse-retry"
          isError
          onAction={() => {
            if (!activeSection) return;
            void loadGridPage(
              activeSection.id,
              bar,
              activeGenreGroup?.tagIds ?? [],
              page.windowOffset,
              page.activeLetter,
              null,
            );
          }}
        />
      );
    }

    if (page.initialLoading) {
      return (
        <SkeletonGroup>
          <SkeletonPosterGrid count={14} />
        </SkeletonGroup>
      );
    }

    if (page.items.length === 0) {
      if (hasFilters) {
        return (
          <BrowseMessage
            heading="Nothing matches these filters"
            body="Try removing a filter, or clear them all."
            icon={<SearchIcon />}
            actionLabel="Clear filters"
            actionFocusId="browse-clear-filters"
            onAction={handleClearFilters}
          />
        );
      }
      return (
        <BrowseMessage
          heading={`No titles in ${sectionLabel}`}
          body={`Titles added to ${sectionLabel} will appear here.`}
        />
      );
    }

    return (
      <>
        {page.windowOffset > 0 && (
          <div className="browse-window-banner">
            <span className="t-label-medium browse-count">
              {page.activeLetter
                ? `Showing from ${page.activeLetter}`
                : `Showing from title ${page.windowOffset + 1}`}
            </span>
            <KitButton
              label="Back to start"
              variant="ghost"
              focusId="browse-back-start"
              onClick={handleBackToStart}
            />
          </div>
        )}

        <div className="browse-poster-grid">
          {overlaidItems.map((item, idx) => {
            const display = formatBrowsePosterDisplay(item);
            const posterUrl = buildTranscodePhotoUrl(
              server.baseUrl,
              item.posterPath,
              server.accessToken,
              300,
              450,
            );
            return (
              <div key={item.ratingKey} className="browse-poster-cell" data-index={idx}>
                <PosterCard
                  title={item.title}
                  subtitle={display.subtitle}
                  imageUrl={posterUrl}
                  watched={display.watched}
                  progressFraction={display.progressFraction}
                  fluid
                  priority={idx < 14}
                  showCaption={false}
                  focusId={`browse-poster-${item.ratingKey}`}
                  onFocus={() => onFocusPoster(item, idx)}
                  onClick={() => handleOpenItem(item)}
                  onOptions={() => showTitleSheet(item)}
                />
              </div>
            );
          })}
        </div>

        <div ref={loadMoreSentinelRef} className="browse-sentinel" aria-hidden="true" />

        {page.loadingMore && (
          <div className="browse-footer-state">
            <PlexSpinner size={28} strokeWidth={2.5} label="Loading more titles" />
          </div>
        )}

        {page.loadMoreError && (
          <div className="browse-footer-state" role="alert" aria-live="assertive">
            <span className="t-body-medium browse-count">{page.loadMoreError}</span>
            <KitButton
              label={Vocabulary.RETRY}
              variant="primary"
              focusId="browse-load-more-retry"
              onClick={() => void loadNextPage(true)}
            />
          </div>
        )}
      </>
    );
  };

  /** The poster grid with the A to Z rail beside it (title-sorted grids) and the jump letter. */
  const renderGridArea = (sectionLabel: string, hasFilters: boolean) => (
    <div className={`browse-grid-wrap${showRail ? ' has-rail' : ''}`} ref={gridWrapRef}>
      <div className="browse-grid-main">{renderPosterGrid(sectionLabel, hasFilters)}</div>
      {showRail && (
        <LetterRail
          buckets={firstCharacters}
          positionStore={positionStore}
          sectionType={activeSection?.type}
          onRestJump={(bucket) => handleJumpToLetter(bucket, false)}
          onLeave={(bucket) => handleJumpToLetter(bucket, true)}
          onBack={() => {
            const anchor = anchorKeyRef.current
              ? document.querySelector<HTMLElement>(`[data-focus-id="${CSS.escape(`browse-poster-${anchorKeyRef.current}`)}"]`)
              : null;
            focusElement(anchor ?? document.querySelector<HTMLElement>('.browse-poster-cell [data-focusable="true"]'));
          }}
        />
      )}
      {showRail && <BigLetter jump={bigLetter} />}
    </div>
  );

  const sortChip = (
    <Chip
      label={sortChipLabel(bar.sort)}
      selected={false}
      trailingIcon={<ChevronDownIcon />}
      focusId="browse-sort-btn"
      onClick={() => setSortSheetOpen(true)}
    />
  );

  const renderGenreTiles = () => (
    <>
      {directory.error && (
        <BrowseMessage
          heading="Could not load Discover genres"
          actionLabel={Vocabulary.RETRY}
          actionFocusId="browse-discover-retry"
          isError
          onAction={directory.retry}
        />
      )}
      {(genresError || sectionsError) && (
        <BrowseMessage
          heading={sectionsError ? 'Could not load libraries' : 'Could not load server genres'}
          body={(sectionsError ?? genresError) ?? undefined}
          actionLabel={Vocabulary.RETRY}
          actionFocusId="browse-retry"
          isError
          onAction={() => activeSection ? void loadGenres(activeSection.id, true) : void loadSections()}
        />
      )}
      {mergedGenres.length > 0 && !(activeSection && activeGenreSection && !activeGenreCounts) ? (
        <div className={`browse-genre-grid${countedGenres ? ' is-counted' : ''}`}>
          {mergedGenres.map((group, idx) => {
            const artKey = browseGenreArtKey(group);
            return (
              <GenreTile
                key={`${tileSectionId}/${group.slug}`}
                name={group.label}
                index={idx}
                grid
                count={activeGenreCounts?.[group.slug] ?? null}
                imageUrl={artKey ? getGenreImageUrl(tileSectionId, artKey) : null}
                observeKey={`${server.id}:${tileSectionId}:${group.slug}:${artKey ?? ''}`}
                onVisible={artKey ? () => requestGenreArt(tileSectionId, artKey, group.label) : undefined}
                focusId={`browse-genre-${tileSectionId}-${group.slug}`}
                onClick={() => handleOpenGenre(group)}
              />
            );
          })}
        </div>
      ) : waitingForDirectory || genresLoading || mergedGenres.length > 0 ? (
        <SkeletonGroup><SkeletonGenreGrid count={12} /></SkeletonGroup>
      ) : !directory.error && !genresError && !sectionsError ? (
        <BrowseMessage heading="No genres found" />
      ) : null}
    </>
  );

  return (
    <div className="tab-screen" data-focus-content="true">
      <div ref={scrollRef} className="tab-scroll-area" data-scroll-vertical="true">
        {catalogueGenre && tmdbList ? (
          <TmdbSeeAllPage
            slug={catalogueGenre.group.slug}
            genreTitle={catalogueGenre.title}
            list={tmdbList}
            sort={bar.tmdbSort ?? TMDB_ROWS.find((row) => row.key === tmdbList.row)?.sort ?? 'popular'}
            bothKinds={tmdbKinds.length > 1}
            routeKey={location.pathname + location.search}
            scrollRoot={scrollRef}
            lineStore={lineStore}
            onBack={handleTmdbBack}
            onSort={handleTmdbSort}
            onOpen={handleOpenTmdb}
            onOptions={handleTmdbOptions}
          />
        ) : catalogueGenre ? (
          <DiscoverGenrePage
            key={`${catalogueGenre.slug}:${activeSection?.type ?? ''}`}
            genre={catalogueGenre}
            server={server}
            type={activeSection?.type}
            routeKey={location.pathname + location.search}
            serverLine={BrowseCopy.onYourServer(
              openGenreGroup ? activeGenreCounts?.[openGenreGroup.slug] : null,
              !discoverGenre,
            )}
            lineStore={lineStore}
            onBack={handleExitGenre}
            onOpenServer={activeGenreGroup?.tagIds.length ? () => updateBar({ ...bar, genreServer: true }, true) : undefined}
            onOpenItem={handleOpenItem}
            onItemOptions={showTitleSheet}
            plexShelves={Boolean(discoverGenre)}
            tmdb={tmdbEnabled && tmdbKinds.length > 0 ? {
              onOpen: handleOpenTmdb,
              onOptions: handleTmdbOptions,
              onSeeAll: (list) => updateBar({ ...bar, tmdbList: list.id, tmdbSort: null }, true),
            } : null}
          />
        ) : (sectionsLoading && !sections && !sectionsError) || (isInGenreResults(bar) && (waitingForDirectory || waitingForTmdb)) ? (
          <div className="browse-loading-wrap">
            <SkeletonGroup><SkeletonGenreGrid count={12} /></SkeletonGroup>
          </div>
        ) : !activeSection ? (
          renderGenreTiles()
        ) : isInGenreResults(bar) ? (
          <>
            <div className="browse-sub-header" data-focus-row="browse-sub-bar">
              <div className="browse-sub-left">
                <BackButton
                  label={serverGenreDrillIn ? `Back to ${pageGenre?.title}` : 'Back to Genres'}
                  focusId="browse-back-genres"
                  onClick={serverGenreDrillIn ? exitServerGenre : handleExitGenre}
                />
                <h1 className="t-headline-medium browse-sub-title">
                  {activeGenreGroup?.label ?? bar.genreSlug}
                </h1>
                <span className="browse-count">{activeSection.title}</span>
              </div>
            </div>
            <BrowseDetailStrip store={lineStore} count={countText}>
              <Chip
                label="Unwatched"
                selected={bar.genreUnwatched}
                focusId="browse-genre-unwatched"
                onClick={handleToggleGenreUnwatched}
              />
              {sortChip}
            </BrowseDetailStrip>
            {renderGridArea(activeSection.title, true)}
          </>
        ) : isInCollectionDetail(bar) ? (
          <>
            <div className="browse-sub-header" data-focus-row="browse-sub-bar">
              <div className="browse-sub-left">
                <BackButton
                  label="Back to Collections"
                  focusId="browse-back-collections"
                  onClick={exitCollection}
                />
                <h1 className="t-headline-medium browse-sub-title">{activeCollectionTitle}</h1>
                <span className="browse-count">{activeSection.title}</span>
              </div>
            </div>
            <BrowseDetailStrip store={lineStore} count={countText} />
            {renderGridArea(activeCollectionTitle, false)}
          </>
        ) : (
          <>
            <div className="browse-bar">
              <div className="browse-bar-primary">
                <div className="browse-bar-seg-group">
                  {typeSegments.length > 0 && (
                    <SegmentedControl
                      ariaLabel="Library type"
                      focusRowId="browse-type"
                      options={typeSegments}
                      selectedId={activeSection.type.toLowerCase()}
                      onSelect={handleSelectType}
                    />
                  )}
                  {sectionsOfActiveType.length > 1 && (
                    <Chip
                      label={activeSection.title}
                      selected={false}
                      trailingIcon={<ChevronDownIcon />}
                      focusId="browse-library-picker"
                      onClick={() => setLibrarySheetOpen(true)}
                    />
                  )}
                </div>

                <div className="browse-view-chips" data-focus-row="browse-views">
                  {BROWSE_VIEW_OPTIONS.map((opt) => (
                    <Chip
                      key={opt.id}
                      label={opt.label}
                      selected={bar.view === opt.id}
                      focusId={`browse-view-${opt.id}`}
                      onClick={() => handleSelectView(opt.id)}
                    />
                  ))}
                </div>
              </div>

              {bar.view === 'genres' && countText && (
                <div className="browse-bar-right">
                  <span className="t-label-medium browse-count" aria-live="polite">{countText}</span>
                </div>
              )}
            </div>

            {bar.view === 'genres' ? (
              renderGenreTiles()
            ) : bar.view === 'collections' ? (
              <>
                <BrowseDetailStrip store={lineStore} count={countText} />
                {collectionsError ? (
                  <BrowseMessage
                    heading="Could not load collections"
                    body={collectionsError}
                    actionLabel={Vocabulary.RETRY}
                    actionFocusId="browse-retry"
                    isError
                    onAction={() => void loadCollections(activeSection.id, true)}
                  />
                ) : collectionsLoading || activeCollections === null ? (
                  <SkeletonGroup>
                    <SkeletonPosterGrid count={14} />
                  </SkeletonGroup>
                ) : activeCollections.length === 0 ? (
                  <BrowseMessage
                    heading={`No collections in ${activeSection.title}`}
                    body={`Collections created on ${server.name} will appear here.`}
                  />
                ) : (
                  <div className="browse-grid-wrap" ref={gridWrapRef}>
                    <div className="browse-grid-main">
                      <div className="browse-poster-grid">
                        {activeCollections.map((col, idx) => {
                          const display = formatBrowsePosterDisplay(col);
                          const posterUrl = buildTranscodePhotoUrl(
                            server.baseUrl,
                            col.posterPath,
                            server.accessToken,
                            300,
                            450,
                          );
                          return (
                            <div key={col.ratingKey} className="browse-poster-cell" data-index={idx}>
                              <BrowseCollectionCard
                                title={col.title}
                                subtitle={display.subtitle}
                                imageUrl={posterUrl}
                                priority={idx < 14}
                                focusId={`browse-collection-${activeSection.id}-${col.ratingKey}`}
                                onFocus={() => lineStore.set(browseDetailLine(col))}
                                onClick={() => handleOpenCollection(col)}
                              />
                            </div>
                          );
                        })}
                      </div>
                    </div>
                  </div>
                )}
              </>
            ) : (
              <>
                <BrowseDetailStrip store={lineStore} count={countText} upFocusId={`browse-view-${bar.view}`}>
                  {supportsSort(bar) && sortChip}
                </BrowseDetailStrip>
                {renderGridArea(activeSection.title, bar.view === 'unwatched')}
              </>
            )}
          </>
        )}
      </div>

      {/* Sort options sheet (side panel on desktop, bottom sheet on phone) */}
      <OptionsSheet
        open={sortSheetOpen}
        title={sortSheetTitle}
        options={sortOptions}
        onDismiss={() => setSortSheetOpen(false)}
      />

      {/* Multi-library picker sheet */}
      <OptionsSheet
        open={librarySheetOpen}
        title="Choose library"
        options={libraryOptions}
        onDismiss={() => setLibrarySheetOpen(false)}
      />
      <TitleActionsSheet
        target={titleSheet}
        onClose={() => setTitleSheet(null)}
        onOpen={(item) => handleOpenItem(item, titleSheet?.focusId)}
        toast={toast}
      />
      <ToastHost controller={toast} />
    </div>
  );
}

function BrowseCollectionCard({
  title,
  subtitle,
  imageUrl,
  priority = false,
  focusId,
  onFocus,
  onClick,
}: {
  title: string;
  subtitle: string | null;
  imageUrl: string | null;
  priority?: boolean;
  focusId: string;
  onFocus?: () => void;
  onClick: () => void;
}) {
  const [loadedUrl, setLoadedUrl] = useState<string | null>(null);
  const [failedUrl, setFailedUrl] = useState<string | null>(null);

  const imgRef = useCallback(
    (node: HTMLImageElement | null) => {
      if (node && imageUrl && node.complete && node.naturalWidth > 0) {
        setLoadedUrl(imageUrl);
      }
    },
    [imageUrl],
  );

  const showImg = Boolean(imageUrl && failedUrl !== imageUrl);
  const isLoaded = Boolean(showImg && loadedUrl === imageUrl);
  const accessibleLabel = subtitle ? `${title}, ${subtitle}` : title;

  return (
    <div className="media-card-col" style={{ width: '100%' }}>
      <div className="kit-card-frame-wrap">
        <button
          type="button"
          className="media-card-frame browse-collection-frame"
          style={{ width: '100%', aspectRatio: '2 / 3' }}
          data-focusable="true"
          data-focus-id={focusId}
          aria-label={accessibleLabel}
          onPointerMove={trackPointerHover}
          onPointerLeave={(e) => clearPointerHover(e.currentTarget)}
          onFocus={onFocus}
          onClick={onClick}
        >
          <FallbackTile title={title} subtitle={subtitle} showText={false} />
          {showImg && imageUrl && (
            <img
              ref={imgRef}
              src={imageUrl}
              alt=""
              loading={priority ? 'eager' : 'lazy'}
              decoding="async"
              className={`media-card-img${isLoaded ? ' is-loaded' : ''}`}
              onLoad={() => setLoadedUrl(imageUrl)}
              onError={() => setFailedUrl(imageUrl)}
            />
          )}
        </button>
      </div>
      <div className="media-card-caption">
        <span className="media-card-title has-two-lines clamp-2">{title}</span>
        <span className="media-card-subtitle clamp-1">{subtitle ?? ''}</span>
      </div>
    </div>
  );
}

function BrowseMessage({
  heading,
  body,
  icon,
  actionLabel,
  actionFocusId,
  isError = false,
  onAction,
}: {
  heading: string;
  body?: string;
  icon?: React.ReactNode;
  actionLabel?: string;
  actionFocusId?: string;
  isError?: boolean;
  onAction?: () => void;
}) {
  return (
    <div
      className="browse-message"
      role={isError ? 'alert' : 'status'}
      aria-live={isError ? 'assertive' : 'polite'}
    >
      <div className="browse-message-icon" aria-hidden="true">
        {icon ?? <InfoIcon />}
      </div>
      <div className="t-title-large">{heading}</div>
      {body && <div className="t-body-medium browse-message-body">{body}</div>}
      {actionLabel && onAction && (
        <KitButton
          label={actionLabel}
          variant="primary"
          focusId={actionFocusId}
          className="browse-message-action"
          onClick={onAction}
        />
      )}
    </div>
  );
}
