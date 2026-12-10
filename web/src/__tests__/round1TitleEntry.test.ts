import { expect, it } from 'vitest';
import { itemOpenRoute, metadataToMediaItem } from '../data/plexModels';
import { toSeed } from '../nav/entrySeeds';

const season = metadataToMediaItem({
  key: '/library/metadata/season',
  ratingKey: 'season',
  type: 'season',
  title: 'Season 1',
  genres: [],
  media: [],
});

it('uses the season parent as the entry and seed key', () => {
  const item = { ...season, parentRatingKey: 'show' };

  expect(itemOpenRoute(item)).toBe('/detail/show?season=season');
  expect(toSeed(item).key).toBe('show');
});

it('falls back to the season key when the parent is missing', () => {
  expect(itemOpenRoute(season)).toBe('/detail/season');
});
