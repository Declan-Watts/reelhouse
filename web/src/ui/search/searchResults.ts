import { excludeServerSearchMatches } from '../../data/stagedSearch';
import { scopeFingerprint, type SessionStore } from '../../data/sessionStore';
import {
  isItemEpisode,
  isItemInLibrary,
  isItemPartiallyWatched,
  itemLibraryRatingKey,
  itemPrimaryTitle,
  itemRemainingLabel,
  type MediaItem,
} from '../../data/plexModels';
import { formatRuntime } from '../kit/vocabulary';
import type { SearchSource, StagedSearch } from '../../data/reelhouseContracts';

export const SEARCH_RESULT_LIMIT = 30;

export type SearchScope = 'all' | 'movie' | 'show';

export const SEARCH_SCOPES: readonly { readonly id: SearchScope; readonly label: string }[] = [
  { id: 'all', label: 'All' },
  { id: 'movie', label: 'Movies' },
  { id: 'show', label: 'TV Shows' },
];

export interface SearchResults {
  readonly onServer: MediaItem[];
  readonly notDownloaded: MediaItem[];
}

export function isSearchResultsEmpty(results: SearchResults): boolean {
  return results.onServer.length === 0 && results.notDownloaded.length === 0;
}

export function splitSearchResults(items: readonly MediaItem[], query: string): SearchResults {
  const title = query.trim().toLowerCase();
  const onServer: MediaItem[] = [];
  const notDownloaded: MediaItem[] = [];
  for (const item of items) {
    if (isItemInLibrary(item)) {
      onServer.push(item);
    } else {
      notDownloaded.push(item);
    }
  }

  const prioritizeExact = (list: MediaItem[]): MediaItem[] => {
    const exact: MediaItem[] = [];
    const rest: MediaItem[] = [];
    for (const item of list) {
      if (item.title.toLowerCase() === title) {
        exact.push(item);
      } else {
        rest.push(item);
      }
    }
    return [...exact, ...rest];
  };

  return {
    onServer: prioritizeExact(onServer),
    notDownloaded: prioritizeExact(notDownloaded),
  };
}

export function filterSearchItemsByScope(
  items: readonly MediaItem[],
  scope: SearchScope,
): MediaItem[] {
  if (scope === 'all') return [...items];
  if (scope === 'movie') {
    return items.filter((item) => item.type.toLowerCase() === 'movie');
  }
  return items.filter((item) => {
    const lower = item.type.toLowerCase();
    return lower === 'show' || lower === 'season' || lower === 'episode';
  });
}

export type SourceDisplayState =
  | { readonly kind: 'loading' }
  | { readonly kind: 'loaded'; readonly items: MediaItem[] }
  | { readonly kind: 'failed' };

export interface StagedSearchViewState {
  readonly server: SourceDisplayState;
  readonly catalog: SourceDisplayState;
  readonly isUpdating: boolean;
  readonly atCap: boolean;
  readonly catalogHasUnknownAvailability: boolean;
  readonly hasAnyResults: boolean;
  readonly bothLoadedAndEmpty: boolean;
}

function sourceToDisplay(
  source: SearchSource | undefined,
  previous: readonly MediaItem[],
  hasPrevious: boolean,
  scope: SearchScope,
): SourceDisplayState {
  if (!source || source.kind === 'pending') {
    return hasPrevious
      ? { kind: 'loaded', items: filterSearchItemsByScope(previous, scope) }
      : { kind: 'loading' };
  }
  if (source.kind === 'failed') {
    return { kind: 'failed' };
  }
  return { kind: 'loaded', items: filterSearchItemsByScope(source.items, scope) };
}

export function deriveStagedSearchView(
  staged: StagedSearch | null,
  previousServer: readonly MediaItem[],
  previousCatalog: readonly MediaItem[],
  scope: SearchScope,
): StagedSearchViewState {
  const serverPending = !staged || staged.server.kind === 'pending';
  const catalogPending = !staged || staged.catalog.kind === 'pending';
  const hasPrevious = previousServer.length > 0 || previousCatalog.length > 0;
  const isUpdating = (serverPending || catalogPending) && hasPrevious;

  const server = sourceToDisplay(staged?.server, previousServer, hasPrevious, scope);
  const rawCatalog = sourceToDisplay(staged?.catalog, previousCatalog, hasPrevious, scope);
  const catalog = rawCatalog.kind === 'loaded'
    ? { kind: 'loaded' as const, items: excludeServerSearchMatches(rawCatalog.items, server.kind === 'loaded' ? server.items : []) }
    : rawCatalog;

  const rawServerCount = staged?.server.kind === 'loaded' ? staged.server.items.length : 0;
  const rawCatalogCount = staged?.catalog.kind === 'loaded' ? staged.catalog.items.length : 0;
  const atCap = !serverPending && !catalogPending && rawServerCount + rawCatalogCount >= SEARCH_RESULT_LIMIT;

  const displayedServer = server.kind === 'loaded' ? server.items : [];
  const displayedCatalog = catalog.kind === 'loaded' ? catalog.items : [];
  const catalogHasUnknownAvailability = displayedCatalog.some(
    (item) => item.availability.kind === 'unknown',
  );
  const hasAnyResults = displayedServer.length > 0 || displayedCatalog.length > 0;
  const bothLoadedAndEmpty =
    staged?.server.kind === 'loaded' &&
    staged.catalog.kind === 'loaded' &&
    !hasAnyResults;

  return {
    server,
    catalog,
    isUpdating,
    atCap,
    catalogHasUnknownAvailability,
    hasAnyResults,
    bothLoadedAndEmpty,
  };
}

export function searchCardFocusId(section: string, item: MediaItem): string {
  return `search-${section}-${item.type}-${item.ratingKey}`;
}

export interface PersistedSearchScreenState {
  sessionScope: string;
  queryText: string;
  scope: SearchScope;
  staged: StagedSearch | null;
  previousServer: MediaItem[];
  previousCatalog: MediaItem[];
  focusedFocusId: string | null;
  scrollTop: number;
  rowScrollLeft: number;
}

const QUERY_KEY = 'reelhouse_search_query';
const MAX_SAVED_SCOPES = 4;
let savedScreenState: PersistedSearchScreenState | null = null;
const observedSessions = new WeakSet<SessionStore>();

type StoredQueries = Record<string, { queryText: string; scope: SearchScope }>;

export function searchSessionScope(authToken: string, serverId: string): string {
  return `${scopeFingerprint(authToken)}:${serverId}`;
}

export function observeSearchSession(store: SessionStore): void {
  if (observedSessions.has(store)) return;
  observedSessions.add(store);
  store.subscribe(({ authToken, selectedServer }) => {
    if (!authToken) {
      clearSavedSearchState();
      return;
    }
    const scope = selectedServer ? searchSessionScope(authToken, selectedServer.id) : null;
    if (savedScreenState?.sessionScope !== scope) savedScreenState = null;
  });
}

function readStoredQueries(): StoredQueries {
  try {
    const stored: unknown = JSON.parse(window.sessionStorage.getItem(QUERY_KEY) ?? 'null');
    // Older builds kept one entry with a sessionScope field; it starts fresh.
    return stored && typeof stored === 'object' && !('sessionScope' in stored) ? stored as StoredQueries : {};
  } catch {
    return {};
  }
}

/** Keeps the query and scope per account and server, newest last, bounded. */
export function rememberSearchQuery(
  stored: StoredQueries, sessionScope: string, queryText: string, scope: SearchScope,
): StoredQueries {
  const next = { ...stored };
  delete next[sessionScope];
  next[sessionScope] = { queryText, scope };
  const keys = Object.keys(next);
  for (const old of keys.slice(0, Math.max(0, keys.length - MAX_SAVED_SCOPES))) delete next[old];
  return next;
}

export function getSavedSearchState(sessionScope: string): PersistedSearchScreenState | null {
  if (savedScreenState?.sessionScope === sessionScope) return savedScreenState;
  const stored = readStoredQueries()[sessionScope];
  if (typeof stored?.queryText !== 'string') return null;
  const scope = SEARCH_SCOPES.find(({ id }) => id === stored.scope)?.id ?? 'all';
  return { sessionScope, queryText: stored.queryText, scope, staged: null, previousServer: [],
    previousCatalog: [], focusedFocusId: null, scrollTop: 0, rowScrollLeft: 0 };
}

export function setSavedSearchState(state: PersistedSearchScreenState): void {
  savedScreenState = state;
  const { sessionScope, queryText, scope } = state;
  try {
    const next = rememberSearchQuery(readStoredQueries(), sessionScope, queryText, scope);
    window.sessionStorage.setItem(QUERY_KEY, JSON.stringify(next));
  } catch {
    // In-memory state still restores Back when storage is unavailable.
  }
}

export function clearSavedSearchState(): void {
  savedScreenState = null;
  try {
    window.sessionStorage.removeItem(QUERY_KEY);
  } catch {
    // Storage may be unavailable.
  }
}

// ---------------------------------------------------------------------------
// R2 S1/S2: letter grid, best match, dim-while-typing, "Did you mean" (mirrors TV SearchKeys.kt /
// SearchResults.kt).

export const SEARCH_KEY_COLUMNS = 6;
export const SEARCH_QUERY_MAX = 60;
export const SEARCH_FIRST_KEY = 'a';

export type SearchKeyKind = 'char' | 'space' | 'delete' | 'clear';

export interface SearchKey {
  readonly id: string;
  readonly kind: SearchKeyKind;
  readonly span: number;
}

export const SEARCH_KEY_ROWS: readonly (readonly SearchKey[])[] = (() => {
  const chars = 'abcdefghijklmnopqrstuvwxyz1234567890'.split('').map(
    (id): SearchKey => ({ id, kind: 'char', span: 1 }),
  );
  const rows: SearchKey[][] = [];
  for (let i = 0; i < chars.length; i += SEARCH_KEY_COLUMNS) rows.push(chars.slice(i, i + SEARCH_KEY_COLUMNS));
  rows.push([
    { id: 'space', kind: 'space', span: 2 },
    { id: 'delete', kind: 'delete', span: 2 },
    { id: 'clear', kind: 'clear', span: 2 },
  ]);
  return rows;
})();

/** The key whose right edge is the grid's right edge: Right from it goes to the results. */
export function isLastSearchKeyColumn(keyId: string): boolean {
  return SEARCH_KEY_ROWS.some((row) => row[row.length - 1]?.id === keyId);
}

/** The query after pressing a key. Space never leads or doubles; the query is capped. */
export function applySearchKey(query: string, key: SearchKey): string {
  switch (key.kind) {
    case 'char':
      return query.length >= SEARCH_QUERY_MAX ? query : query + key.id;
    case 'space':
      return query.trim() === '' || query.endsWith(' ') || query.length >= SEARCH_QUERY_MAX ? query : `${query} `;
    case 'delete':
      return query.slice(0, -1);
    case 'clear':
      return '';
  }
}

export interface SearchResultLayout {
  readonly best: MediaItem | null;
  readonly server: MediaItem[];
  readonly catalog: MediaItem[];
}

const BEST_PROGRESS_WINDOW = 5;

function sameTitle(item: MediaItem, query: string): boolean {
  const q = query.toLowerCase();
  return itemPrimaryTitle(item).trim().toLowerCase() === q || item.title.trim().toLowerCase() === q;
}

/**
 * Best match: on your server wins (a title you are part way through among the top 5, then an
 * exact title, then the top hit); only when nothing is on your server does the catalog supply it.
 */
export function layoutSearchResults(
  query: string,
  server: readonly MediaItem[],
  catalog: readonly MediaItem[],
): SearchResultLayout {
  const q = query.trim();
  const best =
    server.slice(0, BEST_PROGRESS_WINDOW).find(isItemPartiallyWatched) ??
    server.find((item) => sameTitle(item, q)) ??
    server[0] ??
    catalog.find((item) => sameTitle(item, q)) ??
    catalog[0] ??
    null;
  return {
    best,
    server: server.filter((item) => item !== best),
    catalog: catalog.filter((item) => item !== best),
  };
}

export type BestActionKind = 'resume' | 'play' | 'episodes' | 'details';

export interface BestAction {
  readonly kind: BestActionKind;
  /** Library key to play; null when activating opens the title page. */
  readonly playKey: string | null;
  readonly sublabel: string | null;
}

/** What activating the best match does: Resume or Play a film or episode, otherwise open its page. */
export function bestMatchAction(item: MediaItem): BestAction {
  const key = itemLibraryRatingKey(item);
  const playable = key !== null && (item.type.toLowerCase() === 'movie' || isItemEpisode(item));
  if (playable && isItemPartiallyWatched(item)) return { kind: 'resume', playKey: key, sublabel: itemRemainingLabel(item) };
  if (playable) return { kind: 'play', playKey: key, sublabel: formatRuntime(item.durationMs) };
  if (key !== null) return { kind: 'episodes', playKey: null, sublabel: null };
  return { kind: 'details', playKey: null, sublabel: null };
}

/** Results dim to 60% while they belong to an older query or a source is refreshing (no skeletons). */
export function searchResultsDimmed(trimmedQuery: string, shownQuery: string, isUpdating: boolean): boolean {
  return trimmedQuery.length > 0 && (isUpdating || trimmedQuery.toLowerCase() !== shownQuery.toLowerCase());
}

function editDistance(a: string, b: string): number {
  let prev = Array.from({ length: b.length + 1 }, (_, j) => j);
  for (let i = 1; i <= a.length; i += 1) {
    const cur = [i];
    for (let j = 1; j <= b.length; j += 1) {
      const cost = a[i - 1] === b[j - 1] ? 0 : 1;
      cur[j] = Math.min(prev[j]! + 1, cur[j - 1]! + 1, prev[j - 1]! + cost);
    }
    prev = cur;
  }
  return prev[b.length]!;
}

/** "Did you mean" for a query with no matches: the closest candidate within two edits, if any. */
export function didYouMean(query: string, candidates: readonly string[]): string | null {
  const q = query.trim().toLowerCase();
  if (q.length < 3) return null;
  let best: string | null = null;
  let bestDistance = Infinity;
  for (const raw of candidates) {
    const candidate = raw.trim().toLowerCase();
    if (!candidate || candidate === q) continue;
    const distance = editDistance(q, candidate);
    if (distance <= 2 && distance <= Math.floor(candidate.length / 2) && distance < bestDistance) {
      best = candidate;
      bestDistance = distance;
    }
  }
  return best;
}
