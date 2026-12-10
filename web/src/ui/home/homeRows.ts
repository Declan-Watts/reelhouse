import {
  extractDiscoverRatingKey,
  isItemEpisode,
  isItemInLibrary,
  isItemSeason,
  itemDiscoverRatingKey,
  itemDetailRatingKey,
  type LibraryGenre,
  type LibrarySection,
  type MediaItem,
  type MediaRow,
} from '../../data/plexModels';
import {
  ROW_CONTINUE_WATCHING,
  ROW_ON_DECK,
  ROW_RECENTLY_ADDED,
} from '../../data/plexServerApi';
import { claimRecommendationRows, orderExploreGenres, type HomeGenreRow } from '../../data/homeRecommendations';
import { formatCount, genreForYou, Vocabulary } from '../kit/vocabulary';
import { CARD_BADGES, cardBadge, isUnreleased, type CardBadge } from '../components/badges';

export const ROW_YOUR_WATCHLIST = 'your_watchlist';
export const ROW_TOP_PICKS = 'top_picks';
export const ROW_BECAUSE_YOU_WATCHED = 'because_you_watched';
export const ROW_EXPLORE_GENRES = 'explore_genres';
export const ROW_TRENDING = 'home.trending-plex';
export const NEW_WATCHLIST_WINDOW_SECONDS = 7 * 24 * 60 * 60;

export const genreRowId = (slug: string) => `genre_for_you_${slug}`;

export interface HomeGenre {
  sectionId: string;
  genreId: string;
  title: string;
}

export type HomeMediaRowKind =
  | 'CONTINUE_WATCHING'
  | 'ON_DECK'
  | 'WATCHLIST'
  | 'RECENTLY_ADDED'
  | 'DISCOVER'
  | 'RECOMMENDED'
  | 'GENRE'
  | 'BECAUSE_YOU_WATCHED';

export type HomeRow =
  | {
      readonly type: 'media';
      readonly id: string;
      readonly title: string;
      readonly row: MediaRow;
      readonly kind: HomeMediaRowKind;
      readonly groupLabels?: ReadonlyMap<string, string>;
    }
  | {
      readonly type: 'genres';
      readonly id: string;
      readonly title: string;
      readonly genres: HomeGenre[];
    };

export function isAddedWithinLast7Days(
  libraryAddedAtEpochSec: number | null | undefined,
  nowEpochSec: number,
): boolean {
  if (libraryAddedAtEpochSec == null || libraryAddedAtEpochSec <= 0) return false;
  return libraryAddedAtEpochSec >= nowEpochSec - NEW_WATCHLIST_WINDOW_SECONDS;
}

export function readyWatchlistBadge(
  item: MediaItem,
  nowEpochSec: number,
  today?: string,
): CardBadge | null {
  if (isItemInLibrary(item) && isAddedWithinLast7Days(item.libraryAddedAt, nowEpochSec)) {
    return CARD_BADGES.new;
  }
  return cardBadge(item, today);
}

export function homeCardBadge(
  item: MediaItem,
  rowKind: HomeMediaRowKind,
  nowEpochSec: number,
  today?: string,
): CardBadge | null {
  switch (rowKind) {
    case 'WATCHLIST':
      return readyWatchlistBadge(item, nowEpochSec, today);
    case 'DISCOVER':
    case 'RECOMMENDED':
    case 'GENRE':
    case 'BECAUSE_YOU_WATCHED':
      return cardBadge(item, today);
    case 'CONTINUE_WATCHING':
    case 'ON_DECK':
    case 'RECENTLY_ADDED':
      return null;
  }
}

/** Watchlist row badge: New for fresh arrivals, Coming soon for unreleased titles. Not on your server comes from the card. */
export function watchlistCardBadge(item: MediaItem, nowEpochSec: number, today?: string): CardBadge | null {
  if (isItemInLibrary(item)) return isAddedWithinLast7Days(item.libraryAddedAt, nowEpochSec) ? CARD_BADGES.new : null;
  return isUnreleased(item, today) ? CARD_BADGES.coming_soon : null;
}

/** Card badge label on Home: watchlist status, or the Browse Discover "On your server" badge on genre rows. */
export function homeCardBadgeLabel(item: MediaItem, rowKind: HomeMediaRowKind, nowEpochSec: number, today?: string): string | null {
  if (rowKind === 'WATCHLIST') return watchlistCardBadge(item, nowEpochSec, today)?.label ?? null;
  if (rowKind === 'GENRE' && isItemInLibrary(item)) return Vocabulary.ON_YOUR_SERVER;
  return null;
}

export function relatedSeedDiscoverKey(item: MediaItem): string | null {
  if (isItemEpisode(item) || isItemSeason(item)) {
    const gpKey = extractDiscoverRatingKey(item.grandparentGuid);
    if (gpKey) return gpKey;
  }
  return itemDiscoverRatingKey(item);
}

export function selectRelatedSeed(libraryRows: readonly MediaRow[]): MediaItem | null {
  const cw = libraryRows.find((r) => r.id === ROW_CONTINUE_WATCHING)?.items ?? [];
  const onDeck = libraryRows.find((r) => r.id === ROW_ON_DECK)?.items ?? [];
  const candidates = [...cw, ...onDeck];
  return candidates.find((item) => relatedSeedDiscoverKey(item) !== null) ?? null;
}

export function collectHomeGenres(
  genresBySection: ReadonlyArray<readonly [LibrarySection, readonly LibraryGenre[]]>,
): HomeGenre[] {
  const seenTitles = new Set<string>();
  const collected: HomeGenre[] = [];
  for (const [section, genres] of genresBySection) {
    for (const genre of genres) {
      const normalized = genre.title.trim();
      if (normalized.length === 0) continue;
      const lower = normalized.toLowerCase();
      if (!seenTitles.has(lower)) {
        seenTitles.add(lower);
        collected.push({ sectionId: section.id, genreId: genre.id, title: normalized });
      }
    }
  }
  return collected;
}

export interface AssembleHomeRowsInput {
  libraryRows: readonly MediaRow[];
  watchlist?: readonly MediaItem[];
  discoverRows?: readonly MediaRow[];
  becauseYouWatchedTitle?: string | null;
  relatedItems?: readonly MediaItem[];
  genres?: readonly HomeGenre[];
  topPicks?: readonly MediaItem[];
  genreRows?: readonly HomeGenreRow[];
  topGenreSlugs?: readonly string[];
}

const isTrendingRow = (row: MediaRow) => row.id === ROW_TRENDING;

function mediaRow(id: string, title: string, items: readonly MediaItem[], kind: HomeMediaRowKind): HomeRow {
  return { type: 'media', id, title, kind, row: { id, title, cardStyle: 'POSTER_2_3', items: [...items] } };
}

/**
 * Assembles Home rows in Round 7 order, dropping any empty row:
 * 1. Continue Watching (and deduplicated On Deck if present)
 * 2. Your watchlist
 * 3. Top picks for you
 * 4. Trending now
 * 5. Because you watched {title}
 * 6. {Genre} for you, up to 3
 * 7. Other Discover rows (Most watchlisted, Coming soon)
 * 8. Recently Added
 * 9. Explore genres, the user's top genres first
 * A title shows in at most one of Top picks, Because you watched and the genre rows.
 */
export function assembleHomeRows(input: AssembleHomeRowsInput): HomeRow[] {
  const {
    libraryRows,
    watchlist = [],
    discoverRows = [],
    becauseYouWatchedTitle = null,
    relatedItems = [],
    genres = [],
    topPicks = [],
    genreRows = [],
    topGenreSlugs = [],
  } = input;

  const libraryById = new Map<string, MediaRow>();
  for (const row of libraryRows) {
    libraryById.set(row.id, row);
  }

  const rows: HomeRow[] = [];

  const cw = libraryById.get(ROW_CONTINUE_WATCHING);
  if (cw && cw.items.length > 0) {
    rows.push({ type: 'media', id: cw.id, title: cw.title, row: cw, kind: 'CONTINUE_WATCHING' });
  }

  const onDeck = libraryById.get(ROW_ON_DECK);
  if (onDeck && onDeck.items.length > 0) {
    rows.push({ type: 'media', id: onDeck.id, title: onDeck.title, row: onDeck, kind: 'ON_DECK' });
  }

  rows.push(mediaRow(ROW_YOUR_WATCHLIST, Vocabulary.HOME_YOUR_WATCHLIST, watchlist, 'WATCHLIST'));

  const seedTitle = becauseYouWatchedTitle?.trim() || null;
  const [picks = [], related = [], ...genreItems] = claimRecommendationRows([
    topPicks, seedTitle ? relatedItems : [], ...genreRows.map((row) => row.items),
  ]);
  rows.push(mediaRow(ROW_TOP_PICKS, Vocabulary.HOME_TOP_PICKS, picks, 'RECOMMENDED'));

  const trending = discoverRows.find(isTrendingRow);
  if (trending) rows.push(mediaRow(trending.id, Vocabulary.HOME_TRENDING_NOW, trending.items, 'DISCOVER'));

  if (seedTitle) {
    rows.push(mediaRow(ROW_BECAUSE_YOU_WATCHED, `Because you watched ${seedTitle}`, related, 'BECAUSE_YOU_WATCHED'));
  }

  genreRows.forEach((row, index) => {
    rows.push(mediaRow(genreRowId(row.slug), genreForYou(row.label), genreItems[index] ?? [], 'GENRE'));
  });

  for (const row of discoverRows) {
    if (!isTrendingRow(row)) rows.push({ type: 'media', id: row.id, title: row.title, row, kind: 'DISCOVER' });
  }

  const recent = libraryById.get(ROW_RECENTLY_ADDED);
  if (recent && recent.items.length > 0) {
    const groups = groupRecentlyAdded(recent.items);
    rows.push({
      type: 'media',
      id: recent.id,
      title: recent.title,
      row: { ...recent, items: groups.map(({ item }) => item) },
      kind: 'RECENTLY_ADDED',
      groupLabels: new Map(groups.flatMap(({ item, label }) => label ? [[item.ratingKey, label]] : [])),
    });
  }

  if (genres.length > 0) {
    rows.push({
      type: 'genres',
      id: ROW_EXPLORE_GENRES,
      title: 'Explore genres',
      genres: orderExploreGenres(genres, topGenreSlugs),
    });
  }

  return rows.filter((row) => row.type === 'genres' || row.row.items.length > 0);
}

export interface RecentGroup {
  item: MediaItem;
  addedAt: number;
  label: string | null;
}

export function groupRecentlyAdded(items: readonly MediaItem[]): RecentGroup[] {
  const groups = new Map<string, MediaItem[]>();
  for (const item of items) {
    const id = itemDetailRatingKey(item);
    const group = groups.get(id);
    if (group) group.push(item);
    else groups.set(id, [item]);
  }
  return [...groups.values()].map((members) => {
    const newest = [...new Map(members.map((item) => [item.ratingKey, item])).values()].sort((a, b) => (b.libraryAddedAt ?? 0) - (a.libraryAddedAt ?? 0));
    const seasons = newest.filter((item) => item.type === 'season');
    const episodes = newest.filter((item) => item.type === 'episode');
    const item = seasons[0] ?? newest[0]!;
    const seasonNumber = item.episodeNumber ?? item.seasonNumber;
    const label = seasons.length > 1 ? formatCount(seasons.length, 'new season', 'new seasons')
      : seasons.length === 1 ? seasonNumber === 0 ? 'Specials added'
        : seasonNumber != null ? `Season ${seasonNumber} added` : 'New season'
      : episodes.length > 1 ? formatCount(episodes.length, 'new episode', 'new episodes')
      : episodes.length === 1 ? 'New episode' : null;
    return { item, addedAt: newest[0]?.libraryAddedAt ?? 0, label };
  }).sort((a, b) => b.addedAt - a.addedAt);
}
