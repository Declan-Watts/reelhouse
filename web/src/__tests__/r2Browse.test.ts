import { describe, expect, it } from 'vitest';
import { inLibrary, NOT_IN_LIBRARY, type MediaItem } from '../data/plexModels';
import type { GenreGroup } from '../data/reelhouseContracts';
import { isLastColumn } from '../ui/kit/density';
import { browseDetailLine, letterBucketFor, orderGenresByCount } from '../ui/browse/browseDetail';

const genre = (slug: string): GenreGroup => ({ label: slug.charAt(0).toUpperCase() + slug.slice(1), slug, tagIds: [slug] });

const item = (patch: Partial<MediaItem> = {}): MediaItem => ({
  ratingKey: 'k1',
  type: 'movie',
  title: '28 Days Later',
  showTitle: null,
  summary: '',
  year: 2002,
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
  availability: inLibrary('k1'),
  onWatchlist: false,
  grandparentGuid: null,
  genres: [],
  libraryAddedAt: null,
  originallyAvailableAt: null,
  ...patch,
});

describe('R2 Browse (B2 detail line, B3 genre order, letter rail)', () => {
  it('orders genres by count, then name, and keeps uncounted genres last', () => {
    const groups = ['comedy', 'action', 'biography', 'drama', 'adventure'].map(genre);
    const counts = { comedy: 172, action: 211, drama: 213, adventure: 211 };
    expect(orderGenresByCount(groups, counts).map((g) => g.slug)).toEqual(['drama', 'action', 'adventure', 'comedy', 'biography']);
    expect(orderGenresByCount([genre('b'), genre('a')], {}).map((g) => g.slug)).toEqual(['b', 'a']);
  });

  it('finds the letter bucket for a list position', () => {
    const buckets = [{ label: '#', count: 3, offset: 0 }, { label: 'A', count: 10, offset: 3 }, { label: 'B', count: 5, offset: 13 }];
    expect(letterBucketFor(buckets, 0)?.label).toBe('#');
    expect(letterBucketFor(buckets, 12)?.label).toBe('A');
    expect(letterBucketFor(buckets, 40)?.label).toBe('B');
    expect(letterBucketFor([], 4)).toBeNull();
  });

  it('treats the last column and the last item as the right edge (7 columns)', () => {
    expect(isLastColumn(6, 30)).toBe(true);
    expect(isLastColumn(5, 30)).toBe(false);
    expect(isLastColumn(9, 10)).toBe(true);
  });

  it('names year, runtime, rating, genres, scores and watched state', () => {
    const line = browseDetailLine(item({
      durationMs: 95 * 60_000,
      contentRating: 'TV-MA',
      genres: ['Crime', 'Drama', 'Thriller'],
      rating: 9,
      ratingImage: 'rottentomatoes://image.rating.ripe',
      viewCount: 1,
    }));
    expect(line.title).toBe('28 Days Later');
    expect(line.meta).toEqual(['2002', '1h 35m', 'TV-MA', 'Crime, Drama', '90%']);
    expect(line.status).toBe('Watched');
  });

  it('marks titles that are not on the server', () => {
    expect(browseDetailLine(item({ availability: NOT_IN_LIBRARY })).status).toBe('Not on your server');
  });
});
