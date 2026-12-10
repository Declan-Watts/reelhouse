import type { MediaItem, PlexMetadataDto } from './plexModels';

/** A positive playback offset takes precedence over a play count. Times are milliseconds. */
export type WatchState =
  | { kind: 'inProgress'; offset: number; duration: number | null }
  | { kind: 'watched' }
  | { kind: 'unwatched' };

/** Available when the server reports a positive leaf count. Counts describe the entire title. */
export interface ShowProgress { viewed: number; total: number }

export interface PlexCredit { id?: string; tag: string; role?: string; thumb?: string }
export interface PlexImage { type: string; url?: string }
export interface PlexMarker { type: string; startTimeOffset: number; endTimeOffset: number; final: boolean }
export interface PlexChapter { id?: number; tag?: string; startTimeOffset: number; endTimeOffset: number; thumb?: string }
export interface PlexIdentity { username?: string; title?: string; thumb?: string }

/** Evidence from the approved priming response for the current playback attempt. */
export interface TranscodeDecision {
  generalDecisionCode?: number;
  generalDecisionText?: string;
  directPlayDecisionCode?: number;
  directPlayDecisionText?: string;
  transcodeDecisionCode?: number;
  transcodeDecisionText?: string;
  containerDecision?: string;
  streams: TranscodeStreamDecision[];
  width?: number;
  height?: number;
}

export interface TranscodeStreamDecision { streamType: number; decision: string; codec?: string }

/** Absent matches are unknown until the current relevant library indexes are checked. */
export type Availability = { kind: 'available'; key: string } | { kind: 'missing' } | { kind: 'unknown' };
export type Membership = 'member' | 'notMember' | 'unknown';
export type ReduceMotion = 'system' | 'on' | 'off';

export type LibrarySort = 'titleSort' | 'addedAt:desc' | 'originallyAvailableAt:desc' | 'rating:desc';
export interface LibraryQuery {
  sort?: LibrarySort;
  unwatched?: boolean;
  genreIds?: readonly string[];
  actorId?: string;
}

/** A null total means Plex did not supply a reliable count. A null cursor stops pagination. */
export interface LibraryPage { items: MediaItem[]; totalSize: number | null; nextOffset: number | null }

export interface FirstCharacter { label: string; count: number; offset: number }
export interface GenreGroup { label: string; slug: string; tagIds: string[] }

/** Header request includes On Deck. Seasons and their episodes load independently. */
export interface ShowHeader { metadata: PlexMetadataDto; onDeckEpisode: PlexMetadataDto | null }

export type SearchSource = { kind: 'pending' } | { kind: 'loaded'; items: MediaItem[] } | { kind: 'failed'; error: unknown };
export interface StagedSearch { generation: number; server: SearchSource; catalog: SearchSource }

export type LibraryMutation =
  | { kind: 'watched'; key: string; watched: boolean }
  | { kind: 'removeContinueWatching'; key: string }
  | { kind: 'removeWatchlist'; item: MediaItem };

export interface MutationFailure { action: LibraryMutation; error: unknown }

export interface MutationCommit {
  action: LibraryMutation;
  sequence: number;
  serverId: string;
  scopeGeneration: number;
}

/** Pending is undoable for five seconds. In-flight writes remain overlaid until they settle. */
export interface MutationState {
  pending: LibraryMutation | null;
  inFlight: readonly LibraryMutation[];
  failure: MutationFailure | null;
  committed?: MutationCommit | null;
}

export interface WatchlistSnapshot {
  version: number;
  items: readonly MediaItem[];
  loaded: boolean;
  absentKeys: ReadonlySet<string>;
}

export interface SavedBrowseState {
  sectionId: string;
  view: string;
  sort: string;
  unwatched?: boolean;
  genreSlug?: string;
  collectionKey?: string;
  offset?: number;
  focusedKey?: string;
}
