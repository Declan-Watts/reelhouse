import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import {
  buildTranscodePhotoUrl,
  itemDiscoverRatingKey,
  itemOpenRoute,
  metadataToMediaItem,
  NOT_IN_LIBRARY,
  type MediaItem,
  type PlexMetadataDto,
  type SelectedServer,
} from '../../data/plexModels';
import type { Membership, MutationState, WatchlistSnapshot } from '../../data/reelhouseContracts';
import { trailerGuidIdForMetadata } from '../../data/plexTrailers';
import { putSeed, toSeed, type TitleSeed } from '../../nav/entrySeeds';
import { detailPath } from '../../nav/routes';
import { focusElement } from '../../nav/spatialNav';
import { useAppServices } from '../../services/appServices';
import { PlexBackdrop } from '../components/PlexBackdrop';
import { BadgesRow } from '../kit/BadgesRow';
import { TITLE_PAGE_LOGO_TIMEOUT_MS, TitleArt } from '../kit/TitleArt';
import { KitButton } from '../kit/Controls';
import { CheckIcon, ChevronLeftIcon, CloudIcon, MoreIcon, PlusIcon } from '../kit/Icons';
import { PlexSpinner, SkeletonBlock, SkeletonGroup } from '../kit/Loading';
import type { OptionItem } from '../kit/OptionsSheet';
import { TitleActionsSheet } from '../kit/TitleActionsSheet';
import { ToastHost, useToastController } from '../kit/Toast';
import {
  availabilityLabel,
  formatRuntime,
  saveActionLabel,
  Vocabulary,
  type AvailabilityDisplayState,
} from '../kit/vocabulary';
import { DetailMetaLine } from '../detail/DetailScreen';
import { TitleCopy } from '../detail/titleCopy';
import {
  availableTitleTabs,
  extractTitleRatings,
  hasDetailsMetadata,
  resolveBackdropPath,
  resolveEffectiveActiveTab,
  titleDetailRows,
  type TitleTab,
} from '../detail/titleLogic';
import {
  CastPane,
  DetailsPane,
  DownloadIcon,
  MoreLikeThisPane,
  TitleIconAction,
  TitleMoreMenu,
  TitlePaneSwitch,
  TitleTabStrip,
  TrailerIcon,
} from '../detail/TitlePanes';
import { TrailerOverlay } from '../detail/TrailerOverlay';

interface TitleScreenProps {
  server: SelectedServer;
  authToken: string;
  discoverKey: string;
  seed?: TitleSeed;
}

function membershipFromSnapshot(snapshot: WatchlistSnapshot, key: string): Membership {
  if (snapshot.items.some((i) => itemDiscoverRatingKey(i) === key)) return 'member';
  return snapshot.loaded || snapshot.absentKeys.has(key) ? 'notMember' : 'unknown';
}

/**
 * Catalog-only title page (2A.6, CONCEPT 4.6 & 4.7).
 * Seeds immediately, resolves availability in place without blocking buttons,
 * and reads/writes Watchlist exclusively through WatchlistStore.
 */
export function TitleScreen({ server, authToken, discoverKey, seed }: TitleScreenProps) {
  const { discoverApi, catalog, sessionStore } = useAppServices();
  const navigate = useNavigate();
  const toast = useToastController();
  // Options key / context menu on a More like this poster opens the shared title sheet (R5-HOLD).
  const [titleSheet, setTitleSheet] = useState<MediaItem | null>(null);

  const scrollRef = useRef<HTMLElement | null>(null);
  const genRef = useRef(0);
  const abortRef = useRef<AbortController | null>(null);
  const hasInitialFocusRef = useRef(false);

  const [metadata, setMetadata] = useState<PlexMetadataDto | null>(null);
  const [availabilityState, setAvailabilityState] =
    useState<AvailabilityDisplayState>('unknown_pending');
  const [related, setRelated] = useState<MediaItem[]>([]);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [watchlistSnapshot, setWatchlistSnapshot] = useState<WatchlistSnapshot>(() =>
    catalog.watchlistStore.getState(),
  );
  const [isUpdatingWatchlist, setIsUpdatingWatchlist] = useState(false);
  const [mutationState, setMutationState] = useState<MutationState>(() =>
    catalog.mutations.getState(),
  );

  const [activeTab, setActiveTab] = useState<TitleTab>('cast');
  const [userPickedTab, setUserPickedTab] = useState(false);
  const [showMoreMenu, setShowMoreMenu] = useState(false);
  const [showTrailerOverlay, setShowTrailerOverlay] = useState(false);

  useEffect(() => {
    setWatchlistSnapshot(catalog.watchlistStore.getState());
    return catalog.watchlistStore.subscribe(setWatchlistSnapshot);
  }, [catalog]);

  useEffect(() => {
    setMutationState(catalog.mutations.getState());
    return catalog.mutations.subscribe(setMutationState);
  }, [catalog]);

  const lastFailureRef = useRef<MutationState['failure']>(null);
  useEffect(() => {
    const failure = mutationState.failure;
    if (!failure || failure === lastFailureRef.current) return;
    lastFailureRef.current = failure;
    if (failure.action.kind === 'removeWatchlist') {
      toast.show("Couldn't remove from your watchlist.", {
        actionLabel: Vocabulary.RETRY,
        onAction: () => {
          catalog.mutations.retry();
        },
        assertive: true,
      });
    }
  }, [mutationState.failure, catalog.mutations, toast]);

  const toDiscoverItem = useCallback(
    (dto: PlexMetadataDto): MediaItem => {
      const item = metadataToMediaItem(dto, NOT_IN_LIBRARY);
      const guid = item.guid?.trim() ? item.guid : `plex://${dto.type}/${discoverKey}`;
      return { ...item, guid };
    },
    [discoverKey],
  );

  const checkAvailability = useCallback(
    async (item: MediaItem, gen: number, forceRefresh: boolean) => {
      setAvailabilityState('unknown_pending');
      try {
        const result = await catalog.availability(item, forceRefresh);
        if (genRef.current !== gen) return;
        if (result.kind === 'available') {
          navigate(detailPath({ key: result.key }), { replace: true });
        } else if (result.kind === 'missing') {
          setAvailabilityState('missing');
        } else {
          setAvailabilityState('unknown_failed');
        }
      } catch {
        if (genRef.current !== gen) return;
        setAvailabilityState('unknown_failed');
      }
    },
    [catalog, navigate],
  );

  const refresh = useCallback(async () => {
    if (!discoverKey) {
      navigate('/', { replace: true });
      return;
    }
    abortRef.current?.abort();
    const controller = new AbortController();
    abortRef.current = controller;
    const { signal } = controller;
    const gen = ++genRef.current;

    setLoadError(null);
    try {
      const clientId = sessionStore.getOrCreateClientId();
      const loaded = await discoverApi.fetchTitle(authToken, clientId, discoverKey, signal);
      if (genRef.current !== gen || signal.aborted) return;

      const item = toDiscoverItem(loaded);
      const cachedAvail = await catalog.peekCachedAvailability(item);
      if (genRef.current !== gen || signal.aborted) return;
      if (cachedAvail?.kind === 'inLibrary') {
        navigate(detailPath({ key: cachedAvail.ratingKey }), { replace: true });
        return;
      }

      setMetadata(loaded);

      if (membershipFromSnapshot(catalog.watchlistStore.getState(), discoverKey) === 'unknown') {
        void catalog.membership(discoverKey).catch(() => {});
      }

      void catalog
        .related(item, signal)
        .then((rel) => {
          if (genRef.current === gen && !signal.aborted) setRelated(rel);
        })
        .catch(() => {});

      void checkAvailability(item, gen, false);
    } catch {
      if (genRef.current !== gen || signal.aborted) return;
      setLoadError('Could not load title details.');
    }
  }, [
    authToken,
    catalog,
    checkAvailability,
    discoverApi,
    discoverKey,
    navigate,
    sessionStore,
    toDiscoverItem,
  ]);

  useEffect(() => {
    setMetadata(null);
    setRelated([]);
    setLoadError(null);
    setAvailabilityState('unknown_pending');
    setUserPickedTab(false);
    hasInitialFocusRef.current = false;
    void refresh();
    return () => {
      abortRef.current?.abort();
    };
  }, [discoverKey, refresh]);

  const displayTitle = metadata?.title ?? seed?.title ?? '';

  useEffect(() => {
    if (displayTitle) document.title = `${displayTitle} · Reelhouse`;
    return () => {
      document.title = 'Reelhouse';
    };
  }, [displayTitle]);

  const tabs = useMemo(
    () =>
      availableTitleTabs({
        isShow: false,
        episodesLoading: false,
        hasSeasons: false,
        hasRelated: related.length > 0,
        hasCastOrCrew: Boolean(
          metadata &&
            ((metadata.roles?.length ?? 0) > 0 ||
              (metadata.directors?.length ?? 0) > 0 ||
              (metadata.writers?.length ?? 0) > 0),
        ),
        hasDetails: hasDetailsMetadata(metadata),
      }),
    [related.length, metadata],
  );

  const effectiveTab = resolveEffectiveActiveTab(activeTab, tabs);

  useEffect(() => {
    if (tabs.length === 0) return;
    if (!userPickedTab || !tabs.includes(activeTab)) {
      setActiveTab(tabs[0]!);
    }
  }, [tabs, userPickedTab, activeTab]);

  const anyOverlayOpen = showMoreMenu || showTrailerOverlay;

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

      if (
        e.key === 'ArrowDown' &&
        effectiveTab === 'details' &&
        active.closest('[data-focus-row="detail-tabs"]')
      ) {
        e.preventDefault();
        e.stopPropagation();
        return;
      }

      if (e.key !== 'Escape' && e.key !== 'Backspace') return;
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

  const handleOpenItem = useCallback(
    (nextItem: MediaItem) => {
      putSeed(toSeed(nextItem));
      navigate(itemOpenRoute(nextItem));
    },
    [navigate],
  );

  const membership = membershipFromSnapshot(watchlistSnapshot, discoverKey);
  const isSaved = membership === 'member';
  const watchlistPending = isUpdatingWatchlist || membership === 'unknown';

  // A disabled button cannot take focus, so initial focus is done only once it lands;
  // membership resolving (enabling the button) re-runs this if it missed.
  useEffect(() => {
    if (metadata && !hasInitialFocusRef.current) {
      const active = document.activeElement;
      if (active && active !== document.body) {
        hasInitialFocusRef.current = true;
        return;
      }
      const primary = document.querySelector<HTMLElement>('[data-focus-id="detail-primary"]');
      focusElement(primary, { scroll: false });
      hasInitialFocusRef.current = primary !== null && document.activeElement === primary;
    } else if (!metadata && !seed && loadError) {
      focusElement(document.querySelector<HTMLElement>('[data-focus-id="title-retry"]'), {
        scroll: false,
      });
    }
  }, [metadata, seed, loadError, watchlistPending]);

  const handleToggleWatchlist = useCallback(async () => {
    if (!metadata || isUpdatingWatchlist || membership === 'unknown') return;
    const item = toDiscoverItem(metadata);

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

    const savedToast =
      availabilityState === 'missing'
        ? Vocabulary.TOAST_DOWNLOAD_SAVED
        : Vocabulary.TOAST_WATCHLIST_SAVED;

    const pending = catalog.mutations.getState().pending;
    if (
      pending?.kind === 'removeWatchlist' &&
      (itemDiscoverRatingKey(pending.item) ?? pending.item.ratingKey) === discoverKey
    ) {
      catalog.mutations.undo();
      toast.show(savedToast);
      return;
    }

    setIsUpdatingWatchlist(true);
    try {
      await catalog.addToWatchlist(item);
      toast.show(savedToast);
    } catch {
      toast.show("Couldn't save to your watchlist. Try again.", { assertive: true });
    } finally {
      setIsUpdatingWatchlist(false);
    }
  }, [availabilityState, catalog, discoverKey, isUpdatingWatchlist, membership, metadata, toast, toDiscoverItem]);

  const moreOptions = useMemo<OptionItem[]>(
    () => [
      {
        id: 'check-server',
        label: TitleCopy.CHECK_SERVER_AGAIN,
        icon: <CloudIcon />,
        onClick: () => {
          setShowMoreMenu(false);
          if (metadata) void checkAvailability(toDiscoverItem(metadata), genRef.current, true);
        },
      },
    ],
    [checkAvailability, metadata, toDiscoverItem],
  );

  const closeMoreMenu = useCallback(() => setShowMoreMenu(false), []);

  if (!metadata && !seed && loadError) {
    return (
      <main className="detail-screen detail-screen-empty">
        <div className="detail-top-nav">
          <button type="button" className="title-back-mouse" onClick={handleBack}>
            <ChevronLeftIcon />
            <span>{TitleCopy.BACK}</span>
          </button>
        </div>
        <div className="detail-error-center">
          <div className="t-body-large">{loadError}</div>
          <KitButton
            label={Vocabulary.RETRY}
            variant="primary"
            focusId="title-retry"
            onClick={() => void refresh()}
          />
        </div>
      </main>
    );
  }

  const displayArtPath = resolveBackdropPath(
    metadata?.art,
    seed?.artPath,
    metadata?.thumb ?? metadata?.grandparentThumb,
    seed?.posterPath,
  );
  const displayLogoPath = metadata?.clearLogoPath ?? seed?.logoPath ?? null;
  const displayLogoUrl = buildTranscodePhotoUrl(server.baseUrl, displayLogoPath, server.accessToken, 720, 220);
  const phoneArtUrl = buildTranscodePhotoUrl(
    server.baseUrl,
    displayArtPath,
    server.accessToken,
    960,
    540,
  );
  const ratings = extractTitleRatings(metadata);
  const trailerGuidId = metadata ? trailerGuidIdForMetadata(metadata, discoverKey) : discoverKey;
  const missing = availabilityState === 'missing';
  const saveLabel = saveActionLabel(isSaved, !missing);
  const where = missing ? TitleCopy.NOT_ON_SERVER_WHERE : availabilityLabel(availabilityState);
  const detailRows = titleDetailRows(metadata, where);
  const synopsis = metadata?.summary?.trim() || seed?.summary?.trim() || '';

  return (
    <main ref={scrollRef} className="detail-screen title-t2" data-scroll-vertical="true">
      <div className="title-ambient-backdrop" aria-hidden="true" />
      <PlexBackdrop
        imagePath={displayArtPath}
        server={server}
        fadeEnd={1}
        trailerGuidId={trailerGuidId}
        trailerTargetKey={discoverKey}
        trailerActive={!anyOverlayOpen}
      />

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
        <section className="title-hero title-band" style={{ '--band': 0 } as React.CSSProperties} data-title-zone="actions">
          <TitleArt title={displayTitle} logoUrl={displayLogoUrl} logoKnown={Boolean(metadata)}
            className="title-hero-name" timeoutMs={TITLE_PAGE_LOGO_TIMEOUT_MS} />

          <div className="title-meta-with-status">
            <DetailMetaLine
              year={metadata?.year ?? seed?.year ?? null}
              contentRating={metadata?.contentRating}
              durationOrSeasons={formatRuntime(metadata?.duration ?? 0)}
              genres={(metadata?.genres ?? []).map((g) => g.tag).filter(Boolean).slice(0, 2)}
            />
            {/* Availability resolves in place; it never shifts the buttons. */}
            <span className="title-availability-row" role="status" aria-live="polite">
              <span className={`title-availability-pill${availabilityState === 'unknown_failed' ? ' is-error' : ''}`}>
                {availabilityState === 'unknown_pending' ? (
                  <PlexSpinner size={12} strokeWidth={2} label={Vocabulary.CHECKING_YOUR_SERVER} />
                ) : (
                  <CloudIcon />
                )}
                <span>{availabilityLabel(availabilityState)}</span>
              </span>
            </span>
          </div>

          {ratings.length > 0 ? (
            <BadgesRow ratings={ratings} className="title-hero-badges" />
          ) : (
            !metadata && <div className="title-hero-badges-slot" aria-hidden="true" />
          )}

          <p className="title-hero-synopsis clamp-2">{synopsis}</p>

          {!metadata ? (
            <div className="title-actions-skeleton-wrap">
              <SkeletonGroup delayMs={150} className="title-actions-skeleton">
                <SkeletonBlock width="150px" height="44px" radius="var(--r-ctrl)" />
                <SkeletonBlock width="44px" height="44px" radius="50%" />
                <SkeletonBlock width="44px" height="44px" radius="50%" />
              </SkeletonGroup>
            </div>
          ) : (
            <div className="title-actions" data-focus-row="detail-actions">
              <KitButton
                label={saveLabel}
                icon={isSaved ? <CheckIcon /> : saveLabel === TitleCopy.DOWNLOAD ? <DownloadIcon /> : <PlusIcon />}
                variant="primary"
                disabled={watchlistPending}
                focusId="detail-primary"
                className="title-primary-btn"
                onClick={() => void handleToggleWatchlist()}
              />
              <TitleIconAction
                icon={<TrailerIcon />}
                label={TitleCopy.TRAILER}
                focusId="detail-trailer"
                onClick={() => setShowTrailerOverlay(true)}
              />
              <span className="title-more-anchor">
                <TitleIconAction
                  icon={<MoreIcon />}
                  label={TitleCopy.MORE}
                  focusId="detail-more"
                  onClick={() => setShowMoreMenu(true)}
                />
                <TitleMoreMenu
                  open={showMoreMenu}
                  options={moreOptions}
                  onDismiss={closeMoreMenu}
                  returnFocusId="detail-more"
                />
              </span>
            </div>
          )}

          {loadError && (
            <div className="title-inline-error">
              <span className="t-body-medium">{loadError}</span>
              <KitButton label={Vocabulary.RETRY} variant="ghost" onClick={() => void refresh()} />
            </div>
          )}
        </section>

        {tabs.length > 0 && (
          <>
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
              {effectiveTab === 'more' && (
                <TitlePaneSwitch paneKey="more">
                  <MoreLikeThisPane items={related} server={server} onOpen={handleOpenItem}
                    onOptions={setTitleSheet} />
                </TitlePaneSwitch>
              )}
              {effectiveTab === 'cast' && metadata && (
                <CastPane metadata={metadata} server={server} moreWith={null} moreWithCheckedId={null} onOpen={handleOpenItem} />
              )}
              {effectiveTab === 'details' && metadata && <DetailsPane rows={detailRows} lead={metadata.tagline} />}
            </div>
          </>
        )}
      </div>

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
        toast={toast}
      />
      <ToastHost controller={toast} />
    </main>
  );
}
