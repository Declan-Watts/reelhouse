import type { LibraryMutation, Membership } from '../../data/reelhouseContracts';
import {
  itemDiscoverRatingKey,
  itemLibraryRatingKey,
  itemWatchState,
  type MediaItem,
} from '../../data/plexModels';

/** Quick actions for one title, shared by every options sheet (R5-HOLD). Mirrors TV TitleActions.kt. */
export type TitleAction =
  | 'play'
  | 'resume'
  | 'open'
  | 'markWatched'
  | 'markUnwatched'
  | 'removeContinueWatching'
  | 'addToWatchlist'
  | 'removeFromWatchlist';

/** Words for the title sheet and its toasts. Matches TV TitleActionsCopy. */
export const TitleActionsCopy = {
  PLAY: 'Play',
  RESUME: 'Resume',
  OPEN: 'Open',
  MARK_WATCHED: 'Mark as watched',
  MARK_UNWATCHED: 'Mark as unwatched',
  REMOVE_CONTINUE: 'Remove from Continue Watching',
  ADD_WATCHLIST: 'Add to watchlist',
  REMOVE_WATCHLIST: 'Remove from watchlist',
  MARKED_WATCHED: 'Marked as watched',
  MARKED_UNWATCHED: 'Marked as unwatched',
  REMOVED_CONTINUE: 'Removed from Continue Watching',
  ADDED_WATCHLIST: 'Added to your watchlist',
  REMOVED_WATCHLIST: 'Removed from your watchlist',
} as const;

export const titleActionLabel: Record<TitleAction, string> = {
  play: TitleActionsCopy.PLAY,
  resume: TitleActionsCopy.RESUME,
  open: TitleActionsCopy.OPEN,
  markWatched: TitleActionsCopy.MARK_WATCHED,
  markUnwatched: TitleActionsCopy.MARK_UNWATCHED,
  removeContinueWatching: TitleActionsCopy.REMOVE_CONTINUE,
  addToWatchlist: TitleActionsCopy.ADD_WATCHLIST,
  removeFromWatchlist: TitleActionsCopy.REMOVE_WATCHLIST,
};

export function titleActionDone(action: TitleAction): string {
  switch (action) {
    case 'markWatched': return TitleActionsCopy.MARKED_WATCHED;
    case 'markUnwatched': return TitleActionsCopy.MARKED_UNWATCHED;
    case 'removeContinueWatching': return TitleActionsCopy.REMOVED_CONTINUE;
    case 'addToWatchlist': return TitleActionsCopy.ADDED_WATCHLIST;
    case 'removeFromWatchlist': return TitleActionsCopy.REMOVED_WATCHLIST;
    default: return '';
  }
}

export function titleActionFailed(action: TitleAction): string {
  switch (action) {
    case 'markWatched': return "Couldn't mark as watched";
    case 'markUnwatched': return "Couldn't mark as unwatched";
    case 'removeContinueWatching': return "Couldn't remove from Continue Watching";
    case 'addToWatchlist': return "Couldn't add to your watchlist";
    case 'removeFromWatchlist': return "Couldn't remove from your watchlist";
    default: return 'Something went wrong';
  }
}

export function mutationFailed(mutation: LibraryMutation): string {
  if (mutation.kind === 'watched') return titleActionFailed(mutation.watched ? 'markWatched' : 'markUnwatched');
  return titleActionFailed(mutation.kind === 'removeContinueWatching' ? 'removeContinueWatching' : 'removeFromWatchlist');
}

const isType = (item: MediaItem, ...types: string[]) => types.includes(item.type.toLowerCase());

/** Library key of a movie or episode that plays on the server. */
export function titlePlayKey(item: MediaItem): string | null {
  return isType(item, 'movie', 'episode') ? itemLibraryRatingKey(item) : null;
}

/** Plex marks movies, episodes, seasons and whole shows watched by their library key. */
export function titleWatchedKey(item: MediaItem): string | null {
  return isType(item, 'movie', 'episode', 'show', 'season') ? itemLibraryRatingKey(item) : null;
}

/** Discover key for the watchlist; Plex only saves movies and shows. */
export function titleWatchlistKey(item: MediaItem): string | null {
  return isType(item, 'movie', 'show') ? itemDiscoverRatingKey(item) : null;
}

export interface TitleActionOptions {
  continueWatching?: boolean;
  canPlay?: boolean;
}

/** Actions that apply to [item], in sheet order. Unknown membership falls back to the item's flag. */
export function titleActions(
  item: MediaItem,
  membership: Membership,
  { continueWatching = false, canPlay = true }: TitleActionOptions = {},
): TitleAction[] {
  const actions: TitleAction[] = [];
  if (canPlay && titlePlayKey(item)) actions.push(item.viewOffsetMs > 0 ? 'resume' : 'play');
  actions.push('open');
  if (titleWatchedKey(item)) {
    actions.push(itemWatchState(item).kind === 'watched' ? 'markUnwatched' : 'markWatched');
  }
  if (continueWatching && itemLibraryRatingKey(item)) actions.push('removeContinueWatching');
  if (titleWatchlistKey(item)) {
    const saved = membership === 'unknown' ? item.onWatchlist : membership === 'member';
    actions.push(saved ? 'removeFromWatchlist' : 'addToWatchlist');
  }
  return actions;
}

export type TitleActionEffect =
  | { kind: 'play'; key: string }
  | { kind: 'open' }
  | { kind: 'mutate'; mutation: LibraryMutation }
  | { kind: 'addToWatchlist' };

/** What running an action does. */
export function titleActionEffect(action: TitleAction, item: MediaItem): TitleActionEffect | null {
  switch (action) {
    case 'play':
    case 'resume': {
      const key = titlePlayKey(item);
      return key ? { kind: 'play', key } : null;
    }
    case 'open': return { kind: 'open' };
    case 'markWatched':
    case 'markUnwatched': {
      const key = titleWatchedKey(item);
      return key ? { kind: 'mutate', mutation: { kind: 'watched', key, watched: action === 'markWatched' } } : null;
    }
    case 'removeContinueWatching': {
      const key = itemLibraryRatingKey(item);
      return key ? { kind: 'mutate', mutation: { kind: 'removeContinueWatching', key } } : null;
    }
    case 'addToWatchlist': return titleWatchlistKey(item) ? { kind: 'addToWatchlist' } : null;
    case 'removeFromWatchlist':
      return titleWatchlistKey(item) ? { kind: 'mutate', mutation: { kind: 'removeWatchlist', item } } : null;
  }
}

export const isDestructiveTitleAction = (action: TitleAction) =>
  action === 'removeContinueWatching' || action === 'removeFromWatchlist';
