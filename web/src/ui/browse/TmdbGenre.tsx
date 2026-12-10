import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState, type RefObject } from 'react';
import type { MediaAvailability, MediaItem } from '../../data/plexModels';
import { tmdbPosterUrl, tmdbTitleKey, type TmdbPage, type TmdbTitle } from '../../data/tmdbApi';
import {
  tmdbGenreFilters,
  tmdbKindsFor,
  tmdbRowTitle,
  TMDB_ROWS,
  TMDB_SORTS,
  type TmdbSort,
} from '../../data/tmdbGenres';
import { bestTmdbMatch, libraryItemForTmdb, tmdbAvailability, type TmdbLibraryIndex } from '../../data/tmdbLibrary';
import { focusElement, hasActiveContentFocus, isTopTabsFocused, rememberRouteFocus, restoreRouteFocus } from '../../nav/spatialNav';
import { useAppServices } from '../../services/appServices';
import { BackButton, Chip, KitButton } from '../kit/Controls';
import { PlexSpinner, SkeletonGroup, SkeletonPosterGrid, SkeletonPosterRow } from '../kit/Loading';
import { PosterCard } from '../kit/MediaCard';
import { PosterRow } from '../kit/PosterRow';
import { Vocabulary } from '../kit/vocabulary';
import type { TmdbListRef } from './browseState';
import { buildTmdbRows, type TmdbRowView } from './tmdbRows';
import { tmdbDetailLine, BrowseCopy, type BrowseDetailLine } from './browseDetail';
import { BrowseDetailStrip, useRightEdgeStop, type ValueStore } from './BrowseStrip';

/** null while the proxy probe runs, then whether TMDB rows can show. */
export function useTmdbEnabled(): boolean | null {
  const { tmdbApi } = useAppServices();
  const [enabled, setEnabled] = useState<boolean | null>(null);
  useEffect(() => {
    let active = true;
    void tmdbApi.enabled().then((on) => { if (active) setEnabled(on); });
    return () => { active = false; };
  }, [tmdbApi]);
  return enabled;
}

function useTmdbLibraryIndex(): TmdbLibraryIndex | null {
  const { catalog } = useAppServices();
  const [index, setIndex] = useState<TmdbLibraryIndex | null>(null);
  useEffect(() => {
    let active = true;
    catalog.tmdbLibraryIndex().then((value) => { if (active) setIndex(value); }, () => {});
    return () => { active = false; };
  }, [catalog]);
  return index;
}

/**
 * Plex title to open for a TMDB card: the server copy when there is one, else the Plex Discover title
 * found by search (same kind, title, year within one). null when nothing matches; 'busy' while one runs.
 */
export function useResolveTmdbTitle() {
  const { catalog } = useAppServices();
  const busy = useRef(false);
  return useCallback(async (title: TmdbTitle, availability: MediaAvailability): Promise<MediaItem | null | 'busy'> => {
    if (availability.kind === 'inLibrary') return libraryItemForTmdb(title, availability.ratingKey);
    if (busy.current) return 'busy';
    busy.current = true;
    try {
      return bestTmdbMatch(title, await catalog.search(title.title).catch(() => []));
    } finally {
      busy.current = false;
    }
  }, [catalog]);
}

type OpenTmdb = (title: TmdbTitle, availability: MediaAvailability, focusId: string) => void;

function TmdbCard({ title, availability, focusId, fluid, onOpen, onOptions, onFocusLine }: {
  title: TmdbTitle; availability: MediaAvailability; focusId: string; fluid?: boolean; onOpen: OpenTmdb;
  /** Options key / context menu: find the title on Plex, then open the title sheet (R5-HOLD). */
  onOptions?: OpenTmdb;
  onFocusLine?: (line: BrowseDetailLine) => void;
}) {
  return (
    <PosterCard
      title={title.title}
      subtitle={title.year ? String(title.year) : null}
      imageUrl={tmdbPosterUrl(title.posterPath)}
      badgeLabel={availability.kind === 'inLibrary' ? Vocabulary.ON_YOUR_SERVER : null}
      notOnServer={availability.kind === 'notInLibrary'}
      reserveSubtitleLine
      fluid={fluid}
      focusId={focusId}
      onFocus={onFocusLine ? () => onFocusLine(tmdbDetailLine(title, availability)) : undefined}
      onClick={() => onOpen(title, availability, focusId)}
      onOptions={onOptions ? () => onOptions(title, availability, focusId) : undefined}
    />
  );
}

export function tmdbSeeAllFocusId(listId: string): string {
  return `browse-tmdb-${listId}-see-all`;
}

type RowsState = { kind: 'loading' } | { kind: 'loaded'; pages: ReadonlyMap<string, TmdbPage> } | { kind: 'off' };

/** "Popular in", "Top rated" and "New" rows below the Plex shelves. Failures leave the rows out. */
export function TmdbGenreRows({ slug, genreTitle, sectionType, excludeKeys, ready, routeKey, onOpen, onOptions, onSeeAll, onFocusLine }: {
  onFocusLine?: (line: BrowseDetailLine) => void;
  slug: string;
  genreTitle: string;
  sectionType?: string;
  /** Titles already shown by the Plex shelves above (genrePageTitleKey). */
  excludeKeys: ReadonlySet<string>;
  /** False until the Plex shelves above have settled, so dedupe never moves cards after they show. */
  ready: boolean;
  routeKey: string;
  onOpen: OpenTmdb;
  onOptions?: OpenTmdb;
  onSeeAll: (list: TmdbListRef) => void;
}) {
  const { tmdbApi } = useAppServices();
  const index = useTmdbLibraryIndex();
  const kinds = useMemo(() => tmdbKindsFor(slug, sectionType), [sectionType, slug]);
  const lists = useMemo(() => kinds.flatMap((kind) => TMDB_ROWS.map((row) => ({ kind, row: row.key, sort: row.sort }))), [kinds]);
  const [state, setState] = useState<RowsState>(() => {
    const filters = tmdbGenreFilters(slug);
    if (!filters || lists.length === 0) return { kind: 'off' };
    const pages = new Map<string, TmdbPage>();
    for (const list of lists) {
      const page = tmdbApi.peek(list.kind, filters[list.kind]!, list.sort);
      if (!page) return { kind: 'loading' };
      pages.set(`${list.kind}-${list.row}`, page);
    }
    return { kind: 'loaded', pages };
  });

  useEffect(() => {
    const filters = tmdbGenreFilters(slug);
    if (!filters || lists.length === 0) return;
    const controller = new AbortController();
    void Promise.allSettled(lists.map((list) => tmdbApi.discover(list.kind, filters[list.kind]!, list.sort, 1, controller.signal)))
      .then((results) => {
        if (controller.signal.aborted) return;
        const pages = new Map<string, TmdbPage>();
        results.forEach((result, i) => {
          const list = lists[i]!;
          if (result.status === 'fulfilled') pages.set(`${list.kind}-${list.row}`, result.value);
        });
        setState(pages.size > 0 ? { kind: 'loaded', pages } : { kind: 'off' });
      });
    return () => controller.abort();
  }, [lists, slug, tmdbApi]);

  const rows = useMemo<TmdbRowView[]>(() => state.kind !== 'loaded' ? [] : buildTmdbRows(
    lists.map(({ kind, row }) => ({ kind, row, items: state.pages.get(`${kind}-${row}`)?.items ?? [] })),
    excludeKeys,
  ), [excludeKeys, lists, state]);

  useLayoutEffect(() => {
    if (!ready || state.kind !== 'loaded' || isTopTabsFocused() || hasActiveContentFocus()) return;
    restoreRouteFocus(routeKey);
  }, [ready, routeKey, state]);

  if (state.kind === 'off') return null;
  if (state.kind === 'loading' || !ready) {
    return (
      <section aria-label={`Loading ${genreTitle}`} aria-busy="true">
        <SkeletonGroup><SkeletonPosterRow /></SkeletonGroup>
      </section>
    );
  }

  return (
    <>
      {rows.map(({ kind, row, items }) => {
        const listId = `${kind}-${row}`;
        const rowId = `browse-tmdb-${listId}`;
        const seeAllId = tmdbSeeAllFocusId(listId);
        type Cell = TmdbTitle | 'see-all';
        return (
          <PosterRow<Cell>
            key={listId}
            title={tmdbRowTitle(row, genreTitle, kind, kinds.length > 1)}
            items={[...items, 'see-all']}
            getKey={(cell) => (cell === 'see-all' ? 'see-all' : tmdbTitleKey(cell))}
            rowId={rowId}
            renderItem={(cell) => cell === 'see-all' ? (
              <PosterCard
                title={Vocabulary.TMDB_SEE_ALL}
                imageUrl={null}
                reserveSubtitleLine
                focusId={seeAllId}
                onClick={() => {
                  rememberRouteFocus(routeKey, seeAllId);
                  onSeeAll({ id: listId, kind, row });
                }}
              />
            ) : (
              <TmdbCard
                title={cell}
                availability={tmdbAvailability(cell, index)}
                focusId={`${rowId}-${cell.id}`}
                onOpen={onOpen}
                onOptions={onOptions}
                onFocusLine={onFocusLine}
              />
            )}
          />
        );
      })}
    </>
  );
}

export function TmdbAttribution() {
  return <p className="t-body-medium browse-count tmdb-attribution">{Vocabulary.TMDB_ATTRIBUTION}</p>;
}

interface GridState { items: TmdbTitle[]; page: number; totalPages: number }

/** Loaded See all pages for this session, so Back from a title returns to the same spot. */
const gridCache = new Map<string, GridState>();
const GRID_CACHE_MAX = 12;

function mergeGridPage(previous: GridState | null, next: TmdbPage): GridState {
  const items = previous ? [...previous.items] : [];
  const seen = new Set(items.map((item) => item.id));
  for (const item of next.items) {
    if (seen.has(item.id)) continue;
    seen.add(item.id);
    items.push(item);
  }
  return { items, page: next.page, totalPages: next.totalPages };
}

/** Full grid for one TMDB row: pages load as the end nears (up to 25), with a sort switch. */
export function TmdbSeeAllPage({ slug, genreTitle, list, sort, bothKinds, routeKey, scrollRoot, lineStore, onBack, onSort, onOpen, onOptions }: {
  lineStore: ValueStore<BrowseDetailLine | null>;
  slug: string;
  genreTitle: string;
  list: TmdbListRef;
  sort: TmdbSort;
  bothKinds: boolean;
  routeKey: string;
  scrollRoot: RefObject<HTMLDivElement | null>;
  onBack: () => void;
  onSort: (sort: TmdbSort) => void;
  onOpen: OpenTmdb;
  onOptions?: OpenTmdb;
}) {
  const { tmdbApi } = useAppServices();
  const index = useTmdbLibraryIndex();
  const filter = tmdbGenreFilters(slug)?.[list.kind] ?? null;
  const cacheKey = `${slug}|${list.kind}|${sort}`;
  const [grid, setGrid] = useState<GridState | null>(() => gridCache.get(cacheKey) ?? null);
  const [loading, setLoading] = useState(false);
  const [failed, setFailed] = useState(false);
  const sentinelRef = useRef<HTMLDivElement | null>(null);
  const gridRef = useRef<HTMLDivElement | null>(null);
  const restored = useRef(false);
  useRightEdgeStop(gridRef, '.browse-poster-cell');

  const loadPage = useCallback(async (page: number, previous: GridState | null, signal?: AbortSignal) => {
    if (!filter) return;
    setLoading(true);
    setFailed(false);
    try {
      const next = mergeGridPage(previous, await tmdbApi.discover(list.kind, filter, sort, page, signal));
      if (signal?.aborted) return;
      gridCache.delete(cacheKey);
      gridCache.set(cacheKey, next);
      if (gridCache.size > GRID_CACHE_MAX) gridCache.delete(gridCache.keys().next().value ?? '');
      setGrid(next);
    } catch {
      if (!signal?.aborted) setFailed(true);
    } finally {
      if (!signal?.aborted) setLoading(false);
    }
  }, [cacheKey, filter, list.kind, sort, tmdbApi]);

  useEffect(() => {
    const cached = gridCache.get(cacheKey) ?? null;
    setGrid(cached);
    if (cached) return;
    const controller = new AbortController();
    void loadPage(1, null, controller.signal);
    return () => controller.abort();
  }, [cacheKey, loadPage]);

  const hasMore = grid !== null && grid.page < grid.totalPages;
  useEffect(() => {
    const sentinel = sentinelRef.current;
    const root = scrollRoot.current;
    if (!sentinel || !root || !hasMore || loading || failed || typeof IntersectionObserver === 'undefined') return;
    const observer = new IntersectionObserver((entries) => {
      if (entries.some((entry) => entry.isIntersecting) && grid) void loadPage(grid.page + 1, grid);
    }, { root, rootMargin: '480px' });
    observer.observe(sentinel);
    return () => observer.disconnect();
  }, [failed, grid, hasMore, loadPage, loading, scrollRoot]);

  useLayoutEffect(() => {
    if (!grid || restored.current || isTopTabsFocused() || hasActiveContentFocus()) return;
    restored.current = true;
    if (restoreRouteFocus(routeKey)) return;
    focusElement(document.querySelector<HTMLElement>('.tmdb-grid [data-focusable="true"]')
      ?? document.querySelector<HTMLElement>('[data-focus-id="browse-tmdb-back"]'), { scroll: false });
  }, [grid, routeKey]);

  const kindLabel = bothKinds ? ` · ${list.kind === 'movie' ? 'Movies' : 'Shows'}` : '';
  return (
    <>
      <div className="browse-sub-header" data-focus-row="browse-tmdb-header">
        <div className="browse-sub-left">
          <BackButton label={`Back to ${genreTitle}`} focusId="browse-tmdb-back" onClick={onBack} />
          <h1 className="t-headline-medium browse-sub-title">{genreTitle}{kindLabel}</h1>
          <span className="browse-count">{BrowseCopy.FROM_TMDB}</span>
        </div>
      </div>
      {/* B2: the detail line holds the sort; Right at the last column stays put (no rail here). */}
      <BrowseDetailStrip store={lineStore}>
        <div className="browse-strip-sorts" role="group" aria-label={Vocabulary.TMDB_SORT}>
          {TMDB_SORTS.map((option) => (
            <Chip
              key={option.key}
              label={option.label}
              selected={option.key === sort}
              focusId={`browse-tmdb-sort-${option.key}`}
              onClick={() => { if (option.key !== sort) onSort(option.key); }}
            />
          ))}
        </div>
      </BrowseDetailStrip>
      {!grid ? (
        failed ? (
          <section className="browse-discover-status" data-focus-row="browse-tmdb-retry">
            <p role="status">{Vocabulary.TMDB_GRID_FAILED}</p>
            <KitButton label={Vocabulary.RETRY} focusId="browse-tmdb-retry" onClick={() => void loadPage(1, null)} />
          </section>
        ) : (
          <SkeletonGroup><SkeletonPosterGrid count={12} /></SkeletonGroup>
        )
      ) : grid.items.length === 0 ? (
        <p className="browse-discover-status" role="status">{Vocabulary.TMDB_GRID_EMPTY}</p>
      ) : (
        <div className="browse-poster-grid tmdb-grid" ref={gridRef}>
          {grid.items.map((title) => {
            const focusId = `browse-tmdb-grid-${list.kind}-${title.id}`;
            return (
              <div key={tmdbTitleKey(title)} className="browse-poster-cell">
                <TmdbCard
                  title={title}
                  availability={tmdbAvailability(title, index)}
                  focusId={focusId}
                  fluid
                  onOpen={onOpen}
                  onOptions={onOptions}
                  onFocusLine={(line) => lineStore.set(line)}
                />
              </div>
            );
          })}
        </div>
      )}
      <div ref={sentinelRef} className="browse-sentinel" aria-hidden="true" />
      {loading && grid && (
        <div className="browse-footer-state">
          <PlexSpinner size={28} strokeWidth={2.5} label="Loading more titles" />
        </div>
      )}
      {failed && grid && (
        <div className="browse-footer-state" role="alert">
          <span className="t-body-medium browse-count">{Vocabulary.TMDB_GRID_FAILED}</span>
          <KitButton
            label={Vocabulary.RETRY}
            variant="primary"
            focusId="browse-tmdb-load-more-retry"
            onClick={() => void loadPage(grid.page + 1, grid)}
          />
        </div>
      )}
      <TmdbAttribution />
    </>
  );
}
