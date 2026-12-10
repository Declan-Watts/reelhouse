import { describe, expect, it } from 'vitest';
import { inLibrary, NOT_IN_LIBRARY, type MediaItem } from '../data/plexModels';
import { CARD_BADGES, cardBadge } from '../ui/components/badges';

describe('CardBadgeTest', () => {
  const today = '2026-11-30';

  function item(opts: { inLibrary: boolean; onWatchlist?: boolean; released?: string | null }): MediaItem {
    return {
      ratingKey: 'k',
      type: 'movie',
      title: 'T',
      showTitle: null,
      summary: '',
      year: null,
      contentRating: null,
      seasonNumber: null,
      episodeNumber: null,
      durationMs: 0,
      viewOffsetMs: 0,
      artPath: null,
      landscapePath: null,
      posterPath: null,
      grandparentRatingKey: null,
      guid: null,
      availability: opts.inLibrary ? inLibrary('k') : NOT_IN_LIBRARY,
      onWatchlist: opts.onWatchlist ?? false,
      grandparentGuid: null,
      genres: [],
      libraryAddedAt: null,
      originallyAvailableAt: opts.released ?? null,
    };
  }

  it('computes badges matching TV app rules', () => {
    expect(cardBadge(item({ inLibrary: true }), today)).toBeNull();
    expect(cardBadge(item({ inLibrary: false, released: '2024-03-01' }), today)).toEqual(
      CARD_BADGES.not_downloaded,
    );
    expect(cardBadge(item({ inLibrary: false, released: '2026-12-18' }), today)).toEqual(
      CARD_BADGES.coming_soon,
    );
    expect(
      cardBadge(item({ inLibrary: false, onWatchlist: true, released: '2026-12-18' }), today),
    ).toEqual(CARD_BADGES.requested);
    expect(cardBadge(item({ inLibrary: false, released: 'soon' }), today)).toEqual(
      CARD_BADGES.not_downloaded,
    );
  });
});
