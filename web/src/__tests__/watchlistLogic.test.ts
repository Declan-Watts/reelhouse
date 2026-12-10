import { describe, expect, it } from 'vitest';
import { splitWatchlist } from '../data/catalogRepository';
import {
  inLibrary,
  NOT_IN_LIBRARY,
  type MediaItem,
} from '../data/plexModels';
import { CARD_BADGES } from '../ui/components/badges';
import {
  homeCardBadge,
  isAddedWithinLast7Days,
  NEW_WATCHLIST_WINDOW_SECONDS,
  readyWatchlistBadge,
} from '../ui/home/homeRows';

function sampleItem(opts: {
  ratingKey: string;
  title: string;
  inLibrary?: boolean;
  libraryRatingKey?: string;
  onWatchlist?: boolean;
  libraryAddedAt?: number | null;
}): MediaItem {
  const type = 'movie';
  const isLib = opts.inLibrary ?? true;
  return {
    ratingKey: opts.ratingKey,
    type,
    title: opts.title,
    showTitle: null,
    summary: '',
    year: 2024,
    contentRating: null,
    seasonNumber: null,
    episodeNumber: null,
    durationMs: 0,
    viewOffsetMs: 0,
    artPath: null,
    landscapePath: null,
    posterPath: null,
    grandparentRatingKey: null,
    guid: `plex://movie/${opts.ratingKey}`,
    availability: isLib ? inLibrary(opts.libraryRatingKey ?? opts.ratingKey) : NOT_IN_LIBRARY,
    onWatchlist: opts.onWatchlist ?? false,
    grandparentGuid: null,
    genres: [],
    libraryAddedAt: opts.libraryAddedAt ?? null,
    originallyAvailableAt: null,
  };
}

describe('watchlistLogic', () => {
  it('splits watchlist into ready newest first and requested preserving order', () => {
    const olderReady = sampleItem({
      ratingKey: 'd1',
      title: 'Dune',
      inLibrary: true,
      libraryRatingKey: '100',
      onWatchlist: true,
      libraryAddedAt: 1_700_000_000,
    });
    const requestedFirst = sampleItem({
      ratingKey: 'd2',
      title: 'Dune: Part Two',
      inLibrary: false,
      onWatchlist: true,
    });
    const newestReady = sampleItem({
      ratingKey: 'd3',
      title: 'Arrival',
      inLibrary: true,
      libraryRatingKey: '200',
      onWatchlist: true,
      libraryAddedAt: 1_800_000_000,
    });
    const unknownDateReady = sampleItem({
      ratingKey: 'd4',
      title: 'Blade Runner',
      inLibrary: true,
      libraryRatingKey: '300',
      onWatchlist: true,
      libraryAddedAt: null,
    });
    const requestedSecond = sampleItem({
      ratingKey: 'd5',
      title: 'Interstellar',
      inLibrary: false,
      onWatchlist: true,
    });

    const split = splitWatchlist([
      olderReady,
      requestedFirst,
      newestReady,
      unknownDateReady,
      requestedSecond,
    ]);
    expect(split.ready.map((i) => i.title)).toEqual(['Arrival', 'Dune', 'Blade Runner']);
    expect(split.requested.map((i) => i.title)).toEqual(['Dune: Part Two', 'Interstellar']);
  });

  it('respects 7-day window for New badge', () => {
    const now = 1_800_000_000;
    expect(isAddedWithinLast7Days(null, now)).toBe(false);
    expect(isAddedWithinLast7Days(0, now)).toBe(false);
    expect(isAddedWithinLast7Days(now - 3600, now)).toBe(true);
    expect(isAddedWithinLast7Days(now - NEW_WATCHLIST_WINDOW_SECONDS, now)).toBe(true);
    expect(isAddedWithinLast7Days(now - NEW_WATCHLIST_WINDOW_SECONDS - 1, now)).toBe(false);

    const freshReady = sampleItem({
      ratingKey: '1',
      title: 'Fresh',
      inLibrary: true,
      onWatchlist: true,
      libraryAddedAt: now - 86_400,
    });
    const staleReady = sampleItem({
      ratingKey: '2',
      title: 'Stale',
      inLibrary: true,
      onWatchlist: true,
      libraryAddedAt: now - NEW_WATCHLIST_WINDOW_SECONDS - 10,
    });
    const requested = sampleItem({
      ratingKey: '3',
      title: 'Waiting',
      inLibrary: false,
      onWatchlist: true,
    });
    const notDownloaded = sampleItem({
      ratingKey: '4',
      title: 'Missing',
      inLibrary: false,
      onWatchlist: false,
    });

    expect(readyWatchlistBadge(freshReady, now)).toEqual(CARD_BADGES.new);
    expect(readyWatchlistBadge(staleReady, now)).toBeNull();
    expect(homeCardBadge(freshReady, 'WATCHLIST', now)).toEqual(CARD_BADGES.new);
    expect(homeCardBadge(staleReady, 'WATCHLIST', now)).toBeNull();
    expect(homeCardBadge(requested, 'DISCOVER', now)).toEqual(CARD_BADGES.requested);
    expect(homeCardBadge(notDownloaded, 'DISCOVER', now)).toEqual(CARD_BADGES.not_downloaded);
    expect(homeCardBadge(freshReady, 'RECENTLY_ADDED', now)).toBeNull();
  });
});
