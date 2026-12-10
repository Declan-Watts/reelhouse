import { scopeFingerprint } from '../../data/sessionStore';
import type { LibrarySection, MediaItem } from '../../data/plexModels';
import type { FirstCharacter, GenreGroup } from '../../data/reelhouseContracts';
import type { BrowseBarState, BrowsePageState } from './browseState';

export interface BrowseSessionSnapshot {
  readonly scopeKey: string;
  readonly bar: BrowseBarState;
  readonly queryKey: string;
  readonly page: BrowsePageState;
  readonly firstCharacters: FirstCharacter[];
  readonly scrollTop: number;
  readonly scrollByGridKey: Record<string, number>;
  readonly anchorKey: string | null;
  readonly lastGenreBySection: Record<string, string>;
  readonly lastCollectionBySection: Record<string, string>;
  readonly rememberedSectionByType: Record<string, string>;
  readonly criticSupportBySection: Record<string, boolean>;
  readonly sections: LibrarySection[] | null;
  readonly genresBySection: Record<string, { groups: GenreGroup[]; rawCount: number }>;
  readonly collectionsBySection: Record<string, MediaItem[]>;
}

let cachedSnapshot: BrowseSessionSnapshot | null = null;

export function browseScopeKey(serverId: string, authToken: string | null): string {
  return `${serverId}::${authToken ? scopeFingerprint(authToken) : ''}`;
}

export function buildBrowseGridScrollKey(
  bar: BrowseBarState,
  windowOffset: number,
): string {
  const sec = bar.sectionId ?? '';
  if (bar.genreSlug) {
    if (bar.tmdbList && !bar.genreServer) return `tmdb:${sec}:${bar.genreSlug}:${bar.tmdbList}:${bar.tmdbSort ?? ''}`;
    if (bar.genreServer === false) return `discover:${sec}:${bar.genreSlug}`;
    return `genre:${sec}:${bar.genreSlug}:${bar.sort}:${bar.genreUnwatched ? '1' : '0'}:${windowOffset}`;
  }
  if (bar.collectionKey) {
    return `col:${bar.collectionKey}:${windowOffset}`;
  }
  if (bar.view === 'genres') return `genres:${sec}`;
  if (bar.view === 'collections') return `collections:${sec}`;
  return `lib:${sec}:${bar.view}:${bar.sort}:${windowOffset}`;
}

export function buildBrowseQueryKey(
  bar: BrowseBarState,
  genreTagIds: readonly string[] = [],
): string {
  return [
    bar.sectionId ?? '',
    bar.view,
    bar.sort,
    bar.genreSlug ?? '',
    bar.genreUnwatched ? '1' : '0',
    genreTagIds.join(','),
    bar.collectionKey ?? '',
  ].join('|');
}

export function readBrowseSession(scopeKey: string): BrowseSessionSnapshot | null {
  if (!cachedSnapshot || cachedSnapshot.scopeKey !== scopeKey) {
    return null;
  }
  return cachedSnapshot;
}

export function writeBrowseSession(snapshot: BrowseSessionSnapshot): void {
  cachedSnapshot = snapshot;
}

export function clearBrowseSession(): void {
  cachedSnapshot = null;
}
