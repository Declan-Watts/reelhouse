import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState, useSyncExternalStore } from 'react';
import { useNavigate } from 'react-router-dom';
import {
  buildTranscodePhotoUrl,
  isItemEpisode,
  isItemInLibrary,
  itemPrimaryTitle,
  itemProgressFraction,
  itemWatchState,
  type MediaItem,
  type SelectedServer,
} from '../../data/plexModels';
import { applyMutationOverlay } from '../../data/mutationQueue';
import type { StagedSearch } from '../../data/reelhouseContracts';
import { playPath } from '../../nav/routes';
import {
  focusElement,
  getFocusableElements,
  isTopTabsFocused,
  trackPointerHover,
} from '../../nav/spatialNav';
import { useAppServices, useSession } from '../../services/appServices';
import { ProgressStrip } from '../components/BadgeComponents';
import { Chip, KitButton } from '../kit/Controls';
import { CloseIcon, CloudIcon, PlayIcon, SearchIcon, StartOverIcon } from '../kit/Icons';
import { KitBadge } from '../kit/KitBadge';
import { PosterCard } from '../kit/MediaCard';
import type { OptionItem } from '../kit/OptionsSheet';
import { TitleActionsSheet } from '../kit/TitleActionsSheet';
import { ToastHost, useToastController } from '../kit/Toast';
import { formatEpisodeCode, formatRuntime, Vocabulary } from '../kit/vocabulary';
import { useReportScroll } from '../shellContext';
import { SearchCopy } from './searchCopy';
import {
  applySearchKey,
  bestMatchAction,
  deriveStagedSearchView,
  didYouMean,
  getSavedSearchState,
  isLastSearchKeyColumn,
  layoutSearchResults,
  observeSearchSession,
  searchCardFocusId,
  searchResultsDimmed,
  searchSessionScope,
  SEARCH_FIRST_KEY,
  SEARCH_KEY_ROWS,
  SEARCH_QUERY_MAX,
  SEARCH_RESULT_LIMIT,
  SEARCH_SCOPES,
  setSavedSearchState,
  type BestAction,
  type SearchKey,
  type SearchScope,
  type SourceDisplayState,
} from './searchResults';

interface SearchScreenProps {
  server: SelectedServer;
  onOpen: (item: MediaItem) => void;
}

const SEARCH_POSTER_WIDTH = 84;
const SCOPE_SETTLE_MS = 150;

export function searchCardTitle(item: MediaItem): string {
  if (isItemEpisode(item) && item.title.trim().length > 0) {
    return item.title;
  }
  return itemPrimaryTitle(item);
}

export function searchCardBadgeLabel(item: MediaItem): string | null {
  return isItemEpisode(item) ? 'Episode' : null;
}

export function searchCardSubtitle(item: MediaItem): string | null {
  const lower = item.type.toLowerCase();
  if (lower === 'episode') {
    const code = formatEpisodeCode(item.seasonNumber, item.episodeNumber);
    const show = item.showTitle?.trim() || null;
    const parts = [code, show].filter((part): part is string => Boolean(part));
    return parts.length > 0 ? parts.join(' · ') : 'Episode';
  }
  const parts: string[] = [];
  if (item.year) parts.push(String(item.year));
  if (lower === 'movie') parts.push('Movie');
  else if (lower === 'show') parts.push('Show');
  else if (lower === 'season') parts.push('Season');
  return parts.length > 0 ? parts.join(' · ') : null;
}

function bestActionLabel(action: BestAction): string {
  switch (action.kind) {
    case 'resume': return Vocabulary.RESUME;
    case 'play': return Vocabulary.PLAY;
    case 'episodes': return SearchCopy.EPISODES;
    case 'details': return SearchCopy.DETAILS;
  }
}

function keyLabel(key: SearchKey): string {
  if (key.kind === 'space') return SearchCopy.SPACE;
  if (key.kind === 'delete') return SearchCopy.DELETE;
  if (key.kind === 'clear') return SearchCopy.CLEAR;
  return key.id;
}

const keyFocusId = (id: string) => `search-key-${id}`;

function isShown(el: HTMLElement | null): el is HTMLElement {
  return Boolean(el && el.getClientRects().length > 0);
}

export function SearchScreen(props: SearchScreenProps) {
  const { sessionStore } = useAppServices();
  const { authToken } = useSession();
  useEffect(() => { observeSearchSession(sessionStore); }, [sessionStore]);
  if (!authToken) return null;
  const sessionScope = searchSessionScope(authToken, props.server.id);
  return <ScopedSearchScreen key={sessionScope} {...props} sessionScope={sessionScope} />;
}

/**
 * Search tab (S1 keyboard beside results, S2 best match first), same order and focus rules as TV.
 * At TV size the letter grid sits left; the phone keeps only the field. Typing dims the old
 * results to 60% until new ones land, with no skeletons.
 */
function ScopedSearchScreen({ server, onOpen, sessionScope }: SearchScreenProps & { sessionScope: string }) {
  const { catalog, sessionStore } = useAppServices();
  const navigate = useNavigate();
  const inputRef = useRef<HTMLInputElement | null>(null);
  const keyboardRef = useRef<HTMLDivElement | null>(null);
  const scrollRef = useRef<HTMLDivElement | null>(null);
  useReportScroll(scrollRef);

  const [initial] = useState(() => getSavedSearchState(sessionScope));
  const scrollTopRef = useRef(initial?.scrollTop ?? 0);
  const rowScrollLeftRef = useRef(initial?.rowScrollLeft ?? 0);
  const lastKeyRef = useRef(SEARCH_FIRST_KEY);

  const [queryText, setQueryText] = useState(() => initial?.queryText ?? '');
  const trimmedQuery = queryText.trim();
  const [scope, setScope] = useState<SearchScope>(() => initial?.scope ?? 'all');
  const [staged, setStaged] = useState<StagedSearch | null>(() => initial?.staged ?? null);
  const [shownQuery, setShownQuery] = useState(() => (initial?.staged ? initial.queryText.trim() : ''));
  const [previousServer, setPreviousServer] = useState<MediaItem[]>(() => initial?.previousServer ?? []);
  const [previousCatalog, setPreviousCatalog] = useState<MediaItem[]>(() => initial?.previousCatalog ?? []);
  const [retryCount, setRetryCount] = useState(0);
  const [availabilityRetrying, setAvailabilityRetrying] = useState(false);
  // The open options sheet: the card's focus id and its title (R5-HOLD).
  const [options, setOptions] = useState<{ focusId: string; item: MediaItem } | null>(null);
  const toast = useToastController();

  const [recentSearches, setRecentSearches] = useState<string[]>(
    () => sessionStore.getPreferences().recentSearches,
  );
  const [trendingState, setTrendingState] = useState<'loading' | 'loaded' | 'failed'>('loading');
  const [trending, setTrending] = useState<MediaItem[]>([]);
  const [trendingRetry, setTrendingRetry] = useState(0);

  const focusedIdRef = useRef<string | null>(initial?.focusedFocusId ?? null);
  const latestGenRef = useRef<number>(initial?.staged?.generation ?? 0);
  const restoredInitialQueryRef = useRef<string | null>(
    initial && initial.queryText.trim().length > 0 && initial.staged ? initial.queryText.trim() : null,
  );

  useEffect(() => {
    document.title = 'Search · Reelhouse';
  }, []);

  useEffect(() => {
    setRecentSearches(sessionStore.getPreferences().recentSearches);
    return sessionStore.subscribePreferences((prefs) => {
      setRecentSearches(prefs.recentSearches);
    });
  }, [sessionStore]);

  // Restore scroll and focused result on Back navigation.
  useLayoutEffect(() => {
    if (!initial) return;
    if (scrollRef.current && initial.scrollTop > 0) {
      scrollRef.current.scrollTop = initial.scrollTop;
    }
    if (initial.focusedFocusId && !isTopTabsFocused()) {
      const target = document.querySelector<HTMLElement>(
        `[data-focus-id="${CSS.escape(initial.focusedFocusId)}"]`,
      );
      if (target) {
        const row = target.closest<HTMLElement>('[data-scroll-row]');
        if (row) row.scrollLeft = initial.rowScrollLeft;
        focusElement(target, { scroll: false });
      }
    }
  }, [initial]);

  // Keep results and focus in memory for Back. Only the query and filter survive a reload.
  useEffect(() => {
    const syncStore = () => {
      const current = sessionStore.getState();
      if (!current.authToken || !current.selectedServer ||
          searchSessionScope(current.authToken, current.selectedServer.id) !== sessionScope) return;
      setSavedSearchState({
        sessionScope,
        queryText,
        scope,
        staged,
        previousServer,
        previousCatalog,
        focusedFocusId: focusedIdRef.current,
        scrollTop: scrollTopRef.current,
        rowScrollLeft: rowScrollLeftRef.current,
      });
    };
    syncStore();
    return syncStore;
  }, [sessionScope, sessionStore, queryText, scope, staged, previousServer, previousCatalog]);

  useEffect(() => {
    let active = true;
    const controller = new AbortController();
    setTrendingState('loading');
    void catalog
      .trending(controller.signal)
      .then((items) => {
        if (!active) return;
        setTrending(items);
        setTrendingState('loaded');
      })
      .catch(() => {
        if (!active || controller.signal.aborted) return;
        setTrending([]);
        setTrendingState('failed');
      });

    return () => {
      active = false;
      controller.abort();
    };
  }, [catalog, server.id, trendingRetry]);

  useEffect(() => {
    if (!trimmedQuery) {
      restoredInitialQueryRef.current = null;
      setStaged(null);
      setShownQuery('');
      setPreviousServer([]);
      setPreviousCatalog([]);
      return;
    }

    // Settled results restored from Back navigation are shown as they are.
    if (
      retryCount === 0 &&
      restoredInitialQueryRef.current === trimmedQuery &&
      staged &&
      staged.server.kind !== 'pending' &&
      staged.catalog.kind !== 'pending'
    ) {
      restoredInitialQueryRef.current = null;
      return;
    }
    restoredInitialQueryRef.current = null;

    let cancelled = false;
    const controller = new AbortController();

    const run = async () => {
      try {
        for await (const snapshot of catalog.searchStaged(trimmedQuery, controller.signal)) {
          if (cancelled) return;
          if (snapshot.generation < latestGenRef.current) continue;
          latestGenRef.current = snapshot.generation;
          setStaged(snapshot);
          setShownQuery(trimmedQuery);
          if (snapshot.server.kind === 'loaded') {
            setPreviousServer(snapshot.server.items);
          }
          if (snapshot.catalog.kind === 'loaded') {
            setPreviousCatalog(snapshot.catalog.items);
          }
        }
      } catch (error) {
        if (cancelled) return;
        const failed = { kind: 'failed' as const, error };
        setStaged({ generation: ++latestGenRef.current, server: failed, catalog: failed });
        setShownQuery(trimmedQuery);
      }
    };

    // No search call while a key is held: the 250 ms debounce outlasts the 110 ms key pace.
    const delayMs = retryCount > 0 ? 0 : 250;
    const timer = window.setTimeout(() => {
      void run();
    }, delayMs);

    return () => {
      cancelled = true;
      controller.abort();
      window.clearTimeout(timer);
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [trimmedQuery, retryCount, catalog]);

  const view = useMemo(
    () => deriveStagedSearchView(staged, previousServer, previousCatalog, scope),
    [staged, previousServer, previousCatalog, scope],
  );

  // Sheet actions (mark watched, ...) show at once on the result cards (R5-HOLD).
  const subscribeMutations = useCallback((notify: () => void) => catalog.mutations.subscribe(notify), [catalog]);
  const mutationState = useSyncExternalStore(subscribeMutations, () => catalog.mutations.getState());
  const loadedServer = view.server.kind === 'loaded' ? view.server.items : null;
  const serverItems = useMemo(
    () => (loadedServer ? applyMutationOverlay(loadedServer, mutationState) : []),
    [loadedServer, mutationState],
  );
  const catalogItems = view.catalog.kind === 'loaded' ? view.catalog.items : [];
  const waitingFirst = view.server.kind === 'loading' && view.catalog.kind === 'loading';
  const showDiscovery = !trimmedQuery || waitingFirst;
  const dimmed = searchResultsDimmed(trimmedQuery, shownQuery, view.isUpdating) || (Boolean(trimmedQuery) && waitingFirst);
  const updating = dimmed || (Boolean(trimmedQuery) && (view.server.kind === 'loading' || view.catalog.kind === 'loading'));
  const layout = useMemo(
    () => layoutSearchResults(shownQuery, serverItems, catalogItems),
    [shownQuery, serverItems, catalogItems],
  );
  const unknownSample = catalogItems.find((item) => item.availability.kind === 'unknown');

  const focusLastKey = useCallback((): boolean => {
    const key = document.querySelector<HTMLElement>(`[data-focus-id="${CSS.escape(keyFocusId(lastKeyRef.current))}"]`);
    if (!isShown(key)) return false;
    focusElement(key);
    return true;
  }, []);

  const focusResultsEntry = useCallback((): boolean => {
    const root = scrollRef.current;
    const first = root ? getFocusableElements(root).find(isShown) : undefined;
    if (!first) return false;
    focusElement(first);
    return true;
  }, []);

  // D-pad rules (S1): Down from the tabs lands on the grid; Right from the last key column goes to
  // the results; Left from the first result column and Back from the results return to the last key.
  useEffect(() => {
    const keyboard = keyboardRef.current;
    const results = scrollRef.current;
    if (!keyboard || !results) return;
    const onDocumentDirection = (event: Event) => {
      const { direction } = (event as CustomEvent<{ direction: string }>).detail;
      const target = event.target as HTMLElement | null;
      if (direction === 'down' && target?.closest('[data-focus-group="top-tabs"]') && focusLastKey()) {
        event.preventDefault();
      }
    };
    const onKeyboardDirection = (event: Event) => {
      const { direction } = (event as CustomEvent<{ direction: string }>).detail;
      const id = (event.target as HTMLElement).dataset.keyId;
      if (direction === 'right' && id && isLastSearchKeyColumn(id) && focusResultsEntry()) {
        event.preventDefault();
      }
    };
    const onResultsDirection = (event: Event) => {
      const { direction } = (event as CustomEvent<{ direction: string }>).detail;
      if (direction !== 'left') return;
      const origin = event.target as HTMLElement;
      const row = origin.closest<HTMLElement>('[data-focus-row]');
      const isFirst = !row || getFocusableElements(row)[0] === origin;
      if (isFirst && focusLastKey()) event.preventDefault();
    };
    const onResultsBack = (event: Event) => {
      if (focusLastKey()) event.preventDefault();
    };
    document.addEventListener('reelhouse:direction', onDocumentDirection);
    keyboard.addEventListener('reelhouse:direction', onKeyboardDirection);
    results.addEventListener('reelhouse:direction', onResultsDirection);
    results.addEventListener('reelhouse:back', onResultsBack);
    return () => {
      document.removeEventListener('reelhouse:direction', onDocumentDirection);
      keyboard.removeEventListener('reelhouse:direction', onKeyboardDirection);
      results.removeEventListener('reelhouse:direction', onResultsDirection);
      results.removeEventListener('reelhouse:back', onResultsBack);
    };
  }, [focusLastKey, focusResultsEntry]);

  // Scope chips follow focus after a 150 ms settle (MOTION-SPEC 5.4).
  const scopeTimer = useRef<number | null>(null);
  useEffect(() => () => {
    if (scopeTimer.current !== null) window.clearTimeout(scopeTimer.current);
  }, []);
  const onScopeFocus = (event: React.FocusEvent<HTMLDivElement>) => {
    const id = (event.target as HTMLElement).dataset.focusId?.replace('search-scope-', '');
    const next = SEARCH_SCOPES.find((option) => option.id === id)?.id;
    if (scopeTimer.current !== null) window.clearTimeout(scopeTimer.current);
    if (!next) return;
    scopeTimer.current = window.setTimeout(() => setScope(next), SCOPE_SETTLE_MS);
  };

  const pressKey = (key: SearchKey) => {
    lastKeyRef.current = key.id;
    setQueryText((current) => applySearchKey(current, key));
  };

  // Typing on a hardware keyboard while on the grid moves to the field with that letter.
  const onKeyboardKeyDown = (event: React.KeyboardEvent<HTMLDivElement>) => {
    if (event.key.length !== 1 || event.ctrlKey || event.metaKey || event.altKey) return;
    event.preventDefault();
    const typed = event.key;
    setQueryText((current) => (current + typed).slice(0, SEARCH_QUERY_MAX));
    inputRef.current?.focus();
  };

  const handleClearQuery = useCallback(() => {
    setQueryText('');
    focusedIdRef.current = null;
    inputRef.current?.focus();
  }, []);

  const saveAndRemember = useCallback(
    (focusId: string) => {
      focusedIdRef.current = focusId;
      scrollTopRef.current = scrollRef.current?.scrollTop ?? 0;
      rowScrollLeftRef.current = scrollRef.current?.querySelector<HTMLElement>(
        `[data-focus-id="${CSS.escape(focusId)}"]`,
      )?.closest('[data-scroll-row]')?.scrollLeft ?? 0;
      if (trimmedQuery) sessionStore.recordRecentSearch(trimmedQuery);
      setSavedSearchState({
        sessionScope,
        queryText,
        scope,
        staged,
        previousServer,
        previousCatalog,
        focusedFocusId: focusId,
        scrollTop: scrollTopRef.current,
        rowScrollLeft: rowScrollLeftRef.current,
      });
    },
    [previousCatalog, previousServer, queryText, scope, sessionScope, sessionStore, staged, trimmedQuery],
  );

  const handleOpenItem = useCallback(
    (focusId: string, item: MediaItem) => {
      saveAndRemember(focusId);
      onOpen(item);
    },
    [onOpen, saveAndRemember],
  );

  const runBest = (focusId: string, item: MediaItem, fromStart = false) => {
    const action = bestMatchAction(item);
    if (action.playKey) {
      saveAndRemember(focusId);
      navigate(playPath(action.playKey, { fromStart }));
    } else {
      handleOpenItem(focusId, item);
    }
  };

  const handleRetryAvailability = useCallback(
    async (sampleItem: MediaItem) => {
      if (availabilityRetrying) return;
      setAvailabilityRetrying(true);
      try {
        await catalog.availability(sampleItem, true);
        setRetryCount((c) => c + 1);
      } finally {
        setAvailabilityRetrying(false);
      }
    },
    [availabilityRetrying, catalog],
  );

  const pickQuery = (next: string) => {
    setQueryText(next);
    sessionStore.recordRecentSearch(next);
  };

  const scopeLabel = SEARCH_SCOPES.find((s) => s.id === scope)?.label ?? '';
  const suggestion = view.bothLoadedAndEmpty
    ? didYouMean(trimmedQuery, [...recentSearches, ...trending.map(itemPrimaryTitle)])
    : null;

  const trendingSection = (
    <TrendingSection
      state={trendingState}
      items={trending}
      server={server}
      onRetry={() => setTrendingRetry((c) => c + 1)}
      onFocusItem={(focusId) => { focusedIdRef.current = focusId; }}
      onOpenItem={handleOpenItem}
      onOptions={(focusId, item) => setOptions({ focusId, item })}
    />
  );

  const best = layout.best;
  const bestFocusId = best ? searchCardFocusId('best', best) : null;
  const optionsAction = options ? bestMatchAction(options.item) : null;
  const optionExtras: OptionItem[] = options && optionsAction?.kind === 'resume'
    ? [{ id: 'start-over', label: SearchCopy.START_OVER, icon: <StartOverIcon />,
        onClick: () => { setOptions(null); runBest(options.focusId, options.item, true); } }]
    : [];
  const closeOptions = () => {
    const focusId = options?.focusId;
    setOptions(null);
    if (focusId) {
      window.requestAnimationFrame(() => {
        focusElement(document.querySelector<HTMLElement>(`[data-focus-id="${CSS.escape(focusId)}"]`));
      });
    }
  };

  return (
    <div className="tab-screen" data-focus-content="true">
      <div className="search-s1">
        <div className="search-left">
          <form
            className="search-field-row"
            onSubmit={(e) => {
              e.preventDefault();
              if (trimmedQuery) {
                sessionStore.recordRecentSearch(trimmedQuery);
                focusResultsEntry();
              }
            }}
          >
            <div className="search-field-box">
              <SearchIcon className="search-field-icon" />
              <input
                ref={inputRef}
                type="text"
                className="search-input"
                value={queryText}
                maxLength={SEARCH_QUERY_MAX}
                onChange={(e) => setQueryText(e.target.value)}
                placeholder={SearchCopy.FIELD_HINT}
                aria-label={SearchCopy.FIELD_HINT}
                data-focusable="true"
                data-focus-id="search-input"
                data-focus-up="selected-tab"
                onPointerMove={trackPointerHover}
              />
            </div>
            {queryText.length > 0 && (
              <KitButton
                label={SearchCopy.CLEAR}
                icon={<CloseIcon className="search-btn-icon" />}
                variant="ghost"
                focusId="search-clear"
                upTarget="selected-tab"
                className="search-clear-btn"
                onClick={handleClearQuery}
              />
            )}
          </form>

          <div
            ref={keyboardRef}
            className="search-keyboard"
            role="group"
            aria-label="Letters"
            onKeyDown={onKeyboardKeyDown}
          >
            {SEARCH_KEY_ROWS.flat().map((key) => (
              <button
                key={key.id}
                type="button"
                className={`search-key${key.span > 1 ? ' is-wide' : ''}${key.kind !== 'char' ? ' is-action' : ''}`}
                data-focusable="true"
                data-focus-id={keyFocusId(key.id)}
                data-key-id={key.id}
                onFocus={() => { lastKeyRef.current = key.id; }}
                onPointerMove={trackPointerHover}
                onClick={() => pressKey(key)}
              >
                {keyLabel(key)}
              </button>
            ))}
          </div>
        </div>

        <div className="search-right">
          <div className="search-scope-bar">
            <div className="search-chips-row" data-focus-row="search-scope" onFocus={onScopeFocus}>
              {SEARCH_SCOPES.map((option) => (
                <Chip
                  key={option.id}
                  label={option.label}
                  selected={scope === option.id}
                  focusId={`search-scope-${option.id}`}
                  onClick={() => setScope(option.id)}
                />
              ))}
            </div>
            <div className="search-status-live" aria-live="polite" role="status">
              {updating && <span className="search-updating">{SearchCopy.UPDATING}</span>}
            </div>
          </div>

          <div
            ref={scrollRef}
            onScroll={(event) => { scrollTopRef.current = event.currentTarget.scrollTop; }}
            className={`tab-scroll-area search-results${dimmed ? ' is-dimmed' : ''}`}
            data-scroll-vertical="true"
          >
            {showDiscovery ? (
              <>
                {recentSearches.length > 0 && (
                  <section className="search-section" aria-label={SearchCopy.RECENT}>
                    <h2 className="search-row-head">{SearchCopy.RECENT}</h2>
                    <div className="search-chips-row search-recent-row" data-focus-row="search-recent">
                      {recentSearches.map((recent) => (
                        <Chip
                          key={recent}
                          label={recent}
                          selected={false}
                          focusId={`search-recent-${recent}`}
                          onClick={() => pickQuery(recent)}
                        />
                      ))}
                      <Chip
                        label={SearchCopy.CLEAR}
                        selected={false}
                        icon={<CloseIcon className="search-chip-icon" />}
                        focusId="search-recent-clear"
                        onClick={() => {
                          sessionStore.clearRecentSearches();
                          if (!focusLastKey()) inputRef.current?.focus();
                        }}
                      />
                    </div>
                  </section>
                )}
                {trendingSection}
              </>
            ) : view.bothLoadedAndEmpty ? (
              <>
                <section className="search-section search-empty-state" role="status" aria-live="polite">
                  <h2 className="search-empty-title">{SearchCopy.noMatches(trimmedQuery, scope, scopeLabel)}</h2>
                  <p className="search-empty-line">{SearchCopy.NO_MATCHES_LINE}</p>
                  <div className="search-chips-row" data-focus-row="search-empty-actions">
                    {scope !== 'all' && (
                      <Chip label={SearchCopy.SHOW_ALL} selected={false} focusId="search-show-all" onClick={() => setScope('all')} />
                    )}
                    {suggestion && (
                      <>
                        <span className="search-empty-hint">{SearchCopy.DID_YOU_MEAN}</span>
                        <Chip label={suggestion} selected={false} focusId="search-did-you-mean" onClick={() => pickQuery(suggestion)} />
                      </>
                    )}
                    <Chip label={SearchCopy.BROWSE_GENRES} selected={false} focusId="search-browse" onClick={() => navigate('/browse')} />
                    {/* The TV edits with Delete or Clear on the grid; the web keeps a button. */}
                    <KitButton
                      label={SearchCopy.EDIT_SEARCH}
                      variant="ghost"
                      focusId="search-edit"
                      className="search-edit-btn"
                      onClick={() => { inputRef.current?.focus(); inputRef.current?.select(); }}
                    />
                  </div>
                </section>
                {trendingSection}
              </>
            ) : (
              <>
                {best && bestFocusId && (
                  <SearchBestMatchCard
                    key={bestFocusId}
                    item={best}
                    server={server}
                    focusId={bestFocusId}
                    onFocus={() => { focusedIdRef.current = bestFocusId; }}
                    onClick={() => runBest(bestFocusId, best)}
                    onOptions={() => setOptions({ focusId: bestFocusId, item: best })}
                  />
                )}
                <ResultsRow
                  serverState={view.server}
                  catalogState={view.catalog}
                  serverItems={layout.server}
                  catalogItems={layout.catalog}
                  server={server}
                  onRetry={() => setRetryCount((c) => c + 1)}
                  onFocusItem={(focusId) => { focusedIdRef.current = focusId; }}
                  onOpenItem={handleOpenItem}
                  onOptions={(focusId, item) => setOptions({ focusId, item })}
                />
                {view.catalogHasUnknownAvailability && unknownSample && (
                  <div className="search-inline-note">
                    <span>
                      {availabilityRetrying ? Vocabulary.CHECKING_YOUR_SERVER : Vocabulary.COULDNT_CHECK_YOUR_SERVER}
                    </span>
                    {/* Stays mounted while retrying so focus is not dropped; the handler ignores repeats. */}
                    <KitButton
                      label={Vocabulary.RETRY}
                      variant="ghost"
                      focusId="search-catalog-check-retry"
                      onClick={() => void handleRetryAvailability(unknownSample)}
                    />
                  </div>
                )}
                {view.atCap && (
                  <p className="search-cap-note" role="status" aria-live="polite">
                    {SearchCopy.capNote(SEARCH_RESULT_LIMIT)}
                  </p>
                )}
              </>
            )}
          </div>
        </div>
      </div>

      <TitleActionsSheet
        target={options}
        onClose={closeOptions}
        onOpen={(item) => { if (options) handleOpenItem(options.focusId, item); }}
        onPlay={(key) => {
          if (options) saveAndRemember(options.focusId);
          navigate(playPath(key));
        }}
        toast={toast}
        subtitle={searchCardSubtitle}
        extras={optionExtras}
      />
      <ToastHost controller={toast} />
    </div>
  );
}

function TrendingSection({
  state,
  items,
  server,
  onRetry,
  onFocusItem,
  onOpenItem,
  onOptions,
}: {
  state: 'loading' | 'loaded' | 'failed';
  items: MediaItem[];
  server: SelectedServer;
  onRetry: () => void;
  onFocusItem: (focusId: string) => void;
  onOpenItem: (focusId: string, item: MediaItem) => void;
  onOptions: (focusId: string, item: MediaItem) => void;
}) {
  if (state === 'loading') {
    return (
      <section className="search-section search-trending-reserved" aria-label={SearchCopy.TRENDING}>
        <h2 className="search-row-head">{SearchCopy.TRENDING}</h2>
      </section>
    );
  }
  if (state === 'failed') {
    return (
      <section className="search-section" role="alert" aria-live="assertive">
        <h2 className="search-row-head">{SearchCopy.TRENDING}</h2>
        <div className="search-inline-note">
          <span>{SearchCopy.TRENDING_FAILED}</span>
          <KitButton label={Vocabulary.RETRY} variant="secondary" focusId="search-trending-retry" onClick={onRetry} />
        </div>
      </section>
    );
  }
  if (items.length === 0) return null;
  // One "Not on your server" label for the row instead of a cloud on every poster (S1 f1).
  const allMissing = items.every((item) => item.availability.kind === 'notInLibrary');
  return (
    <section className="search-section" aria-label={SearchCopy.TRENDING}>
      <div className="search-row-head-line">
        <h2 className="search-row-head">{SearchCopy.TRENDING}</h2>
        {allMissing && (
          <span className="search-row-aside">
            <CloudIcon />
            {Vocabulary.GROUP_NOT_ON_YOUR_SERVER}
          </span>
        )}
      </div>
      <div className="search-row" data-focus-row="search-trending" data-scroll-row="true">
        {items.map((item) => {
          const focusId = searchCardFocusId('trending', item);
          return (
            <SearchPoster
              key={`${item.type}/${item.ratingKey}`}
              item={item}
              server={server}
              focusId={focusId}
              notOnServer={!allMissing && item.availability.kind === 'notInLibrary'}
              onFocus={() => onFocusItem(focusId)}
              onClick={() => onOpenItem(focusId, item)}
              onOptions={() => onOptions(focusId, item)}
            />
          );
        })}
      </div>
    </section>
  );
}

/** One results row: On your server first, a thin divider, then Not on your server (S1 f3). */
function ResultsRow({
  serverState,
  catalogState,
  serverItems,
  catalogItems,
  server,
  onRetry,
  onFocusItem,
  onOpenItem,
  onOptions,
}: {
  serverState: SourceDisplayState;
  catalogState: SourceDisplayState;
  serverItems: MediaItem[];
  catalogItems: MediaItem[];
  server: SelectedServer;
  onRetry: () => void;
  onFocusItem: (focusId: string) => void;
  onOpenItem: (focusId: string, item: MediaItem) => void;
  onOptions: (focusId: string, item: MediaItem) => void;
}) {
  const group = (section: 'server' | 'catalog', state: SourceDisplayState, items: MediaItem[]) => {
    const label = section === 'server' ? Vocabulary.GROUP_ON_YOUR_SERVER : Vocabulary.GROUP_NOT_ON_YOUR_SERVER;
    if (state.kind === 'failed') {
      return (
        <div className="search-group search-group-failed" role="alert">
          <div className="search-group-label">{label}</div>
          <span className="search-group-error">{section === 'server' ? SearchCopy.SERVER_FAILED : SearchCopy.CATALOG_FAILED}</span>
          <KitButton label={Vocabulary.RETRY} variant="secondary" focusId={`search-retry-${section}`} onClick={onRetry} />
        </div>
      );
    }
    if (items.length === 0) return null;
    return (
      <div className="search-group">
        <div className={`search-group-label${section === 'catalog' ? ' is-quiet' : ''}`}>
          {section === 'catalog' && <CloudIcon />}
          {label}
        </div>
        <div className="search-group-cards">
          {items.map((item) => {
            const focusId = searchCardFocusId(section, item);
            return (
              <SearchPoster
                key={`${section}/${item.type}/${item.ratingKey}`}
                item={item}
                server={server}
                focusId={focusId}
                notOnServer={false}
                onFocus={() => onFocusItem(focusId)}
                onClick={() => onOpenItem(focusId, item)}
                onOptions={() => onOptions(focusId, item)}
              />
            );
          })}
        </div>
      </div>
    );
  };
  const serverGroup = group('server', serverState, serverItems);
  const catalogGroup = group('catalog', catalogState, catalogItems);
  if (!serverGroup && !catalogGroup) return null;
  return (
    <div className="search-row search-results-row" data-focus-row="search-results" data-scroll-row="true">
      {serverGroup}
      {serverGroup && catalogGroup && <div className="search-group-divider" aria-hidden="true" />}
      {catalogGroup}
    </div>
  );
}

function SearchPoster({
  item,
  server,
  focusId,
  notOnServer,
  onFocus,
  onClick,
  onOptions,
}: {
  item: MediaItem;
  server: SelectedServer;
  focusId: string;
  notOnServer: boolean;
  onFocus: () => void;
  onClick: () => void;
  onOptions: () => void;
}) {
  return (
    <PosterCard
      title={searchCardTitle(item)}
      subtitle={searchCardSubtitle(item)}
      imageUrl={buildTranscodePhotoUrl(
        server.baseUrl,
        item.posterPath,
        server.accessToken,
        SEARCH_POSTER_WIDTH * 2,
        SEARCH_POSTER_WIDTH * 3,
      )}
      widthPx={SEARCH_POSTER_WIDTH}
      focusId={focusId}
      watched={itemWatchState(item).kind === 'watched'}
      progressFraction={itemProgressFraction(item)}
      notOnServer={notOnServer}
      badgeLabel={searchCardBadgeLabel(item)}
      reserveSubtitleLine
      onFocus={onFocus}
      onClick={onClick}
      onOptions={onOptions}
    />
  );
}

/**
 * S2 best match: one wide card, one focus stop. Activating it runs its action (Resume, Play, or
 * open the title); the context menu or Menu key opens options. It rises once per new best match.
 */
function SearchBestMatchCard({
  item,
  server,
  focusId,
  onFocus,
  onClick,
  onOptions,
}: {
  item: MediaItem;
  server: SelectedServer;
  focusId: string;
  onFocus: () => void;
  onClick: () => void;
  onOptions: () => void;
}) {
  const ref = useRef<HTMLButtonElement | null>(null);
  const [loadedUrl, setLoadedUrl] = useState<string | null>(null);
  const [failedUrl, setFailedUrl] = useState<string | null>(null);
  const imageUrl = buildTranscodePhotoUrl(
    server.baseUrl,
    item.landscapePath ?? item.artPath ?? item.posterPath,
    server.accessToken,
    472,
    266,
  );
  const action = bestMatchAction(item);
  const onServer = isItemInLibrary(item);
  const reason = onServer ? SearchCopy.BEST_ON_SERVER : SearchCopy.BEST_NOT_ON_SERVER;
  const title = searchCardTitle(item);
  const meta = [searchCardSubtitle(item), isItemEpisode(item) ? null : formatRuntime(item.durationMs)]
    .filter(Boolean)
    .join(' · ');
  const label = bestActionLabel(action);
  const progress = itemProgressFraction(item);
  const isLoaded = Boolean(imageUrl && loadedUrl === imageUrl && failedUrl !== imageUrl);

  useEffect(() => {
    const el = ref.current;
    if (!el) return;
    el.addEventListener('reelhouse:open-options', onOptions);
    return () => el.removeEventListener('reelhouse:open-options', onOptions);
  }, [onOptions]);

  return (
    <button
      ref={ref}
      type="button"
      className="search-best"
      data-focusable="true"
      data-focus-id={focusId}
      data-has-options="true"
      aria-label={[reason, title, meta, label, action.sublabel].filter(Boolean).join(', ')}
      onFocus={onFocus}
      onClick={onClick}
      onContextMenu={(e) => { e.preventDefault(); onOptions(); }}
      onPointerMove={trackPointerHover}
    >
      <span className="search-best-art">
        {imageUrl && failedUrl !== imageUrl && (
          <img
            src={imageUrl}
            alt=""
            className={`search-best-img${isLoaded ? ' is-loaded' : ''}`}
            onLoad={() => setLoadedUrl(imageUrl)}
            onError={() => setFailedUrl(imageUrl)}
          />
        )}
        {progress > 0 && <ProgressStrip fraction={progress} />}
      </span>
      <span className="search-best-copy">
        <span className="search-best-reason">{reason}</span>
        <span className="search-best-title">{title}</span>
        <span className="search-best-meta">
          {meta && <span>{meta}</span>}
          {item.contentRating && <KitBadge label={item.contentRating} outlined />}
        </span>
        <span className={`search-best-action${action.playKey ? ' is-primary' : ''}`}>
          {action.playKey && <PlayIcon />}
          <span>{label}</span>
          {action.sublabel && <span className="search-best-action-sub">{action.sublabel}</span>}
        </span>
      </span>
    </button>
  );
}
