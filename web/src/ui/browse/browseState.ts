import { parseTmdbSort, type TmdbKind, type TmdbRowKey, type TmdbSort } from '../../data/tmdbGenres';
import {
  itemProgressFraction,
  itemShowProgress,
  itemWatchState,
  type LibrarySection,
  type MediaItem,
} from '../../data/plexModels';
import type {
  FirstCharacter,
  GenreGroup,
  LibraryPage,
  LibraryQuery,
  LibrarySort,
  SavedBrowseState,
} from '../../data/reelhouseContracts';
import { formatCount, formatTimeLeft, showProgressLabel, Vocabulary } from '../kit/vocabulary';

export const BROWSE_PAGE_SIZE = 60;

export type BrowseView = 'genres' | 'all' | 'unwatched' | 'collections';

export interface BrowseSortOption {
  readonly sort: LibrarySort;
  readonly label: string;
  readonly sublabel?: string;
}

export const ALL_BROWSE_SORT_OPTIONS: readonly BrowseSortOption[] = [
  { sort: 'titleSort', label: 'Title' },
  { sort: 'addedAt:desc', label: 'Recently added' },
  { sort: 'originallyAvailableAt:desc', label: 'Release date', sublabel: 'Newest first' },
  { sort: 'rating:desc', label: 'Critic rating', sublabel: 'Titles without a score go last' },
];

export const BROWSE_VIEW_OPTIONS: readonly { readonly id: BrowseView; readonly label: string }[] = [
  { id: 'genres', label: 'Genres' },
  { id: 'all', label: 'All' },
  { id: 'unwatched', label: 'Unwatched' },
  { id: 'collections', label: 'Collections' },
];

export function parseBrowseView(value: string | null | undefined): BrowseView {
  switch (value?.toLowerCase()) {
    case 'all':
      return 'all';
    case 'unwatched':
      return 'unwatched';
    case 'collections':
      return 'collections';
    default:
      return 'genres';
  }
}

export function parseLibrarySort(value: string | null | undefined): LibrarySort {
  switch (value) {
    case 'addedAt:desc':
      return 'addedAt:desc';
    case 'originallyAvailableAt:desc':
      return 'originallyAvailableAt:desc';
    case 'rating:desc':
      return 'rating:desc';
    default:
      return 'titleSort';
  }
}

export function sortLabel(sort: LibrarySort): string {
  return ALL_BROWSE_SORT_OPTIONS.find((opt) => opt.sort === sort)?.label ?? 'Title';
}

export function sortChipLabel(sort: LibrarySort): string {
  return `Sort: ${sortLabel(sort)}`;
}

export function availableSortOptions(supportsCriticRating: boolean): readonly BrowseSortOption[] {
  return supportsCriticRating
    ? ALL_BROWSE_SORT_OPTIONS
    : ALL_BROWSE_SORT_OPTIONS.filter((opt) => opt.sort !== 'rating:desc');
}

export function coerceSortForCapabilities(
  sort: LibrarySort,
  supportsCriticRating: boolean,
): LibrarySort {
  return sort === 'rating:desc' && !supportsCriticRating ? 'titleSort' : sort;
}

export interface BrowseBarState {
  readonly sectionId: string | null;
  readonly view: BrowseView;
  readonly sort: LibrarySort;
  readonly genreSlug: string | null;
  readonly genreUnwatched: boolean;
  readonly genreServer?: boolean;
  /** TMDB "See all" grid on a genre page, e.g. `movie-popular`. */
  readonly tmdbList?: string | null;
  readonly tmdbSort?: TmdbSort | null;
  readonly collectionKey: string | null;
  readonly collectionTitle: string | null;
}

export const INITIAL_BROWSE_BAR_STATE: BrowseBarState = {
  sectionId: null,
  view: 'genres',
  sort: 'titleSort',
  genreSlug: null,
  genreUnwatched: false,
  collectionKey: null,
  collectionTitle: null,
};

export function isInGenreResults(state: BrowseBarState): boolean {
  return state.genreSlug !== null;
}

export function isInCollectionDetail(state: BrowseBarState): boolean {
  return state.collectionKey !== null;
}

export function effectiveUnwatched(state: BrowseBarState): boolean {
  if (state.collectionKey !== null) return false;
  if (state.genreSlug !== null) return state.genreUnwatched;
  return state.view === 'unwatched';
}

export function supportsSort(state: BrowseBarState): boolean {
  if (state.collectionKey !== null) return false;
  if (state.genreSlug !== null) return true;
  return state.view === 'all' || state.view === 'unwatched';
}

export function supportsAz(state: BrowseBarState): boolean {
  return supportsSort(state) && state.sort === 'titleSort';
}

export function toLibraryQuery(
  state: BrowseBarState,
  genreTagIds: readonly string[] = [],
): LibraryQuery {
  return {
    sort: state.sort,
    unwatched: effectiveUnwatched(state),
    genreIds: state.genreSlug !== null ? genreTagIds : undefined,
  };
}

export function toSavedBrowseState(state: BrowseBarState): SavedBrowseState | null {
  if (!state.sectionId) return null;
  return {
    sectionId: state.sectionId,
    view: state.view,
    sort: state.sort,
    unwatched: effectiveUnwatched(state),
    genreSlug: state.genreSlug ?? undefined,
    collectionKey: state.collectionKey ?? undefined,
    offset: 0,
  };
}

export function barStateFromSaved(
  saved: SavedBrowseState,
  sections: readonly LibrarySection[],
): BrowseBarState {
  const validSection = sections.find((s) => s.id === saved.sectionId) ?? sections[0] ?? null;
  const view = parseBrowseView(saved.view);
  const sort = parseLibrarySort(saved.sort);
  const genreSlug = saved.genreSlug?.trim() || null;
  const collectionKey = genreSlug === null ? saved.collectionKey?.trim() || null : null;
  return {
    sectionId: validSection?.id ?? null,
    view: collectionKey !== null ? 'collections' : view,
    sort,
    genreSlug,
    genreUnwatched: genreSlug !== null && Boolean(saved.unwatched),
    collectionKey,
    collectionTitle: null,
  };
}

export function barStateFromSearchParams(
  params: URLSearchParams,
  sections: readonly LibrarySection[],
): BrowseBarState | null {
  const sectionParam = params.get('section');
  const viewParam = params.get('view');
  const sortParam = params.get('sort');
  const unwatchedParam = params.get('unwatched');
  const genreParam = params.get('genre');
  const collectionParam = params.get('collection');

  if (!sectionParam && !viewParam && !sortParam && !unwatchedParam && !genreParam && !collectionParam) {
    return null;
  }

  const section =
    (sectionParam ? sections.find((s) => s.id === sectionParam) : null) ?? sections[0] ?? null;
  const genreSlug = genreParam?.trim() || null;
  const collectionKey = genreSlug === null ? collectionParam?.trim() || null : null;
  const view = collectionKey !== null ? 'collections' : parseBrowseView(viewParam);
  const sort = parseLibrarySort(sortParam);

  const tmdbList = genreSlug ? parseTmdbList(params.get('list')) : null;
  const tmdbSort = tmdbList ? parseTmdbSort(params.get('listSort')) : null;
  return {
    sectionId: section?.id ?? null,
    view,
    sort,
    genreSlug,
    ...(genreSlug && params.has('genreView') ? { genreServer: params.get('genreView') === 'server' } : {}),
    ...(tmdbList ? { tmdbList: tmdbList.id, tmdbSort } : {}),
    genreUnwatched: genreSlug !== null && unwatchedParam === '1',
    collectionKey,
    collectionTitle: null,
  };
}

export function barStateToSearchParams(
  state: BrowseBarState,
  defaultSectionId: string | null,
): URLSearchParams {
  const params = new URLSearchParams();
  if (state.sectionId && (state.sectionId !== defaultSectionId || state.genreSlug || state.collectionKey || state.view !== 'genres')) {
    params.set('section', state.sectionId);
  }
  if (state.view !== 'genres' && !state.genreSlug && !state.collectionKey) {
    params.set('view', state.view);
  }
  if (supportsSort(state) && state.sort !== 'titleSort') {
    params.set('sort', state.sort);
  }
  if (state.genreSlug) {
    params.set('genre', state.genreSlug);
    if (state.genreServer !== undefined) params.set('genreView', state.genreServer ? 'server' : 'discover');
    if (state.tmdbList && !state.genreServer && parseTmdbList(state.tmdbList)) {
      params.set('list', state.tmdbList);
      if (state.tmdbSort) params.set('listSort', state.tmdbSort);
    }
    if (state.genreUnwatched) {
      params.set('unwatched', '1');
    }
  } else if (state.collectionKey) {
    params.set('view', 'collections');
    params.set('collection', state.collectionKey);
  }
  return params;
}

export type BrowseBarAction =
  | { kind: 'selectSection'; sectionId: string; supportsCriticRating?: boolean }
  | {
      kind: 'selectType';
      type: string;
      sections: readonly LibrarySection[];
      rememberedByType?: Readonly<Record<string, string>>;
      supportsCriticRating?: boolean;
    }
  | { kind: 'selectView'; view: BrowseView }
  | { kind: 'selectSort'; sort: LibrarySort; supportsCriticRating: boolean }
  | { kind: 'openGenre'; genreSlug: string; sectionId?: string | null }
  | { kind: 'toggleGenreUnwatched' }
  | { kind: 'exitGenre' }
  | { kind: 'openCollection'; collectionKey: string; collectionTitle: string }
  | { kind: 'exitCollection' }
  | { kind: 'clearFilters' }
  | { kind: 'applyCapabilities'; supportsCriticRating: boolean };

export interface TmdbListRef { id: string; kind: TmdbKind; row: TmdbRowKey }

/** `movie-popular`, `tv-top-rated`, `movie-new`: which TMDB row a See all grid shows. */
export function parseTmdbList(value: string | null | undefined): TmdbListRef | null {
  const match = /^(movie|tv)-(popular|top-rated|new)$/.exec(value ?? '');
  return match ? { id: match[0], kind: match[1] as TmdbKind, row: match[2] as TmdbRowKey } : null;
}

export function sameTmdbList(a: BrowseBarState, b: BrowseBarState): boolean {
  return (a.tmdbList ?? null) === (b.tmdbList ?? null) && (a.tmdbSort ?? null) === (b.tmdbSort ?? null);
}

export function reduceBrowseBar(state: BrowseBarState, action: BrowseBarAction): BrowseBarState {
  switch (action.kind) {
    case 'selectSection':
      if (
        state.sectionId === action.sectionId &&
        state.genreSlug === null &&
        state.collectionKey === null
      ) {
        return state;
      }
      return {
        ...state,
        sectionId: action.sectionId,
        sort: coerceSortForCapabilities(state.sort, Boolean(action.supportsCriticRating)),
        genreSlug: null,
        genreUnwatched: false,
        collectionKey: null,
        collectionTitle: null,
      };

    case 'selectType': {
      const matching = action.sections.filter(
        (s) => s.type.toLowerCase() === action.type.toLowerCase(),
      );
      const remembered = action.rememberedByType?.[action.type.toLowerCase()];
      const target = matching.find((s) => s.id === remembered) ?? matching[0];
      if (!target) return state;
      return {
        ...state,
        sectionId: target.id,
        sort: coerceSortForCapabilities(state.sort, Boolean(action.supportsCriticRating)),
        genreSlug: null,
        genreUnwatched: false,
        collectionKey: null,
        collectionTitle: null,
      };
    }

    case 'selectView':
      return {
        ...state,
        view: action.view,
        genreSlug: null,
        genreUnwatched: false,
        collectionKey: null,
        collectionTitle: null,
      };

    case 'selectSort':
      if (!supportsSort(state)) return state;
      return {
        ...state,
        sort: coerceSortForCapabilities(action.sort, action.supportsCriticRating),
      };

    case 'openGenre':
      return {
        ...state,
        sectionId: action.sectionId ?? state.sectionId,
        view: 'genres',
        genreSlug: action.genreSlug,
        genreUnwatched: false,
        tmdbList: null,
        tmdbSort: null,
        collectionKey: null,
        collectionTitle: null,
      };

    case 'toggleGenreUnwatched':
      if (state.genreSlug === null) return state;
      return {
        ...state,
        genreUnwatched: !state.genreUnwatched,
      };

    case 'exitGenre':
      return {
        ...state,
        genreSlug: null,
        genreUnwatched: false,
        tmdbList: null,
        tmdbSort: null,
      };

    case 'openCollection':
      return {
        ...state,
        view: 'collections',
        genreSlug: null,
        genreUnwatched: false,
        collectionKey: action.collectionKey,
        collectionTitle: action.collectionTitle,
      };

    case 'exitCollection':
      return {
        ...state,
        collectionKey: null,
        collectionTitle: null,
      };

    case 'clearFilters':
      if (state.genreSlug !== null && state.genreUnwatched) {
        return { ...state, genreUnwatched: false };
      }
      if (state.genreSlug !== null) {
        return { ...state, genreSlug: null, genreUnwatched: false, view: 'all' };
      }
      if (state.view === 'unwatched') {
        return { ...state, view: 'all' };
      }
      return {
        ...state,
        view: 'all',
        sort: 'titleSort',
        genreSlug: null,
        genreUnwatched: false,
      };

    case 'applyCapabilities':
      return {
        ...state,
        sort: coerceSortForCapabilities(state.sort, action.supportsCriticRating),
      };
  }
}

export function resolveGenreGroup(
  groups: readonly GenreGroup[],
  slugOrTagId: string | null | undefined,
): GenreGroup | null {
  const needle = slugOrTagId?.trim();
  if (!needle) return null;
  const lower = needle.toLowerCase();
  return (
    groups.find((g) => g.slug.toLowerCase() === lower) ??
    groups.find((g) => g.tagIds.includes(needle)) ??
    null
  );
}

export interface BrowsePageState {
  readonly items: MediaItem[];
  readonly windowOffset: number;
  readonly totalSize: number | null;
  readonly nextOffset: number | null;
  readonly initialLoading: boolean;
  readonly loadingMore: boolean;
  readonly initialError: string | null;
  readonly loadMoreError: string | null;
  readonly activeLetter: string | null;
}

export const EMPTY_BROWSE_PAGE_STATE: BrowsePageState = {
  items: [],
  windowOffset: 0,
  totalSize: null,
  nextOffset: null,
  initialLoading: false,
  loadingMore: false,
  initialError: null,
  loadMoreError: null,
  activeLetter: null,
};

export function applyFirstBrowsePage(
  page: LibraryPage,
  windowOffset = 0,
  activeLetter: string | null = null,
): BrowsePageState {
  const seen = new Set<string>();
  const deduped: MediaItem[] = [];
  for (const item of page.items) {
    if (item.ratingKey && !seen.has(item.ratingKey)) {
      seen.add(item.ratingKey);
      deduped.push(item);
    }
  }
  const nextOffset =
    page.nextOffset !== null && deduped.length > 0 && page.nextOffset > windowOffset
      ? page.nextOffset
      : null;
  return {
    items: deduped,
    windowOffset,
    totalSize: page.totalSize,
    nextOffset,
    initialLoading: false,
    loadingMore: false,
    initialError: null,
    loadMoreError: null,
    activeLetter,
  };
}

export function appendBrowsePage(current: BrowsePageState, page: LibraryPage): BrowsePageState {
  const seen = new Set(current.items.map((item) => item.ratingKey));
  const added: MediaItem[] = [];
  for (const item of page.items) {
    if (item.ratingKey && !seen.has(item.ratingKey)) {
      seen.add(item.ratingKey);
      added.push(item);
    }
  }
  const merged = added.length === 0 ? current.items : [...current.items, ...added];
  const total = page.totalSize ?? current.totalSize;
  const minCursor = current.windowOffset + current.items.length;
  const nextOffset =
    added.length > 0 &&
    page.nextOffset !== null &&
    page.nextOffset > minCursor &&
    (total === null || page.nextOffset < total)
      ? page.nextOffset
      : null;
  return {
    ...current,
    items: merged,
    totalSize: total,
    nextOffset,
    loadingMore: false,
    loadMoreError: null,
  };
}

export function failBrowseLoadMore(current: BrowsePageState, message: string): BrowsePageState {
  return {
    ...current,
    loadingMore: false,
    loadMoreError: message,
  };
}

export type BrowseLetterJump =
  | { kind: 'alreadyLoaded'; localIndex: number }
  | { kind: 'fetchFrom'; fetchOffset: number; targetLocalIndex: number };

export function resolveLetterJump(
  windowOffset: number,
  loadedCount: number,
  bucketOffset: number,
  pageSize = BROWSE_PAGE_SIZE,
): BrowseLetterJump {
  const safeBucket = Math.max(0, bucketOffset);
  if (loadedCount > 0 && safeBucket >= windowOffset && safeBucket < windowOffset + loadedCount) {
    return { kind: 'alreadyLoaded', localIndex: safeBucket - windowOffset };
  }
  if (safeBucket < pageSize) {
    return { kind: 'fetchFrom', fetchOffset: 0, targetLocalIndex: safeBucket };
  }
  return { kind: 'fetchFrom', fetchOffset: safeBucket, targetLocalIndex: 0 };
}

export function normalizeFirstCharacters(buckets: readonly FirstCharacter[]): FirstCharacter[] {
  const valid = buckets.filter((b) => b.label.trim().length > 0 && b.count > 0 && b.offset >= 0);
  const hash = valid.filter((b) => b.label === '#');
  const rest = valid.filter((b) => b.label !== '#');
  return [...hash, ...rest];
}

export function sectionNoun(sectionType: string | null | undefined): readonly [string, string] {
  return sectionType?.toLowerCase() === 'show' ? ['show', 'shows'] : ['movie', 'movies'];
}

export function formatBrowseCount(
  totalSize: number | null,
  sectionType: string | null | undefined,
  unwatched: boolean,
): string | null {
  if (totalSize === null || totalSize < 0) return null;
  const isShow = sectionType?.toLowerCase() === 'show';
  if (unwatched && isShow) {
    return `${formatCount(totalSize, 'unwatched show', 'unwatched shows')} · Not started`;
  }
  if (unwatched) {
    return formatCount(totalSize, 'unwatched movie', 'unwatched movies');
  }
  if (isShow) {
    return formatCount(totalSize, 'show', 'shows');
  }
  return formatCount(totalSize, 'movie', 'movies');
}

export function formatGenresCount(mergedCount: number, _rawCount?: number): string {
  return formatCount(mergedCount, 'genre', 'genres');
}

export interface BrowsePosterDisplay {
  readonly subtitle: string | null;
  readonly watched: boolean;
  readonly progressFraction: number;
}

export function formatBrowsePosterDisplay(item: MediaItem): BrowsePosterDisplay {
  const yearText = item.year && item.year > 0 ? String(item.year) : null;
  const typeLower = item.type.toLowerCase();

  if (typeLower === 'collection') {
    const count =
      item.childCount && item.childCount > 0 ? formatCount(item.childCount, 'title', 'titles') : null;
    return { subtitle: count, watched: false, progressFraction: 0 };
  }

  if (typeLower === 'show') {
    const sp = itemShowProgress(item);
    const watched = sp !== null && sp.total > 0 && sp.viewed >= sp.total;
    const progress =
      sp !== null && sp.total > 0 && sp.viewed > 0 && sp.viewed < sp.total
        ? Math.min(1, Math.max(0, sp.viewed / sp.total))
        : 0;
    const stateLabel = sp
      ? showProgressLabel(sp.viewed, sp.total, item.childCount)
      : showProgressLabel(0, 0, item.childCount);
    const parts = [yearText, stateLabel].filter((p): p is string => Boolean(p));
    return {
      subtitle: parts.length > 0 ? parts.join(' · ') : null,
      watched,
      progressFraction: progress,
    };
  }

  const ws = itemWatchState(item);
  if (ws.kind === 'inProgress') {
    const remaining =
      ws.duration !== null ? formatTimeLeft(Math.max(0, ws.duration - ws.offset)) : null;
    const progress =
      ws.duration !== null && ws.duration > 0
        ? Math.min(1, Math.max(0, ws.offset / ws.duration))
        : itemProgressFraction(item);
    const parts = [yearText, remaining].filter((p): p is string => Boolean(p));
    return {
      subtitle: parts.length > 0 ? parts.join(' · ') : null,
      watched: false,
      progressFraction: progress,
    };
  }

  if (ws.kind === 'watched') {
    const parts = [yearText, Vocabulary.WATCHED].filter((p): p is string => Boolean(p));
    return {
      subtitle: parts.join(' · '),
      watched: true,
      progressFraction: 0,
    };
  }

  return {
    subtitle: yearText,
    watched: false,
    progressFraction: 0,
  };
}
