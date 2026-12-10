import { itemShowProgress, itemWatchState, type MediaAvailability, type MediaItem } from '../../data/plexModels';
import type { FirstCharacter, GenreGroup } from '../../data/reelhouseContracts';
import type { TmdbTitle } from '../../data/tmdbApi';
import {
  formatCount,
  formatRating,
  formatRuntime,
  formatTimeLeft,
  showProgressLabel,
  Vocabulary,
} from '../kit/vocabulary';

/**
 * B2 detail line: the fixed strip above a grid that names the focused title.
 * `meta` is year, runtime, rating, genres and scores; `status` is watched state or availability.
 * Mirrors BrowseDetail.kt on TV.
 */
export interface BrowseDetailLine {
  key: string;
  title: string;
  meta: string[];
  status: string | null;
}

const DETAIL_GENRES = 2;

function present(values: readonly (string | null | undefined)[]): string[] {
  return values.filter((v): v is string => Boolean(v && v.trim()));
}

export function browseDetailLine(item: MediaItem): BrowseDetailLine {
  const type = item.type.toLowerCase();
  if (type === 'collection') {
    return {
      key: item.ratingKey,
      title: item.title,
      meta: present([item.childCount && item.childCount > 0 ? formatCount(item.childCount, 'title', 'titles') : null]),
      status: null,
    };
  }
  const isShow = type === 'show';
  const scores = [...new Set(present([
    formatRating(item.ratingImage, item.rating)?.valueText,
    formatRating(item.audienceRatingImage, item.audienceRating)?.valueText,
  ]))];
  const meta = present([
    item.year && item.year > 0 ? String(item.year) : null,
    isShow
      ? (item.childCount && item.childCount > 0 ? formatCount(item.childCount, 'season', 'seasons') : null)
      : formatRuntime(item.durationMs),
    item.contentRating,
    item.genres.slice(0, DETAIL_GENRES).join(', '),
  ]).concat(scores);
  const title = (type === 'episode' || type === 'season') && item.showTitle ? item.showTitle : item.title;
  return { key: item.ratingKey, title, meta, status: browseStatus(item) };
}

function browseStatus(item: MediaItem): string | null {
  if (item.availability.kind === 'notInLibrary') return Vocabulary.NOT_ON_YOUR_SERVER;
  if (item.type.toLowerCase() === 'show') {
    const sp = itemShowProgress(item);
    return sp && sp.viewed > 0 ? showProgressLabel(sp.viewed, sp.total) : null;
  }
  const ws = itemWatchState(item);
  if (ws.kind === 'watched') return Vocabulary.WATCHED;
  if (ws.kind === 'inProgress') return ws.duration !== null ? formatTimeLeft(Math.max(0, ws.duration - ws.offset)) : null;
  return null;
}

export function tmdbDetailLine(title: TmdbTitle, availability: MediaAvailability): BrowseDetailLine {
  return {
    key: `${title.kind}:${title.id}`,
    title: title.title,
    meta: present([title.year ? String(title.year) : null]),
    status: availability.kind === 'inLibrary'
      ? Vocabulary.ON_YOUR_SERVER
      : availability.kind === 'notInLibrary' ? Vocabulary.NOT_ON_YOUR_SERVER : null,
  };
}

/**
 * B3: server genres ordered by how many titles they hold (most first, then by name).
 * Genres without a count keep their order after the counted ones.
 */
export function orderGenresByCount(groups: readonly GenreGroup[], counts: Readonly<Record<string, number>>): GenreGroup[] {
  const counted = groups.filter((g) => (counts[g.slug] ?? 0) > 0);
  const rest = groups.filter((g) => (counts[g.slug] ?? 0) <= 0);
  counted.sort((a, b) => (counts[b.slug] ?? 0) - (counts[a.slug] ?? 0) || a.label.toLowerCase().localeCompare(b.label.toLowerCase()));
  return [...counted, ...rest];
}

/** The bucket a list position belongs to (positions count from the start of the whole list). */
export function letterBucketFor(buckets: readonly FirstCharacter[], position: number): FirstCharacter | null {
  let found: FirstCharacter | null = null;
  for (const bucket of buckets) {
    if (bucket.offset <= position) found = bucket;
    else break;
  }
  return found ?? buckets[0] ?? null;
}

/** Round 2 Browse strings (B2 detail line, B3 genre grid). */
export const BrowseCopy = {
  FROM_DISCOVER: 'from Plex Discover',
  FROM_TMDB: 'from TMDB',
  MORE_ON_DISCOVER: 'more on Plex Discover',
  LETTER_RAIL: 'Jump to letter',
  genresHeader(total: number, counted: boolean): string {
    const base = formatCount(total, 'genre', 'genres');
    return counted ? `${base}, most titles first` : base;
  },
  discoverExtra(count: number): string | null {
    return count > 0 ? `+${count} from Plex Discover` : null;
  },
  onYourServer(count: number | null | undefined, tmdbOnly: boolean): string {
    const source = tmdbOnly ? 'from TMDB' : 'more on Plex Discover';
    return count && count > 0 ? `${count} on your server · ${source}` : source.charAt(0).toUpperCase() + source.slice(1);
  },
  letterCount(label: string, count: number, singular: string, plural: string): string {
    return `${label} · ${formatCount(count, singular, plural)}`;
  },
} as const;
