import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { discoverShelfItems, withBrowseAvailability } from './discoverBrowse';
import {
  DISCOVER_GENRE_SHELVES,
  type DiscoverGenre,
  type DiscoverGenreShelf,
  type DiscoverShelfContents,
} from '../../data/plexDiscoverApi';
import { buildTranscodePhotoUrl, type MediaItem, type SelectedServer } from '../../data/plexModels';
import { focusElement, hasActiveContentFocus, isTopTabsFocused, restoreRouteFocus } from '../../nav/spatialNav';
import { useAppServices } from '../../services/appServices';
import { BackButton, KitButton } from '../kit/Controls';
import { SkeletonGroup, SkeletonPosterRow } from '../kit/Loading';
import { PosterCard } from '../kit/MediaCard';
import { PosterRow } from '../kit/PosterRow';
import { Vocabulary } from '../kit/vocabulary';
import type { MediaAvailability } from '../../data/plexModels';
import type { TmdbTitle } from '../../data/tmdbApi';
import type { TmdbListRef } from './browseState';
import { TmdbAttribution, TmdbGenreRows } from './TmdbGenre';
import { plexShelfTitleKeys } from './tmdbRows';
import { browseDetailLine, type BrowseDetailLine } from './browseDetail';
import { BrowseDetailStrip, type ValueStore } from './BrowseStrip';

export function useDiscoverGenreDirectory() {
  const { discoverApi, sessionStore } = useAppServices();
  const token = sessionStore.getAuthToken();
  const [genres, setGenres] = useState<DiscoverGenre[] | null>(null);
  const [error, setError] = useState(false);
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let active = true;
    if (token) {
      void discoverApi.fetchGenreDirectory(token, sessionStore.getOrCreateClientId()).then(
        (data) => { if (active) setGenres(data); },
        () => { if (active) setError(true); },
      );
    } else {
      setError(true);
    }
    return () => { active = false; };
  }, [attempt, discoverApi, sessionStore, token]);

  return {
    genres,
    error,
    retry: () => {
      setError(false);
      setAttempt((value) => value + 1);
    },
  };
}

type ShelfState =
  | { kind: 'loading' }
  | { kind: 'error' }
  | { kind: 'loaded'; contents: DiscoverShelfContents };

interface DiscoverGenrePageProps {
  genre: DiscoverGenre;
  server: SelectedServer;
  type?: string;
  routeKey: string;
  /** "211 on your server · more on Plex Discover" under the genre name. */
  serverLine: string;
  lineStore: ValueStore<BrowseDetailLine | null>;
  onBack: () => void;
  onOpenServer?: () => void;
  onOpenItem: (item: MediaItem, focusId: string) => void;
  /** Options key / context menu on a title opens the shared title sheet (R5-HOLD). */
  onItemOptions?: (item: MediaItem, focusId: string) => void;
  /** False for genres Plex Discover lacks: the page is TMDB rows only. */
  plexShelves?: boolean;
  /** TMDB rows below the Plex shelves, when the proxy is on. */
  tmdb?: {
    onOpen: (title: TmdbTitle, availability: MediaAvailability, focusId: string) => void;
    onOptions?: (title: TmdbTitle, availability: MediaAvailability, focusId: string) => void;
    onSeeAll: (list: TmdbListRef) => void;
  } | null;
}

export function DiscoverGenrePage({
  genre, server, type, routeKey, serverLine, lineStore, onBack, onOpenServer, onOpenItem, onItemOptions, plexShelves = true,
  tmdb = null,
}: DiscoverGenrePageProps) {
  const onFocusLine = useCallback((line: BrowseDetailLine) => lineStore.set(line), [lineStore]);
  const [emptyShelves, setEmptyShelves] = useState<ReadonlySet<string>>(new Set());
  const markEmpty = useCallback((key: string) => {
    setEmptyShelves((previous) => new Set([...previous, key]));
  }, []);
  const [shelfKeys, setShelfKeys] = useState<ReadonlyMap<string, readonly string[]>>(new Map());
  const markItems = useCallback((key: string, items: readonly MediaItem[]) => {
    setShelfKeys((previous) => new Map(previous).set(key, plexShelfTitleKeys(items)));
  }, []);
  const excludeKeys = useMemo(() => new Set([...shelfKeys.values()].flat()), [shelfKeys]);
  const shelves = plexShelves ? DISCOVER_GENRE_SHELVES : [];

  return (
    <>
      <div className="browse-sub-header" data-focus-row="browse-discover-header">
        <div className="browse-sub-left">
          <BackButton label="Back to Genres" focusId="browse-back-genres" onClick={onBack} />
          <h1 className="t-headline-medium browse-sub-title">{genre.title}</h1>
          <span className="browse-count">{serverLine}</span>
        </div>
      </div>
      <BrowseDetailStrip store={lineStore} />
      <div className="browse-discover-shelves">
        {shelves.map((shelf) => (
          <DiscoverShelf
            key={shelf.key}
            slug={genre.slug}
            server={server}
            type={type}
            shelf={shelf}
            routeKey={routeKey}
            onEmpty={markEmpty}
            onItems={markItems}
            onOpenItem={onOpenItem}
            onItemOptions={onItemOptions}
            onFocusLine={onFocusLine}
          />
        ))}
        {tmdb && (
          <TmdbGenreRows
            slug={genre.group.slug}
            genreTitle={genre.title}
            sectionType={type}
            excludeKeys={excludeKeys}
            ready={shelfKeys.size >= shelves.length}
            routeKey={routeKey}
            onFocusLine={onFocusLine}
            onOpen={tmdb.onOpen}
            onOptions={tmdb.onOptions}
            onSeeAll={tmdb.onSeeAll}
          />
        )}
        {!tmdb && plexShelves && emptyShelves.size === DISCOVER_GENRE_SHELVES.length && (
          <p className="browse-discover-status" role="status">No Discover titles in this genre.</p>
        )}
        {onOpenServer && (
          <section className="browse-discover-status" data-focus-row="browse-discover-server">
            <KitButton label={Vocabulary.ON_YOUR_SERVER} focusId="browse-on-server" onClick={onOpenServer} />
          </section>
        )}
        {tmdb && <TmdbAttribution />}
      </div>
    </>
  );
}

function DiscoverShelf({
  slug, server, type, shelf, routeKey, onEmpty, onItems, onOpenItem, onItemOptions, onFocusLine,
}: Pick<DiscoverGenrePageProps, 'server' | 'type' | 'routeKey' | 'onOpenItem' | 'onItemOptions'> & {
  onFocusLine: (line: BrowseDetailLine) => void;
  slug: string;
  shelf: DiscoverGenreShelf;
  onEmpty: (key: string) => void;
  onItems: (key: string, items: readonly MediaItem[]) => void;
}) {
  const { catalog, discoverApi, sessionStore } = useAppServices();
  const token = sessionStore.getAuthToken();
  const [state, setState] = useState<ShelfState>({ kind: 'loading' });
  const [attempt, setAttempt] = useState(0);
  const restoreRetryFocus = useRef(false);
  const rowId = `browse-discover-${shelf.key}`;

  useEffect(() => {
    let active = true;
    if (!token) {
      setState({ kind: 'error' });
      onItems(shelf.key, []);
      return;
    }
    void discoverApi.fetchGenreShelf(token, sessionStore.getOrCreateClientId(), slug, shelf)
      .then(async (contents) => {
        if (!active) return;
        const cards = discoverShelfItems(contents.items, type);
        const items = await Promise.all(cards.map(async (item) =>
          withBrowseAvailability(item, await catalog.availability(item).catch(() => ({ kind: 'unknown' }))),
        ));
        if (!active) return;
        if (items.length === 0) onEmpty(shelf.key);
        onItems(shelf.key, items);
        setState({ kind: 'loaded', contents: { ...contents, items } });
      })
      .catch(() => {
        if (!active) return;
        setState({ kind: 'error' });
        onItems(shelf.key, []);
      });
    return () => { active = false; };
  }, [attempt, catalog, discoverApi, onEmpty, onItems, sessionStore, shelf, slug, token, type]);

  useLayoutEffect(() => {
    if (state.kind === 'loading' || isTopTabsFocused() || hasActiveContentFocus()) return;
    if (restoreRetryFocus.current) {
      restoreRetryFocus.current = false;
      const target = document.querySelector<HTMLElement>(
        state.kind === 'error'
          ? `[data-focus-id="${rowId}-retry"]`
          : `[data-focus-row="${rowId}"] [data-focusable="true"]`,
      ) ?? document.querySelector<HTMLElement>('[data-focus-id="browse-back-genres"]');
      if (focusElement(target, { instant: true })) return;
    }
    if (state.kind === 'loaded') restoreRouteFocus(routeKey);
  }, [routeKey, rowId, state]);

  if (state.kind === 'loading') {
    return (
      <section aria-label={`Loading ${shelf.label}`} aria-busy="true">
        <SkeletonGroup><SkeletonPosterRow /></SkeletonGroup>
      </section>
    );
  }

  if (state.kind === 'error') {
    return (
      <section className="browse-discover-status" data-focus-row={rowId}>
        <h2 className="t-title-large">{shelf.label}</h2>
        <p role="status">Could not load this shelf.</p>
        <KitButton
          label={Vocabulary.RETRY}
          focusId={`${rowId}-retry`}
          onClick={() => {
            restoreRetryFocus.current = document.activeElement?.getAttribute('data-focus-id') === `${rowId}-retry`;
            setState({ kind: 'loading' });
            setAttempt((value) => value + 1);
          }}
        />
      </section>
    );
  }

  return (
    <PosterRow
      title={state.contents.title}
      items={state.contents.items}
      getKey={(item) => item.ratingKey}
      rowId={rowId}
      renderItem={(item) => {
        const focusId = `${rowId}-${item.ratingKey}`;
        return (
          <PosterCard
            title={item.title}
            subtitle={item.year ? String(item.year) : null}
            imageUrl={buildTranscodePhotoUrl(server.baseUrl, item.posterPath, server.accessToken, 300, 450)}
            badgeLabel={item.availability.kind === 'inLibrary' ? Vocabulary.ON_YOUR_SERVER : null}
            notOnServer={item.availability.kind === 'notInLibrary'}
            reserveSubtitleLine
            focusId={focusId}
            onFocus={() => onFocusLine(browseDetailLine(item))}
            onClick={() => onOpenItem(item, focusId)}
            onOptions={onItemOptions ? () => onItemOptions(item, focusId) : undefined}
          />
        );
      }}
    />
  );
}
