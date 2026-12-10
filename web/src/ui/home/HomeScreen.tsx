import {
  Fragment, useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState, useSyncExternalStore,
} from 'react';
import { useNavigate, useNavigationType } from 'react-router-dom';
import { HOME_CONTINUE_SIZE } from '../../data/homeSnapshotStore';
import {
  itemPrimaryTitle, itemProgressFraction, itemWatchState,
  type MediaItem, type SelectedServer,
} from '../../data/plexModels';
import { ROW_CONTINUE_WATCHING } from '../../data/plexServerApi';
import { selectContinueEpisode } from '../../data/plexShow';
import type { LibraryMutation } from '../../data/reelhouseContracts';
import { scopeFingerprint } from '../../data/sessionStore';
import { focusElement, isTopTabsFocused } from '../../nav/spatialNav';
import { prefersReducedMotion } from '../kit/reducedMotion';
import { playPath } from '../../nav/routes';
import { useAppServices } from '../../services/appServices';
import { GenreTile } from '../components/BadgeComponents';
import { useGenreRowArtwork } from '../components/useGenreRowArtwork';
import { KitButton } from '../kit/Controls';
import { LandscapeCard, PosterCard } from '../kit/MediaCard';
import { SkeletonGroup, SkeletonLandscapeRow } from '../kit/Loading';
import { StartOverIcon } from '../kit/Icons';
import { TitleActionsSheet, useTitleActionRunner, type TitleActionRunner } from '../kit/TitleActionsSheet';
import { TitleActionsCopy, mutationFailed } from '../kit/titleActions';
import { PosterRow } from '../kit/PosterRow';
import { ToastHost, useToastController } from '../kit/Toast';
import { Vocabulary, formatEpisodeJoined } from '../kit/vocabulary';
import { useReportScroll } from '../shellContext';
import { assembleHomeRows, homeCardBadgeLabel, type HomeGenre, type HomeRow } from './homeRows';
import {
  BAND_RESUME_FOCUS_KEY, BAND_SIZE, bandFocusKey, bandHero, bandResume, emptyBand, homeEpisodeCode, homeHero,
  homeHeroes, homeTimeLeft, playableKey, tonightBand, withoutBandResume, type BandCard,
} from './tonightBand';
import { HomeContinueCard, TonightBandView } from './TonightBand';
import { onBandDown } from './bandDown';
import { HomeHeroView } from './HomeHero';
import { bestDownloadMatch } from '../../data/downloads';
import { DownloadsHomeRow, ROW_DOWNLOADS, useHomeDownloads } from '../downloads/DownloadsHomeRow';
import { homeArtUrl, useHomeData } from './useHomeData';

interface HomeScreenProps {
  server: SelectedServer;
  authToken: string;
  modalOpen?: boolean;
  onOpen: (item: MediaItem) => void;
  onSwitchServer: () => void;
  onOpenDownloads?: () => void;
}

interface HomeAnchor { id: string; top: number; left: number }

/** A focused row sits this far down the page (just under the hero text), as on TV `heroGeometry`. */
const HOME_ROW_LINE = 0.47;
/** Scrolled past this, Home is "in the rows" (band hidden, hero text raised, tabs away). */
const IN_ROWS_SCROLL_PX = 24;
/** A row counts as above the focused one (and fades) once its top is this far past the line. */
const ROW_ABOVE_SLACK_PX = 24;
interface HomeMemory {
  scope: string;
  anchor: HomeAnchor | null;
  removed: Set<string>;
  detachCommits?: () => void;
}

let homeMemory: HomeMemory | undefined;

export function HomeScreen(props: HomeScreenProps) {
  const scope = `${scopeFingerprint(props.authToken)}-${encodeURIComponent(props.server.id)}`;
  return <ScopedHome key={scope} scope={scope} {...props} />;
}

function ScopedHome({
  scope, server, authToken, modalOpen = false, onOpen, onSwitchServer, onOpenDownloads,
}: HomeScreenProps & { scope: string }) {
  const { catalog, serverApi, sessionStore } = useAppServices();
  const navigate = useNavigate();
  const navigationType = useNavigationType();
  const toast = useToastController();
  const [memory] = useState(() => {
    if (homeMemory?.scope === scope) return homeMemory;
    homeMemory = { scope, anchor: null, removed: new Set() };
    return homeMemory;
  });
  const { activeServer, snapshot, loading, error, banner, refresh, forgetContinue } =
    useHomeData(server, authToken, memory.removed);
  const { requestGenreArt, getGenreImageUrl } = useGenreRowArtwork(activeServer, 'home-genres');
  const getMutations = useCallback(() => catalog.mutations.getState(), [catalog]);
  const subscribeMutations = useCallback((notify: () => void) => catalog.mutations.subscribe(notify), [catalog]);
  const mutations = useSyncExternalStore(subscribeMutations, getMutations);
  useEffect(() => {
    if (memory.detachCommits) return;
    let commitSequence = catalog.mutations.getState().committed?.sequence;
    const detachQueue = catalog.mutations.subscribe((state) => {
      const commit = state.committed;
      if (!commit || commit.sequence === commitSequence) return;
      commitSequence = commit.sequence;
      const session = sessionStore.getState();
      if (session.authToken !== authToken || session.selectedServer?.id !== server.id ||
        commit.serverId !== server.id || commit.action.kind !== 'removeContinueWatching') return;
      memory.removed.add(commit.action.key);
    });
    const detachScope = sessionStore.subscribe((session) => {
      if (session.authToken !== authToken || session.selectedServer?.id !== server.id) {
        memory.detachCommits?.();
        if (homeMemory === memory) homeMemory = undefined;
      }
    });
    memory.detachCommits = () => {
      detachQueue();
      detachScope();
      memory.detachCommits = undefined;
    };
  }, [authToken, catalog, memory, server.id, sessionStore]);

  const [options, setOptions] = useState<{ item: MediaItem; index: number; continueWatching: boolean } | null>(null);
  const [focusPending, setFocusPending] = useState(true);
  const continueItems = useMemo(() => {
    const raw = snapshot.libraryRows.find((row) => row.id === ROW_CONTINUE_WATCHING)?.items ?? [];
    return catalog.applyMutationOverlay(raw.filter((item) => !memory.removed.has(item.ratingKey)), ROW_CONTINUE_WATCHING);
    // The queue state invalidates the overlay even when the snapshot does not change.
  }, [catalog, memory, mutations, snapshot]);
  const assembledRows = useMemo(() => snapshot.libraryRows.length === 0 ? [] : assembleHomeRows({
    ...snapshot,
    libraryRows: snapshot.libraryRows.map((row) => row.id !== ROW_CONTINUE_WATCHING
      ? row : { ...row, items: continueItems }),
  }), [snapshot, continueItems]);
  const band = useMemo(() => loading ? emptyBand : tonightBand(assembledRows, Math.floor(Date.now() / 1000)),
    [loading, assembledRows]);
  // The band's resume card is not repeated in Continue Watching (H1).
  const rows = useMemo(() => withoutBandResume(assembledRows, band), [assembledRows, band]);
  const shownContinue = useMemo(() => {
    const row = rows.find((candidate) => candidate.id === ROW_CONTINUE_WATCHING);
    return row?.type === 'media' ? row.row.items : [];
  }, [rows]);
  const hasBand = band.cards.length > 0;
  const pageRef = useRef<HTMLDivElement>(null);
  const scopedFocusId = useCallback((rowId: string, key: string) => `${scope}-${rowId}-${key}`, [scope]);
  useReportScroll(pageRef);
  const [restoreAnchor] = useState(() => navigationType === 'POP' ? memory.anchor : null);
  const capturing = useRef(!restoreAnchor);
  const focusId = scopedFocusId;
  const firstFocusId = focusId('band', band.cards[0] ? bandFocusKey(band.cards[0]) : BAND_RESUME_FOCUS_KEY);

  const findFocus = useCallback((id: string | undefined) => id
    ? pageRef.current?.querySelector<HTMLElement>(`[data-focus-id="${CSS.escape(id)}"]`) ?? null
    : null, []);
  const focusFirst = useCallback(() => focusElement(
    findFocus(firstFocusId) ?? pageRef.current?.querySelector<HTMLElement>('[data-focusable="true"]') ?? null,
    { scroll: false },
  ), [findFocus, firstFocusId]);
  const captureAnchor = useCallback(() => {
    const root = pageRef.current;
    if (!root || !capturing.current) return;
    const active = document.activeElement as HTMLElement | null;
    if (!active || !root.contains(active)) return;
    const id = active.dataset.focusId;
    if (!id || active.closest('[data-focus-modal="true"]')) return;
    memory.anchor = {
      id, top: root.scrollTop,
      left: active.closest<HTMLElement>('[data-scroll-row="true"]')?.scrollLeft ?? 0,
    };
  }, [memory]);

  const restoreFocus = useCallback((anchor: HomeAnchor | null) => {
    const root = pageRef.current;
    const target = findFocus(anchor?.id);
    if (!root || !anchor || !target) return false;
    root.scrollTop = anchor.top;
    const row = target.closest<HTMLElement>('[data-scroll-row="true"]');
    if (row) row.scrollLeft = anchor.left;
    return focusElement(target, { scroll: false });
  }, [findFocus]);

  useLayoutEffect(() => {
    if (loading || modalOpen || !focusPending) return;
    if (restoreAnchor && restoreFocus(restoreAnchor)) {
      capturing.current = true;
      setFocusPending(false);
    } else if (!restoreAnchor || error) {
      capturing.current = true;
      if (!isTopTabsFocused() && !pageRef.current?.contains(document.activeElement)) focusFirst();
      setFocusPending(false);
    }
  }, [error, focusFirst, focusPending, loading, modalOpen, restoreAnchor, restoreFocus, rows, band]);

  useEffect(() => {
    if (!focusPending || loading || modalOpen) return;
    const timer = window.setTimeout(() => {
      capturing.current = true;
      if (!restoreFocus(restoreAnchor) && !isTopTabsFocused()) focusFirst();
      setFocusPending(false);
    }, 1600);
    return () => window.clearTimeout(timer);
  }, [focusFirst, focusPending, loading, modalOpen, restoreAnchor, restoreFocus]);

  const wasModal = useRef(false);
  useLayoutEffect(() => {
    const restore = wasModal.current && !modalOpen;
    wasModal.current = modalOpen;
    if (!restore) return;
    const anchor = memory.anchor;
    const frame = requestAnimationFrame(() => {
      // Leave focus alone when the shell put it in the header (cancelled server switch: the pill).
      if (document.activeElement?.closest('[data-focus-group="top-tabs"]')) return;
      restoreFocus(anchor);
    });
    return () => cancelAnimationFrame(frame);
  }, [memory, modalOpen, restoreFocus]);

  // Restore the nearest survivor as soon as the optimistic removal takes the card out of the row.
  // index is the card's place in the row as shown (-1: the band's resume card).
  const removeAnchor = useRef<{
    key: string; index: number; original: HomeAnchor | null; neighbor?: string; undoRequested?: boolean;
  } | null>(null);
  useLayoutEffect(() => {
    const removal = removeAnchor.current;
    if (!removal) return;
    const hasCard = continueItems.some((item) => item.ratingKey === removal.key);
    if (!hasCard && removal.neighbor === undefined) {
      const item = removal.index < 0 ? undefined : shownContinue[Math.min(removal.index, shownContinue.length - 1)];
      const neighbor = item ? focusId(ROW_CONTINUE_WATCHING, item.ratingKey) : firstFocusId;
      removal.neighbor = neighbor;
      if (!focusElement(findFocus(neighbor), { instant: true })) focusFirst();
    } else if (hasCard && (removal.neighbor !== undefined || removal.undoRequested)) {
      if (removal.undoRequested || document.activeElement === findFocus(removal.neighbor)) {
        restoreFocus(removal.original);
      }
      removeAnchor.current = null;
    } else if (memory.removed.has(removal.key)) {
      removeAnchor.current = null;
    }
  }, [continueItems, findFocus, firstFocusId, focusFirst, memory, restoreFocus, scope, shownContinue]);

  useEffect(() => {
    const existing = catalog.mutations.getState();
    let previous: typeof existing = { pending: null, inFlight: [], failure: null };
    let commitSequence = existing.committed?.sequence;
    let toastId: number | undefined;
    const update = (state: typeof previous) => {
      const session = sessionStore.getState();
      if (session.authToken !== authToken || session.selectedServer?.id !== server.id) return;
      const commit = state.committed;
      if (commit && commit.sequence !== commitSequence) {
        commitSequence = commit.sequence;
        if (commit.serverId === server.id && commit.action.kind === 'removeContinueWatching') {
          forgetContinue(commit.action.key);
        }
      }
      if (state.pending !== previous.pending) {
        toast.dismiss(toastId);
        const action = state.pending;
        if (action) {
          toastId = toast.show(action.kind === 'removeContinueWatching' ? TitleActionsCopy.REMOVED_CONTINUE
            : action.kind === 'removeWatchlist' ? TitleActionsCopy.REMOVED_WATCHLIST
              : action.watched ? TitleActionsCopy.MARKED_WATCHED : TitleActionsCopy.MARKED_UNWATCHED, {
            actionLabel: 'Undo', onAction: () => {
              const removal = removeAnchor.current;
              if (action.kind === 'removeContinueWatching' && removal?.key === action.key) {
                removal.undoRequested = true;
              }
              catalog.mutations.undo();
            },
          });
        }
      }
      if (state.failure && state.failure !== previous.failure) {
        toast.show(mutationFailed(state.failure.action), {
          actionLabel: 'Retry', onAction: () => { catalog.mutations.retry(); }, assertive: true,
        });
      }
      previous = state;
    };
    update(existing);
    return catalog.mutations.subscribe(update);
  }, [authToken, catalog, forgetContinue, server.id, sessionStore, toast]);

  const play = useCallback((key: string, fromStart = false) => {
    captureAnchor();
    catalog.mutations.cancelWatched(key);
    memory.removed.delete(key);
    navigate(playPath(key, { fromStart }));
  }, [captureAnchor, catalog, memory, navigate]);
  const open = useCallback((item: MediaItem) => { captureAnchor(); onOpen(item); }, [captureAnchor, onOpen]);
  const openDownloads = useCallback(() => { captureAnchor(); onOpenDownloads?.(); }, [captureAnchor, onOpenDownloads]);
  // The Downloading row sits right after Continue Watching (first when there is none).
  const downloads = useHomeDownloads();
  const downloadsAt = downloads.items.length > 0
    ? rows.findIndex((row) => row.id === ROW_CONTINUE_WATCHING) + 1 : -1;
  // Hero for whatever is focused: band and row cards by focus id, a download by its watchlist match.
  const heroes = useMemo(() => homeHeroes(band, rows, scopedFocusId), [band, rows, scopedFocusId]);
  const downloadsPrefix = scopedFocusId(ROW_DOWNLOADS, '');
  const resolveHero = useCallback((id: string) => {
    const known = heroes.get(id);
    if (known || !id.startsWith(downloadsPrefix)) return known ?? null;
    const download = downloads.items.find((item) => id === downloadsPrefix + item.id);
    const match = download ? bestDownloadMatch(download, downloads.watchlist) : null;
    return match ? homeHero(match, Vocabulary.DOWNLOADS_ROW) : null;
  }, [downloads, downloadsPrefix, heroes]);
  const fallbackHero = useMemo(() => {
    const first = band.cards[0];
    if (first) return bandHero(first);
    const row = rows.find((candidate) => candidate.type === 'media');
    const item = row?.type === 'media' ? row.row.items[0] : undefined;
    return row && item ? homeHero(item, row.title) : null;
  }, [band, rows]);
  const resumeCard = bandResume(band);
  const downloadsRow = (
    <DownloadsHomeRow key={ROW_DOWNLOADS} items={downloads.items} watchlist={downloads.watchlist} server={activeServer}
      focusId={(key) => focusId(ROW_DOWNLOADS, key)}
      onOpen={open} onOpenAll={openDownloads} />
  );

  const playRequest = useRef<AbortController | null>(null);
  useLayoutEffect(() => () => playRequest.current?.abort(), [band, modalOpen, options]);
  const playCard = async (card: BandCard) => {
    if (playRequest.current && !playRequest.current.signal.aborted) return;
    if (card.playKey) { play(card.playKey); return; }
    const controller = new AbortController();
    playRequest.current = controller;
    try {
      const clientId = sessionStore.getOrCreateClientId();
      const seasons = await serverApi.fetchShowEpisodes(activeServer, clientId, card.id, controller.signal);
      if (controller.signal.aborted) return;
      const preferred = card.detailEntry.seasonKey
        ? seasons.find((season) => season.metadata.ratingKey === card.detailEntry.seasonKey) : null;
      const episodes = preferred?.episodes ?? seasons.flatMap((season) => season.episodes);
      const target = selectContinueEpisode(episodes);
      if (target) play(target.episode.ratingKey, target.restartingShow);
      else toast.show('No playable episodes found', { assertive: true });
    } catch {
      if (!controller.signal.aborted) toast.show("Couldn't load episodes. Try again.", { assertive: true });
    } finally {
      if (playRequest.current === controller) playRequest.current = null;
    }
  };

  // Back from any row returns to the band's first card, then a second Back goes to the tabs
  // (H1 rule, same as TV). App dispatches 'reelhouse:back' on the focused element first.
  useEffect(() => {
    const page = pageRef.current;
    if (!page) return;
    const onBack = (event: Event) => {
      const target = event.target as HTMLElement | null;
      if (!hasBand || !target?.closest('[data-home-row="true"]')) return;
      const first = findFocus(firstFocusId);
      if (!first) return;
      event.preventDefault();
      focusElement(first, { scroll: false });
      page.scrollTo({ top: 0, behavior: prefersReducedMotion() ? 'auto' : 'smooth' });
    };
    page.addEventListener('reelhouse:back', onBack);
    return () => page.removeEventListener('reelhouse:back', onBack);
  }, [findFocus, firstFocusId, hasBand]);

  // Down from the band lands in the first row below it, never a row further down.
  useEffect(() => {
    const page = pageRef.current;
    if (!page) return;
    const onDirection = onBandDown(page);
    page.addEventListener('reelhouse:direction', onDirection);
    return () => page.removeEventListener('reelhouse:direction', onDirection);
  }, []);

  // Google TV header: Home owns its vertical scroll. A focused row scrolls up to sit just under the
  // hero text (HOME_ROW_LINE of the page height); focus back in the band brings the page to the top.
  useEffect(() => {
    const page = pageRef.current;
    if (!page) return;
    const onFocusIn = (event: FocusEvent) => {
      const target = event.target as HTMLElement | null;
      const behavior: ScrollBehavior = prefersReducedMotion() ? 'auto' : 'smooth';
      if (target?.closest('.home-band')) {
        if (page.scrollTop > 0) page.scrollTo({ top: 0, behavior });
        return;
      }
      const row = target?.closest<HTMLElement>('[data-home-row="true"]');
      if (!row) return;
      const top = Math.max(0, page.scrollTop + row.getBoundingClientRect().top - page.getBoundingClientRect().top -
        page.clientHeight * HOME_ROW_LINE);
      if (Math.abs(top - page.scrollTop) > 2) page.scrollTo({ top, behavior });
    };
    page.addEventListener('focusin', onFocusIn);
    return () => page.removeEventListener('focusin', onFocusIn);
  }, []);

  // In the rows: the band fades, the hero text rises a little, the tabs slide away (home.css), and
  // rows that scroll above the focused row fade out under the hero. DOM attributes only, so a scroll
  // never re-renders Home.
  useEffect(() => {
    const page = pageRef.current;
    if (!page) return;
    let frame = 0;
    const update = () => {
      frame = 0;
      page.dataset.inRows = page.scrollTop > IN_ROWS_SCROLL_PX ? 'true' : 'false';
      const line = page.getBoundingClientRect().top + page.clientHeight * HOME_ROW_LINE - ROW_ABOVE_SLACK_PX;
      page.querySelectorAll<HTMLElement>('[data-home-row="true"]').forEach((row) => {
        const above = row.getBoundingClientRect().top < line;
        if ((row.dataset.above === 'true') !== above) row.dataset.above = above ? 'true' : 'false';
      });
    };
    const onScroll = () => { if (!frame) frame = requestAnimationFrame(update); };
    update();
    page.addEventListener('scroll', onScroll, { passive: true });
    return () => {
      if (frame) cancelAnimationFrame(frame);
      page.removeEventListener('scroll', onScroll);
    };
  }, [loading, rows]);

  const dismissOptions = useCallback(() => setOptions(null), []);
  // Home's own queue listener above shows Undo / Retry, so sheet mutations only enqueue here.
  const sharedRunner = useTitleActionRunner(catalog, toast);
  const runner = useMemo<TitleActionRunner>(() => ({
    mutate: (action: LibraryMutation) => {
      void catalog.mutations.enqueue(action).catch(() => {
        removeAnchor.current = null;
        toast.show(mutationFailed(action), { assertive: true });
      });
    },
    addToWatchlist: sharedRunner.addToWatchlist,
  }), [catalog, sharedRunner, toast]);
  const optionsItem = options?.item;
  const optionKey = optionsItem && optionsItem.viewOffsetMs > 0 && options?.continueWatching ? playableKey(optionsItem) : null;
  const showOptions = (item: MediaItem, index: number, cardFocusId: string, continueWatching: boolean) => {
    focusElement(findFocus(cardFocusId), { scroll: false });
    captureAnchor();
    setOptions({ item, index, continueWatching });
  };

  return (
    <div ref={pageRef} className="home-screen" data-focus-content="true"
      data-focus-pending={focusPending ? 'true' : undefined}
      onFocusCapture={captureAnchor} onScroll={captureAnchor}>
      {!loading && (
        <HomeHeroView pageRef={pageRef} server={activeServer} resolve={resolveHero} fallback={fallbackHero}
          resume={resumeCard} resumeFocusId={resumeCard ? focusId('band', bandFocusKey(resumeCard)) : null}
          modalOpen={modalOpen || Boolean(options)} />
      )}
      {hasBand && (
        <TonightBandView band={band} server={activeServer} focusId={(key) => focusId('band', key)}
          onPlay={(card) => void playCard(card)} onOpen={open}
          onOptions={(card) => showOptions(card.item, -1, focusId('band', bandFocusKey(card)), card.resume)} />
      )}
      {loading ? (
        <SkeletonGroup className="home-loading">
          <div className="home-band-skeleton" aria-hidden="true">
            {Array.from({ length: BAND_SIZE }, (_, index) => (
              <div key={index} className={`skeleton-block${index === 0 ? ' is-resume' : ''}`} />
            ))}
          </div>
          <SkeletonLandscapeRow />
        </SkeletonGroup>
      ) : (
        <section className={`home-rows-area${hasBand ? '' : ' home-rows-no-band'}`} aria-label="Home rows">
          {banner && <p className="home-banner" role="status">{banner}</p>}
          {(error || (rows.length === 0 && !hasBand)) && (
            <div className="home-empty">
              <p>{error ?? `Nothing to show yet on ${activeServer.name}.`}</p>
              <div className="home-empty-actions" data-focus-row="home-error-actions">
                <KitButton label={error ? 'Retry' : 'Refresh'} focusId={error ? 'home-retry' : 'home-refresh'}
                  upTarget="selected-tab" onClick={() => void refresh(true)} />
                {error && <KitButton label="Switch server" focusId="home-switch-server" onClick={onSwitchServer} />}
              </div>
            </div>
          )}
          {rows.map((row, rowIndex) => (
            <Fragment key={row.id}>
            {rowIndex === downloadsAt && downloadsRow}
            <div data-home-row="true" className={row.id === ROW_CONTINUE_WATCHING ? 'home-continue' : undefined}>
              {row.type === 'genres' ? (
                <PosterRow title={row.title} items={row.genres} getKey={(genre) => `${genre.sectionId}-${genre.genreId}`}
                  rowId={row.id} variant="genres" renderItem={(genre: HomeGenre, index) => {
                    const key = `${genre.sectionId}-${genre.genreId}`;
                    return <GenreTile name={genre.title} index={index}
                      onClick={() => {
                        captureAnchor();
                        navigate(`/browse?section=${encodeURIComponent(genre.sectionId)}&genre=${encodeURIComponent(genre.genreId)}`);
                      }}
                      imageUrl={getGenreImageUrl(genre.sectionId, genre.genreId)} observeKey={key}
                      onVisible={() => requestGenreArt(genre.sectionId, genre.genreId, genre.title)}
                      focusId={focusId(row.id, key)} />;
                  }}
                />
              ) : (
                <HomeMediaRow row={row} server={activeServer} preload={rowIndex === 0}
                  focusId={(key) => focusId(row.id, key)}
                  onOpen={open} onPlay={play}
                  onOptions={(item, index) => showOptions(item, index, focusId(row.id, item.ratingKey),
                    row.id === ROW_CONTINUE_WATCHING)} />
              )}
            </div>
            </Fragment>
          ))}
          {downloadsAt === rows.length && rows.length > 0 && downloadsRow}
        </section>
      )}
      <TitleActionsSheet target={options} onClose={dismissOptions} onOpen={open} onPlay={play}
        toast={toast} runner={runner}
        subtitle={(item) => formatEpisodeJoined(homeEpisodeCode(item), homeTimeLeft(item))}
        extras={optionKey ? [{ id: 'start-over', label: Vocabulary.START_OVER, icon: <StartOverIcon />,
          onClick: () => { dismissOptions(); play(optionKey, true); } }] : undefined}
        beforeAction={(action, target) => {
          if (action === 'removeContinueWatching') {
            removeAnchor.current = { key: target.item.ratingKey, index: options?.index ?? 0, original: memory.anchor };
          }
        }}
      />
      <ToastHost controller={toast} />
    </div>
  );
}

function HomeMediaRow({ row, server, preload, focusId, upTarget, onOpen, onPlay, onOptions }: {
  row: Extract<HomeRow, { type: 'media' }>;
  server: SelectedServer;
  preload: boolean;
  focusId: (key: string) => string;
  upTarget?: string;
  onOpen: (item: MediaItem) => void;
  onPlay: (key: string) => void;
  onOptions: (item: MediaItem, index: number) => void;
}) {
  const landscape = row.row.cardStyle === 'LANDSCAPE_16_9';
  const continueWatching = row.id === ROW_CONTINUE_WATCHING;
  const rowRef = useRef<HTMLDivElement>(null);
  const [nearViewport, setNearViewport] = useState(false);
  useEffect(() => {
    const element = rowRef.current;
    if (preload || nearViewport || !element) return;
    const observer = new IntersectionObserver(([entry]) => {
      if (entry?.isIntersecting) setNearViewport(true);
    }, { rootMargin: '120px 0px' });
    observer.observe(element);
    return () => observer.disconnect();
  }, [nearViewport, preload]);
  const loadArt = preload || nearViewport;
  return (
    <div ref={rowRef}>
      <PosterRow title={row.title} items={row.row.items} getKey={(item) => item.ratingKey} rowId={row.id}
        variant={landscape ? 'landscape' : 'posters'} renderItem={(item, index) => {
          const key = continueWatching ? playableKey(item) : null;
          const subtitle = row.groupLabels?.get(item.ratingKey)
            ?? formatEpisodeJoined(homeEpisodeCode(item), item.type === 'episode' ? item.title : null);
          const common = {
            title: itemPrimaryTitle(item), subtitle, focusId: focusId(item.ratingKey), upTarget,
            watched: itemWatchState(item).kind === 'watched',
            progressFraction: itemProgressFraction(item),
            notOnServer: item.availability.kind === 'notInLibrary',
            onClick: () => key ? onPlay(key) : onOpen(item),
          };
          if (continueWatching) {
            return (
              <div className="home-landscape-card">
                <HomeContinueCard item={item} server={server} focusId={focusId(item.ratingKey)}
                  imageUrl={loadArt ? homeArtUrl(server, item.landscapePath, HOME_CONTINUE_SIZE) : null}
                  onClick={common.onClick} onOptions={() => onOptions(item, index)} />
              </div>
            );
          }
          return landscape ? (
            <div className="home-landscape-card">
              <LandscapeCard {...common} fluid imageUrl={loadArt ? homeArtUrl(server, item.landscapePath, HOME_CONTINUE_SIZE) : null}
                priority={continueWatching && index === 0}
                onOptions={() => onOptions(item, index)}
                timeLeftLabel={homeTimeLeft(item)} episodeCodeLabel={homeEpisodeCode(item)} />
            </div>
          ) : <PosterCard {...common} onOptions={() => onOptions(item, index)} imageUrl={loadArt ? homeArtUrl(server, item.posterPath, { width: 300, height: 450 }) : null}
            badgeLabel={homeCardBadgeLabel(item, row.kind, Math.floor(Date.now() / 1000))} />;
        }} />
    </div>
  );
}
