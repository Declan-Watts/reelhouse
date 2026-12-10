import { mergeGenreGroups } from './libraryBrowse';
import { mapGenreTitleToDiscoverSlug } from './plexDiscoverApi';
import {
  isItemEpisode,
  isItemInLibrary,
  isItemSeason,
  itemDiscoverRatingKey,
  itemLibraryRatingKey,
  metadataToMediaItem,
  parseMetadataDto,
  type MediaItem,
} from './plexModels';

/** Round 7 Home personalisation. Pure logic, kept case-for-case with the TV HomeRecommendations.kt. */

export const MAX_HOME_GENRE_ROWS = 3;
export const MAX_RECOMMENDED_CARDS = 20;
export const MAX_WATCHLIST_CARDS = 30;
export const MAX_TOP_PICK_SEEDS = 3;
export const WATCH_HISTORY_PAGE_SIZE = 100;
export const RECENT_WATCH_SECONDS = 30 * 24 * 60 * 60;
/** Server titles per section for a genre row, like TV. */
export const SERVER_GENRE_PAGE_SIZE = 20;

export type WatchedKind = 'movie' | 'show';

export interface WatchedTitle {
  /** Library key of the movie or the show (episodes roll up to their show). */
  key: string;
  type: WatchedKind;
  guid: string | null;
  genres: readonly string[];
  /** Epoch seconds; 0 when unknown. */
  lastViewedAt: number;
  /** Movie or show item used as a related-titles seed. */
  item: MediaItem;
}

export interface GenreAffinity {
  slug: string;
  label: string;
  score: number;
  titleCount: number;
  lastViewedAt: number;
  types: WatchedKind[];
}

export interface HomeGenreRow {
  slug: string;
  label: string;
  items: MediaItem[];
}

/** Browse slug normalisation, so "Sci-Fi & Fantasy" and "Science Fiction" land where Browse puts them. */
export function genreSlug(title: string): string | null {
  return mergeGenreGroups([{ id: '', title }])[0]?.slug ?? null;
}

function genreLabel(title: string): string {
  return mergeGenreGroups([{ id: '', title }])[0]?.label ?? title.trim();
}

/**
 * The Discover category for a genre label (with the genre-art aliases, e.g. Science Fiction to Sci-Fi & Fantasy),
 * or null when Discover does not know the genre. Same as TV discoverGenreSlug.
 */
export function discoverSlugForGenre(label: string): string | null {
  return mapGenreTitleToDiscoverSlug(label);
}

/** Parses a section listing sorted by lastViewedAt, keeping only titles that have been watched. */
export function parseWatchHistory(body: string): WatchedTitle[] {
  const root = JSON.parse(body) as { MediaContainer?: { Metadata?: unknown } };
  const rows = Array.isArray(root?.MediaContainer?.Metadata) ? root.MediaContainer.Metadata : [];
  return rows.flatMap((raw: unknown) => {
    const dto = parseMetadataDto(raw);
    const viewed = raw && typeof raw === 'object' && 'lastViewedAt' in raw ? Number(raw.lastViewedAt) : 0;
    if (!dto?.ratingKey.trim() || !(viewed > 0)) return [];
    const type = dto.type.toLowerCase();
    if (type !== 'movie' && type !== 'show') return [];
    const item = metadataToMediaItem(dto);
    return [{ key: dto.ratingKey, type, guid: item.guid, genres: item.genres, lastViewedAt: viewed, item }];
  });
}

/** Continue Watching items as watched titles; episodes count for their show. */
export function continueWatchingTitles(items: readonly MediaItem[]): WatchedTitle[] {
  return items.flatMap((item): WatchedTitle[] => {
    const episodeLike = isItemEpisode(item) || isItemSeason(item);
    const key = episodeLike ? item.grandparentRatingKey : itemLibraryRatingKey(item);
    if (!key) return [];
    // Related titles resolve an episode seed to its show.
    if (episodeLike) return [{ key, type: 'show', guid: item.grandparentGuid, genres: [], lastViewedAt: 0, item }];
    if (item.type !== 'movie') return [];
    return [{ key, type: 'movie', guid: item.guid, genres: item.genres, lastViewedAt: 0, item }];
  });
}

/** One entry per movie or show: latest watch time, union of genres, first seen item. */
export function mergeWatchedTitles(titles: readonly WatchedTitle[]): WatchedTitle[] {
  const merged = new Map<string, WatchedTitle>();
  for (const title of titles) {
    const previous = merged.get(title.key);
    if (!previous) {
      merged.set(title.key, title);
      continue;
    }
    const newer = title.lastViewedAt > previous.lastViewedAt ? title : previous;
    merged.set(title.key, {
      ...previous,
      guid: previous.guid ?? title.guid,
      genres: [...new Set([...previous.genres, ...title.genres])],
      lastViewedAt: newer.lastViewedAt,
      item: previous.item.type === previous.type ? previous.item : title.item,
    });
  }
  return [...merged.values()].sort((a, b) => b.lastViewedAt - a.lastViewedAt);
}

/** +1 per title, +1 more when watched in the last 30 days. Shows count once per show. */
export function genreAffinity(titles: readonly WatchedTitle[], nowEpochSec: number): GenreAffinity[] {
  const scores = new Map<string, GenreAffinity>();
  for (const title of mergeWatchedTitles(titles)) {
    const recent = title.lastViewedAt > 0 && nowEpochSec - title.lastViewedAt <= RECENT_WATCH_SECONDS;
    const seen = new Set<string>();
    for (const genre of title.genres) {
      const slug = genreSlug(genre);
      if (!slug || seen.has(slug)) continue;
      seen.add(slug);
      const entry = scores.get(slug) ?? {
        slug, label: genreLabel(genre), score: 0, titleCount: 0, lastViewedAt: 0, types: [],
      };
      entry.score += recent ? 2 : 1;
      entry.titleCount += 1;
      entry.lastViewedAt = Math.max(entry.lastViewedAt, title.lastViewedAt);
      if (!entry.types.includes(title.type)) entry.types.push(title.type);
      scores.set(slug, entry);
    }
  }
  return [...scores.values()];
}

/** Score >= 2 and at least 2 titles; highest score first, ties by most recent watch. */
export function topGenres(affinity: readonly GenreAffinity[], limit = MAX_HOME_GENRE_ROWS): GenreAffinity[] {
  return affinity
    .filter((genre) => genre.score >= 2 && genre.titleCount >= 2)
    .sort((a, b) => b.score - a.score || b.lastViewedAt - a.lastViewedAt || a.slug.localeCompare(b.slug))
    .slice(0, limit);
}

/** The most recent distinct watched titles. */
export function selectTopPickSeeds(titles: readonly WatchedTitle[], limit = MAX_TOP_PICK_SEEDS): WatchedTitle[] {
  return mergeWatchedTitles(titles).slice(0, limit);
}

/** Identity used to dedupe across rows: GUID, then Discover key, then rating key. */
export function recommendationKey(item: MediaItem): string {
  return item.guid?.trim() || itemDiscoverRatingKey(item) || item.ratingKey;
}

export function watchedKeys(titles: readonly WatchedTitle[]): Set<string> {
  const keys = new Set<string>();
  for (const title of titles) {
    keys.add(title.key);
    if (title.guid?.trim()) keys.add(title.guid.trim());
  }
  return keys;
}

export function isWatchedTitle(item: MediaItem, watched: ReadonlySet<string>): boolean {
  const guid = item.guid?.trim();
  const local = itemLibraryRatingKey(item);
  return Boolean((guid && watched.has(guid)) || (local && watched.has(local)));
}

export function roundRobin<T>(lists: readonly (readonly T[])[]): T[] {
  const result: T[] = [];
  const longest = Math.max(0, ...lists.map((list) => list.length));
  for (let i = 0; i < longest; i++) {
    for (const list of lists) {
      const item = list[i];
      if (item !== undefined) result.push(item);
    }
  }
  return result;
}

function distinctUnwatched(items: readonly MediaItem[], watched: ReadonlySet<string>, limit = Infinity): MediaItem[] {
  const seen = new Set<string>();
  const result: MediaItem[] = [];
  for (const item of items) {
    const key = recommendationKey(item);
    if (seen.has(key) || isWatchedTitle(item, watched)) continue;
    seen.add(key);
    result.push(item);
    if (result.length >= limit) break;
  }
  return result;
}

/** Related titles of each seed round-robin, then genre row 1, deduped, watched dropped, up to 20. */
export function buildTopPicks(
  seedRelated: readonly (readonly MediaItem[])[],
  firstGenreRow: readonly MediaItem[],
  watched: ReadonlySet<string>,
): MediaItem[] {
  return distinctUnwatched([...roundRobin(seedRelated), ...firstGenreRow], watched, MAX_RECOMMENDED_CARDS);
}

/**
 * Discover (trending then fan favourites), then the server's unwatched titles, in the genre's media types.
 * Uncapped: claimRecommendationRows removes titles shown in earlier rows first, then caps at 20.
 */
export function buildGenreRowCandidates(
  discover: readonly MediaItem[],
  server: readonly MediaItem[],
  watched: ReadonlySet<string>,
  types: readonly string[],
): MediaItem[] {
  const wanted = new Set(types.map((type) => type.toLowerCase()));
  const items = [...discover, ...server].filter((item) => wanted.has(item.type.toLowerCase()));
  return distinctUnwatched(items, watched);
}

/**
 * Claims titles top-down so each shows in at most one recommendation row.
 * Each list keeps its own order and fills from later candidates.
 */
export function claimRecommendationRows(lists: readonly (readonly MediaItem[])[], limit = MAX_RECOMMENDED_CARDS): MediaItem[][] {
  const claimed = new Set<string>();
  return lists.map((list) => {
    const row: MediaItem[] = [];
    for (const item of list) {
      const key = recommendationKey(item);
      if (claimed.has(key)) continue;
      claimed.add(key);
      row.push(item);
      if (row.length >= limit) break;
    }
    return row;
  });
}

/** Watchlist row: titles on the server first (newest additions first), then the rest in watchlist order. */
export function orderHomeWatchlist(items: readonly MediaItem[]): MediaItem[] {
  // Same order as splitWatchlist's Ready group, without importing the repository here.
  const ready = items.filter(isItemInLibrary)
    .sort((a, b) => (b.libraryAddedAt ?? Number.NEGATIVE_INFINITY) - (a.libraryAddedAt ?? Number.NEGATIVE_INFINITY));
  return [...ready, ...items.filter((item) => !isItemInLibrary(item))].slice(0, MAX_WATCHLIST_CARDS);
}

/** Explore genres with the user's top genres first, in affinity order; everything else keeps its order. */
export function orderExploreGenres<T extends { title: string }>(genres: readonly T[], topSlugs: readonly string[]): T[] {
  const rank = (genre: T) => {
    const index = topSlugs.indexOf(genreSlug(genre.title) ?? '');
    return index < 0 ? topSlugs.length : index;
  };
  return genres.map((genre, index) => ({ genre, index, rank: rank(genre) }))
    .sort((a, b) => a.rank - b.rank || a.index - b.index)
    .map(({ genre }) => genre);
}
