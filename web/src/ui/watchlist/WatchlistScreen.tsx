import { useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { useNavigate } from 'react-router-dom';
import {
  buildTranscodePhotoUrl,
  itemLibraryRatingKey,
  itemPrimaryTitle,
  itemProgressFraction,
  itemWatchState,
  type MediaItem,
  type SelectedServer,
} from '../../data/plexModels';
import type { WatchlistSnapshot } from '../../data/reelhouseContracts';
import { playPath } from '../../nav/routes';
import { focusElement, isTopTabsFocused, restoreRouteFocus, trackPointerHover } from '../../nav/spatialNav';
import { useAppServices } from '../../services/appServices';
import { SCREEN_DOWNLOADS_REFRESH_MS, useDownloads } from '../downloads/useDownloads';
import { Chip, KitButton } from '../kit/Controls';
import { BrowseIcon, ChevronDownIcon, CloudIcon, PlayIcon } from '../kit/Icons';
import { SkeletonBlock, SkeletonGroup, SkeletonPosterGrid } from '../kit/Loading';
import { PosterCard } from '../kit/MediaCard';
import { OptionsSheet, type OptionItem } from '../kit/OptionsSheet';
import { titleActionOptions, useTitleActionRunner } from '../kit/TitleActionsSheet';
import { ToastHost, useToastController } from '../kit/Toast';
import { titleActionEffect, titleActions } from '../kit/titleActions';
import { Vocabulary } from '../kit/vocabulary';
import { useReportScroll } from '../shellContext';
import { watchlistCopy } from './watchlistCopy';
import {
  groupWatchlistItems,
  nextFocusKeyAfterRemoval,
  selectWatchlistSuggestions,
  suggestionMaybeOnServer,
  watchlistCardKey,
  watchlistNeedsEpisode,
  watchlistShowPlayTarget,
  watchlistSortChipLabel,
  watchlistSortOptionLabel,
  type WatchlistSort,
} from './watchlistGrouping';
import {
  SUGGESTION_COUNT,
  arrivedLine,
  downloadFor,
  shelvesOrderedKeys,
  shelvesTotal,
  watchlistShelves,
  watchlistStatus,
} from './watchlistShelves';

interface WatchlistScreenProps {
  server: SelectedServer;
  onOpen: (item: MediaItem) => void;
}

/** Seven posters fill the row at TV size, the shared grid count (KIT density). */
const SHELF_POSTER_PX = 113;
const READY_SIZE = { width: 472, height: 266 };
const cardFocusId = (key: string) => `watchlist-card-${key}`;

/**
 * Watchlist tab (W12): three shelves in order of usefulness. Ready to watch (wide cards, OK plays),
 * On its way (live state in words), On your server. One focus stop per title; Menu opens Details
 * and Remove. Up from the first shelf reaches Sort, then the tabs. Empty: the product sentence,
 * Browse, and a row of Trending posters where OK saves (and requests) with an Undo toast.
 */
export function WatchlistScreen({ server, onOpen }: WatchlistScreenProps) {
  const { catalog, serverApi, sessionStore } = useAppServices();
  const navigate = useNavigate();
  const toast = useToastController();
  const scrollRef = useRef<HTMLDivElement | null>(null);
  useReportScroll(scrollRef);
  const downloads = useDownloads(SCREEN_DOWNLOADS_REFRESH_MS);

  const [isLoading, setIsLoading] = useState(true);
  const [hasLoaded, setHasLoaded] = useState(false);
  const hasLoadedRef = useRef(false);
  const enrichedByKeyRef = useRef<Map<string, MediaItem>>(new Map());
  const lastFailureRef = useRef<unknown>(null);

  const [items, setItems] = useState<MediaItem[]>([]);
  const [sort, setSort] = useState<WatchlistSort>('saved');
  const [errorMessage, setErrorMessage] = useState<string | null>(null);
  const [retryingAvailability, setRetryingAvailability] = useState(false);
  const [suggestionsState, setSuggestionsState] = useState<'loading' | 'loaded' | 'failed'>('loading');
  const [suggestions, setSuggestions] = useState<MediaItem[]>([]);
  const [suggestionsRetry, setSuggestionsRetry] = useState(0);
  const [savingKeys, setSavingKeys] = useState<ReadonlySet<string>>(new Set());
  const [savedKeys, setSavedKeys] = useState<ReadonlySet<string>>(new Set());
  const [optionsItem, setOptionsItem] = useState<MediaItem | null>(null);
  const [sortSheetOpen, setSortSheetOpen] = useState(false);
  const [pinEmpty, setPinEmpty] = useState(false);
  const pendingFocusKeyRef = useRef<string | null>(null);

  useEffect(() => {
    document.title = 'Watchlist · Reelhouse';
  }, []);

  const load = useCallback(
    async (silent = false) => {
      if (!hasLoadedRef.current && !silent) {
        setIsLoading(true);
      }
      setErrorMessage(null);
      const startVersion = catalog.watchlistStore.getState().version;
      try {
        const fetched = await catalog.watchlist();
        const nextMap = new Map(enrichedByKeyRef.current);
        for (const item of fetched) {
          nextMap.set(watchlistCardKey(item), item);
        }
        enrichedByKeyRef.current = nextMap;
        const latestSnapshot = catalog.watchlistStore.getState();
        if (latestSnapshot.version !== startVersion) {
          const merged = latestSnapshot.items.map((raw) => {
            const cached = nextMap.get(watchlistCardKey(raw));
            return cached
              ? { ...cached, onWatchlist: true, watchlistedAt: raw.watchlistedAt ?? cached.watchlistedAt }
              : raw;
          });
          setItems(merged);
        } else {
          setItems(fetched);
        }
        hasLoadedRef.current = true;
        setHasLoaded(true);
        setIsLoading(false);
        setErrorMessage(null);
      } catch {
        setIsLoading(false);
        if (!hasLoadedRef.current) {
          setErrorMessage(watchlistCopy.loadFailed);
        }
      }
    },
    [catalog],
  );

  // Initial load per server without mount-refetch loop.
  useEffect(() => {
    hasLoadedRef.current = false;
    enrichedByKeyRef.current = new Map();
    setHasLoaded(false);
    setItems([]);
    void load();
  }, [load, server.id]);

  useEffect(() => {
    const controller = new AbortController();
    setSuggestionsState('loading');
    void catalog
      .trending(controller.signal)
      .then((trending) => {
        if (!controller.signal.aborted) {
          setSuggestions(selectWatchlistSuggestions(trending, SUGGESTION_COUNT));
          setSuggestionsState('loaded');
        }
      })
      .catch(() => {
        if (!controller.signal.aborted) {
          setSuggestions([]);
          setSuggestionsState('failed');
        }
      });
    return () => controller.abort();
  }, [catalog, server.id, suggestionsRetry]);

  // Observe WatchlistStore for instant cross-screen saves and delayed-commit removals.
  useEffect(() => {
    const applySnapshot = (snapshot: WatchlistSnapshot) => {
      if (!snapshot.loaded && snapshot.items.length === 0 && !hasLoadedRef.current) return;
      let needsEnrich = false;
      const merged = snapshot.items.map((raw) => {
        const key = watchlistCardKey(raw);
        const cached = enrichedByKeyRef.current.get(key);
        if (cached) {
          return {
            ...cached,
            onWatchlist: true,
            watchlistedAt: raw.watchlistedAt ?? cached.watchlistedAt,
          };
        }
        needsEnrich = true;
        return raw;
      });
      setItems(merged);
      if (snapshot.loaded) {
        hasLoadedRef.current = true;
        setHasLoaded(true);
        setIsLoading(false);
      }
      if (needsEnrich) {
        void load(true);
      }
    };

    applySnapshot(catalog.watchlistStore.getState());
    return catalog.watchlistStore.subscribe(applySnapshot);
  }, [catalog, load]);

  // Surface delayed-commit removal failures as assertive toasts with Retry.
  useEffect(() => {
    return catalog.mutations.subscribe((mutationState) => {
      const failure = mutationState.failure;
      if (
        failure &&
        failure.action.kind === 'removeWatchlist' &&
        failure.error !== lastFailureRef.current
      ) {
        lastFailureRef.current = failure.error;
        toast.show(watchlistCopy.removeFailed, {
          actionLabel: Vocabulary.RETRY,
          onAction: () => {
            catalog.mutations.retry();
          },
          assertive: true,
        });
      } else if (!failure) {
        lastFailureRef.current = null;
      }
    });
  }, [catalog, toast]);

  const groups = useMemo(() => groupWatchlistItems(items, sort), [items, sort]);
  const nowEpochSec = useMemo(() => Math.floor(Date.now() / 1000), [items]);
  const shelves = useMemo(() => watchlistShelves(groups, nowEpochSec), [groups, nowEpochSec]);
  const orderedKeys = useMemo(() => shelvesOrderedKeys(shelves), [shelves]);
  const watchlistKeys = useMemo(() => new Set(items.map(watchlistCardKey)), [items]);
  const downloadItems = downloads?.kind === 'loaded' ? downloads.snapshot.items : [];
  const isEmpty = hasLoaded && orderedKeys.length === 0 && !errorMessage;
  // The empty state stays while you save suggestions from it; the shelves show on the next visit.
  useEffect(() => { if (isEmpty) setPinEmpty(true); }, [isEmpty]);
  const showEmpty = !isLoading && !errorMessage && (isEmpty || (pinEmpty && savedKeys.size > 0));

  useEffect(() => {
    const pendingKey = pendingFocusKeyRef.current;
    if (!pendingKey) return;
    const target = document.querySelector<HTMLElement>(`[data-focus-id="${CSS.escape(cardFocusId(pendingKey))}"]`);
    if (target) {
      pendingFocusKeyRef.current = null;
      focusElement(target);
    } else if (showEmpty) {
      pendingFocusKeyRef.current = null;
      focusElement(document.querySelector<HTMLElement>('[data-focus-id="watchlist-browse"]'), { scroll: false });
    }
  }, [orderedKeys, showEmpty, savedKeys]);

  useEffect(() => {
    if (isLoading || isTopTabsFocused() || pendingFocusKeyRef.current) return;
    if (errorMessage) {
      focusElement(document.querySelector<HTMLElement>('[data-focus-id="watchlist-retry"]'), { scroll: false });
    } else if (showEmpty) {
      focusElement(document.querySelector<HTMLElement>('[data-focus-id="watchlist-browse"]'), { scroll: false });
    } else if (orderedKeys.length > 0) {
      const routeKey = window.location.pathname + window.location.search;
      if (!restoreRouteFocus(routeKey)) {
        focusElement(document.querySelector<HTMLElement>('.wl-row [data-focusable="true"]'), { scroll: false });
      }
    }
    // Only when the view kind changes, not on every poll.
  }, [isLoading, showEmpty, errorMessage, orderedKeys.length > 0]);

  const handleRemove = useCallback(
    (item: MediaItem) => {
      const removedKey = watchlistCardKey(item);
      pendingFocusKeyRef.current = nextFocusKeyAfterRemoval(orderedKeys, removedKey);
      setOptionsItem(null);
      void catalog.mutations.enqueue({ kind: 'removeWatchlist', item });
      toast.show(Vocabulary.TOAST_WATCHLIST_REMOVED, {
        actionLabel: Vocabulary.UNDO,
        onAction: () => {
          pendingFocusKeyRef.current = removedKey;
          catalog.mutations.undo();
        },
      });
    },
    [catalog, orderedKeys, toast],
  );

  const handleRetryAvailability = useCallback(async () => {
    const sample = groups.unknown[0];
    if (!sample || retryingAvailability) return;
    setRetryingAvailability(true);
    try {
      await catalog.availability(sample, true);
      await load(true);
    } finally {
      setRetryingAvailability(false);
    }
  }, [catalog, groups.unknown, load, retryingAvailability]);

  // Movies play their library key; shows resolve their next episode first, else open the show page.
  const playRequestRef = useRef<AbortController | null>(null);
  useEffect(() => () => playRequestRef.current?.abort(), [server.id]);
  const playItem = useCallback(
    async (item: MediaItem, libKey: string) => {
      if (!watchlistNeedsEpisode(item)) {
        navigate(playPath(libKey));
        return;
      }
      if (playRequestRef.current && !playRequestRef.current.signal.aborted) return;
      const controller = new AbortController();
      playRequestRef.current = controller;
      try {
        const clientId = sessionStore.getOrCreateClientId();
        const seasons = await serverApi
          .fetchShowEpisodes(server, clientId, libKey, controller.signal)
          .catch(() => null);
        if (controller.signal.aborted) return;
        const target = seasons ? watchlistShowPlayTarget(seasons) : null;
        if (target) navigate(playPath(target.ratingKey, { fromStart: target.fromStart }));
        else onOpen(item);
      } finally {
        if (playRequestRef.current === controller) playRequestRef.current = null;
      }
    },
    [navigate, onOpen, server, serverApi, sessionStore],
  );

  const undoSave = useCallback(
    async (item: MediaItem) => {
      const key = watchlistCardKey(item);
      setSavedKeys((prev) => {
        const next = new Set(prev);
        next.delete(key);
        return next;
      });
      pendingFocusKeyRef.current = key;
      await catalog.removeFromWatchlist(item).catch(() => undefined);
      await load(true);
    },
    [catalog, load],
  );

  const handleSaveSuggestion = useCallback(
    async (item: MediaItem) => {
      const key = watchlistCardKey(item);
      if (savingKeys.has(key)) return;
      setSavingKeys((prev) => new Set(prev).add(key));
      try {
        await catalog.addToWatchlist(item);
        setSavedKeys((prev) => new Set(prev).add(key));
        toast.show(watchlistCopy.savedToast(itemPrimaryTitle(item), suggestionMaybeOnServer(item)), {
          actionLabel: Vocabulary.UNDO,
          onAction: () => void undoSave(item),
        });
        await load(true);
      } catch {
        toast.show(watchlistCopy.saveFailed, { assertive: true });
      } finally {
        setSavingKeys((prev) => {
          const next = new Set(prev);
          next.delete(key);
          return next;
        });
      }
    },
    [catalog, load, savingKeys, toast, undoSave],
  );

  const titleRunner = useTitleActionRunner(catalog, toast);
  const sheetOptions = useMemo<OptionItem[]>(() => {
    if (!optionsItem) return [];
    const target = optionsItem;
    const close = () => setOptionsItem(null);
    // Shows resolve their next episode first, so Watchlist keeps its own Play row (R5-HOLD).
    const libKey = itemLibraryRatingKey(target);
    const play: OptionItem[] = libKey
      ? [{ id: 'play', label: Vocabulary.PLAY, icon: <PlayIcon />, onClick: () => { close(); void playItem(target, libKey); } }]
      : [];
    const saved = !showEmpty || savedKeys.has(watchlistCardKey(target));
    // The empty state's suggestions save here; removing a saved one stays on its Undo toast.
    const actions = titleActions(target, saved ? 'member' : 'notMember', { canPlay: false })
      .filter((action) => !(showEmpty && action === 'removeFromWatchlist'));
    return [...play, ...titleActionOptions(actions, (action) => {
      if (action === 'removeFromWatchlist') return handleRemove(target);
      close();
      if (action === 'open') return onOpen(target);
      if (action === 'addToWatchlist') return void handleSaveSuggestion(target);
      const effect = titleActionEffect(action, target);
      if (effect?.kind === 'mutate') titleRunner.mutate(effect.mutation, action);
    })];
  }, [handleRemove, handleSaveSuggestion, onOpen, optionsItem, playItem, savedKeys, showEmpty, titleRunner]);

  const posterUrl = (item: MediaItem) =>
    buildTranscodePhotoUrl(server.baseUrl, item.posterPath, server.accessToken, SHELF_POSTER_PX * 2, SHELF_POSTER_PX * 3);

  return (
    <div className="tab-screen" data-focus-content="true">
      <div ref={scrollRef} className="tab-scroll-area watchlist-scroll" data-scroll-vertical="true">
        {isLoading ? (
          <div className="watchlist-loading">
            <SkeletonGroup>
              <SkeletonPosterGrid count={14} />
            </SkeletonGroup>
          </div>
        ) : errorMessage ? (
          <div className="watchlist-message-block" role="alert" aria-live="assertive">
            <p className="t-body-large watchlist-muted-copy">{errorMessage}</p>
            <KitButton
              label={Vocabulary.RETRY}
              variant="primary"
              focusId="watchlist-retry"
              upTarget="selected-tab"
              onClick={() => void load()}
            />
          </div>
        ) : showEmpty ? (
          <WatchlistEmpty
            suggestionsState={suggestionsState}
            suggestions={suggestions}
            isSaved={(item) => {
              const key = watchlistCardKey(item);
              return savedKeys.has(key) || watchlistKeys.has(key);
            }}
            posterUrl={posterUrl}
            onBrowse={() => navigate('/browse')}
            onRetry={() => setSuggestionsRetry((c) => c + 1)}
            onSuggestion={(item, saved) => (saved ? onOpen(item) : void handleSaveSuggestion(item))}
            onOptions={setOptionsItem}
          />
        ) : (
          <div className="watchlist-body">
            <div className="watchlist-toolbar">
              <h1 className="t-headline-medium">{watchlistCopy.title}</h1>
              <span className="wl-count">{watchlistCopy.savedCount(shelvesTotal(shelves))}</span>
              <Chip
                label={watchlistSortChipLabel(sort, groups.hasTimestamps)}
                selected={false}
                trailingIcon={<ChevronDownIcon />}
                focusId="watchlist-sort-btn"
                onClick={() => setSortSheetOpen(true)}
              />
            </div>

            {shelves.ready.length > 0 && (
              <Shelf id="ready" title={watchlistCopy.shelfReady} note={watchlistCopy.arrivedCount(shelves.ready.length)}
                wide>
                {shelves.ready.map((item) => {
                  const key = watchlistCardKey(item);
                  return (
                    <ReadyCard key={key} item={item} server={server} focusId={cardFocusId(key)}
                      why={arrivedLine(item, nowEpochSec)}
                      onPlay={() => {
                        const libKey = itemLibraryRatingKey(item);
                        if (libKey) void playItem(item, libKey);
                        else onOpen(item);
                      }}
                      onOptions={() => setOptionsItem(item)} />
                  );
                })}
              </Shelf>
            )}

            {shelves.onItsWay.length > 0 && (
              <Shelf id="way" title={watchlistCopy.shelfOnItsWay} note={watchlistCopy.onItsWayCount(shelves.onItsWay.length)}
                action={groups.unknown.length > 0 ? (
                  <KitButton
                    label={retryingAvailability ? Vocabulary.CHECKING_YOUR_SERVER : Vocabulary.RETRY}
                    disabled={retryingAvailability}
                    focusId="watchlist-unknown-retry"
                    onClick={() => void handleRetryAvailability()}
                  />
                ) : null}>
                {shelves.onItsWay.map((item) => {
                  const key = watchlistCardKey(item);
                  const status = watchlistStatus(item, downloadFor(item, downloadItems), Date.now());
                  return (
                    <div key={key} className="wl-way-card">
                      <PosterCard
                        title={itemPrimaryTitle(item)}
                        subtitle={[status.label, status.detail].filter(Boolean).join(', ')}
                        imageUrl={posterUrl(item)}
                        widthPx={SHELF_POSTER_PX}
                        showCaption={false}
                        focusId={cardFocusId(key)}
                        onClick={() => onOpen(item)}
                        onOptions={() => setOptionsItem(item)}
                      />
                      {status.progress != null && (
                        <span className={`dl-bar wl-bar is-${status.tone}`} aria-hidden="true">
                          <i style={{ transform: `scaleX(${status.progress})` }} />
                        </span>
                      )}
                      <span className={`wl-st is-${status.tone}`} aria-hidden="true">{status.label}</span>
                      <span className="wl-st-detail" aria-hidden="true">{status.detail ?? ''}</span>
                    </div>
                  );
                })}
              </Shelf>
            )}

            {shelves.onServer.length > 0 && (
              <Shelf id="server" title={watchlistCopy.shelfOnServer} note={String(shelves.onServer.length)}>
                {shelves.onServer.map((item) => {
                  const key = watchlistCardKey(item);
                  return (
                    <PosterCard
                      key={key}
                      title={itemPrimaryTitle(item)}
                      subtitle={item.year ? String(item.year) : null}
                      imageUrl={posterUrl(item)}
                      widthPx={SHELF_POSTER_PX}
                      showCaption={false}
                      watched={itemWatchState(item).kind === 'watched'}
                      progressFraction={itemProgressFraction(item)}
                      focusId={cardFocusId(key)}
                      onClick={() => onOpen(item)}
                      onOptions={() => setOptionsItem(item)}
                    />
                  );
                })}
              </Shelf>
            )}
          </div>
        )}
      </div>

      <OptionsSheet
        open={optionsItem !== null}
        title={optionsItem ? itemPrimaryTitle(optionsItem) : ''}
        subtitle={optionsItem?.year ? String(optionsItem.year) : null}
        options={sheetOptions}
        onDismiss={() => setOptionsItem(null)}
      />

      <OptionsSheet
        open={sortSheetOpen}
        title={watchlistCopy.sortTitle}
        options={(['saved', 'title'] as const).map((id) => ({
          id,
          label: watchlistSortOptionLabel(id, groups.hasTimestamps),
          applied: sort === id,
          onClick: () => {
            setSortSheetOpen(false);
            setSort(id);
          },
        }))}
        onDismiss={() => setSortSheetOpen(false)}
      />

      <ToastHost controller={toast} />
    </div>
  );
}

/** A shelf: title, a quiet note, an optional action, then one row of cards. */
function Shelf({ id, title, note, action, wide = false, children }: {
  id: string;
  title: string;
  note: string | null;
  action?: ReactNode;
  wide?: boolean;
  children: ReactNode;
}) {
  return (
    <section className="wl-shelf" aria-label={title}>
      <div className="wl-shelf-head">
        <h2 className="t-title-large">{title}</h2>
        {note && <span className="wl-note">{note}</span>}
        {action}
      </div>
      <div className={`horizontal-row wl-row${wide ? ' is-wide' : ''}`} data-focus-row={`watchlist-${id}`} data-scroll-row="true">
        {children}
      </div>
    </section>
  );
}

/** Ready to watch: wide art card, title and why it is here; Play shows inside the focused card. */
function ReadyCard({ item, server, focusId, why, onPlay, onOptions }: {
  item: MediaItem;
  server: SelectedServer;
  focusId: string;
  why: string | null;
  onPlay: () => void;
  onOptions: () => void;
}) {
  const ref = useRef<HTMLButtonElement>(null);
  useEffect(() => {
    const el = ref.current;
    if (!el) return;
    el.addEventListener('reelhouse:open-options', onOptions);
    return () => el.removeEventListener('reelhouse:open-options', onOptions);
  }, [onOptions]);
  const title = itemPrimaryTitle(item);
  const art = buildTranscodePhotoUrl(server.baseUrl, item.artPath ?? item.posterPath, server.accessToken,
    READY_SIZE.width, READY_SIZE.height);
  return (
    <button ref={ref} type="button" className="media-card-frame wl-ready" data-focusable="true" data-focus-id={focusId}
      data-has-options="true" aria-label={[title, why, Vocabulary.PLAY].filter(Boolean).join(', ')}
      onPointerMove={trackPointerHover} onClick={onPlay}
      onContextMenu={(e) => { e.preventDefault(); onOptions(); }}>
      {art && <img src={art} alt="" loading="lazy" decoding="async" className="wl-ready-art" />}
      <span className="wl-ready-shade" aria-hidden="true" />
      <span className="wl-ready-copy" aria-hidden="true">
        <span className="wl-ready-title">{title}</span>
        {why && <span className="wl-ready-why">{why}</span>}
      </span>
      <span className="wl-ready-play" aria-hidden="true"><PlayIcon />{Vocabulary.PLAY}</span>
    </button>
  );
}

function WatchlistEmpty({ suggestionsState, suggestions, isSaved, posterUrl, onBrowse, onRetry, onSuggestion, onOptions }: {
  suggestionsState: 'loading' | 'loaded' | 'failed';
  suggestions: readonly MediaItem[];
  isSaved: (item: MediaItem) => boolean;
  posterUrl: (item: MediaItem) => string | null;
  onBrowse: () => void;
  onRetry: () => void;
  onSuggestion: (item: MediaItem, saved: boolean) => void;
  onOptions: (item: MediaItem) => void;
}) {
  const allMissing = suggestions.length > 0 && suggestions.every((item) => !suggestionMaybeOnServer(item));
  return (
    <div className="watchlist-empty-block">
      <div className="watchlist-empty-header">
        <h1 className="wl-empty-title">{watchlistCopy.emptyTitle}</h1>
        <p className="wl-empty-line">{watchlistCopy.emptyLine}</p>
        <div className="watchlist-empty-cta">
          <KitButton label={watchlistCopy.browse} icon={<BrowseIcon />} focusId="watchlist-browse" upTarget="selected-tab"
            onClick={onBrowse} />
        </div>
      </div>

      <section className="watchlist-suggestions" aria-label={watchlistCopy.trending}>
        <div className="wl-shelf-head">
          <h2 className="t-title-large">{watchlistCopy.trending}</h2>
          {suggestionsState === 'loaded' && suggestions.length > 0 && (
            <span className="wl-note wl-note-icon">
              <CloudIcon />
              {allMissing ? `${Vocabulary.GROUP_NOT_ON_YOUR_SERVER} · ${watchlistCopy.trendingNote}` : watchlistCopy.trendingNoteMixed}
            </span>
          )}
        </div>
        {suggestionsState === 'loading' ? (
          <SkeletonGroup>
            <div className="wl-suggestions">
              {Array.from({ length: SUGGESTION_COUNT }, (_, i) => (
                <SkeletonBlock key={i} width={`calc(${SHELF_POSTER_PX} * var(--u))`} height={`calc(${SHELF_POSTER_PX * 1.5} * var(--u))`}
                  radius="var(--r-card)" />
              ))}
            </div>
          </SkeletonGroup>
        ) : suggestionsState === 'failed' ? (
          <div className="watchlist-suggestions-error-row" role="alert" aria-live="assertive">
            <span className="t-body-large watchlist-muted-copy">{watchlistCopy.suggestionsFailed}</span>
            <KitButton label={Vocabulary.RETRY} focusId="watchlist-suggestions-retry" onClick={onRetry} />
          </div>
        ) : (
          // No button under a card: Right always moves to the next poster (known bug [97]).
          <div className="wl-suggestions" data-focus-row="watchlist-suggestions">
            {suggestions.map((item) => {
              const key = watchlistCardKey(item);
              const saved = isSaved(item);
              return (
                <PosterCard
                  key={key}
                  title={itemPrimaryTitle(item)}
                  imageUrl={posterUrl(item)}
                  widthPx={SHELF_POSTER_PX}
                  titleLines={1}
                  notOnServer={item.availability.kind === 'notInLibrary'}
                  badgeLabel={saved ? watchlistCopy.saved : null}
                  focusId={cardFocusId(key)}
                  onClick={() => onSuggestion(item, saved)}
                  onOptions={() => onOptions(item)}
                />
              );
            })}
          </div>
        )}
      </section>
    </div>
  );
}
