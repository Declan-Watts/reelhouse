import { isItemInLibrary, itemDiscoverRatingKey, itemPrimaryTitle, type MediaItem } from '../../data/plexModels';
import { selectContinueEpisode, type PlexSeason } from '../../data/plexShow';
import { orderSavedTitles } from '../../data/watchlistStore';
import { Vocabulary } from '../kit/vocabulary';

export type WatchlistSort = 'saved' | 'title';

export function watchlistSortOptionLabel(sort: WatchlistSort, hasTimestamps: boolean): string {
  if (sort === 'title') return 'Title';
  return hasTimestamps ? 'Newest saved' : 'Saved order';
}

export function watchlistSortChipLabel(sort: WatchlistSort, hasTimestamps: boolean): string {
  return `Sort: ${watchlistSortOptionLabel(sort, hasTimestamps)}`;
}

export interface WatchlistGroups {
  readonly ready: MediaItem[];
  readonly waiting: MediaItem[];
  readonly unknown: MediaItem[];
  readonly hasTimestamps: boolean;
}

export function watchlistCardKey(item: MediaItem): string {
  return itemDiscoverRatingKey(item) ?? item.ratingKey;
}

export function orderedWatchlistKeys(groups: WatchlistGroups): string[] {
  return [
    ...groups.ready.map(watchlistCardKey),
    ...groups.waiting.map(watchlistCardKey),
    ...groups.unknown.map(watchlistCardKey),
  ];
}

export function groupWatchlistItems(
  items: readonly MediaItem[],
  sort: WatchlistSort,
): WatchlistGroups {
  const hasTimestamps = items.some((item) => item.watchlistedAt !== undefined);
  const readyRaw: MediaItem[] = [];
  const waitingRaw: MediaItem[] = [];
  const unknownRaw: MediaItem[] = [];

  for (const item of items) {
    if (item.availability.kind === 'inLibrary') {
      readyRaw.push(item);
    } else if (item.availability.kind === 'notInLibrary') {
      waitingRaw.push(item);
    } else {
      unknownRaw.push(item);
    }
  }

  const compareTitle = (a: MediaItem, b: MediaItem) =>
    itemPrimaryTitle(a).toLowerCase().localeCompare(itemPrimaryTitle(b).toLowerCase());

  const ready =
    sort === 'title' ? [...readyRaw].sort(compareTitle) : orderSavedTitles(readyRaw);

  const waiting =
    sort === 'title' ? [...waitingRaw].sort(compareTitle) : orderSavedTitles(waitingRaw);

  const unknown =
    sort === 'title' ? [...unknownRaw].sort(compareTitle) : orderSavedTitles(unknownRaw);

  return {
    ready,
    waiting,
    unknown,
    hasTimestamps,
  };
}

export function selectWatchlistSuggestions(
  trending: readonly MediaItem[],
  limit = 3,
): MediaItem[] {
  if (limit <= 0 || trending.length === 0) return [];
  const top = trending.slice(0, limit);
  if (top.some((item) => isItemInLibrary(item))) return top;
  const firstOnServer = trending.find((item) => isItemInLibrary(item));
  if (!firstOnServer) return top;
  return [firstOnServer, ...top.slice(0, limit - 1)];
}

export function nextFocusKeyAfterRemoval(
  orderedKeys: readonly string[],
  removedKey: string,
): string | null {
  const idx = orderedKeys.indexOf(removedKey);
  if (idx < 0) return orderedKeys[0] ?? null;
  const remaining = orderedKeys.filter((k) => k !== removedKey);
  if (remaining.length === 0) return null;
  return remaining[Math.min(idx, remaining.length - 1)] ?? null;
}

/** A show key has no media, so Play on a show starts the same next episode Home and Detail pick. */
export function watchlistNeedsEpisode(item: MediaItem): boolean {
  return item.type.toLowerCase() === 'show';
}

export function watchlistShowPlayTarget(
  seasons: PlexSeason[],
): { ratingKey: string; fromStart: boolean } | null {
  const target = selectContinueEpisode(seasons.flatMap((season) => season.episodes));
  return target ? { ratingKey: target.episode.ratingKey, fromStart: target.restartingShow } : null;
}

/** Only a confirmed "not on your server" earns Download; an unchecked server keeps Watchlist. */
export function suggestionMaybeOnServer(item: MediaItem): boolean {
  return item.availability.kind !== 'notInLibrary';
}

export function suggestionSavedToast(item: MediaItem): string {
  return suggestionMaybeOnServer(item) ? Vocabulary.TOAST_WATCHLIST_SAVED : Vocabulary.TOAST_DOWNLOAD_SAVED;
}
