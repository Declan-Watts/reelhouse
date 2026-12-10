import { afterEach, describe, expect, it } from 'vitest';
import { itemOpenRoute, metadataToMediaItem } from '../data/plexModels';
import { clearEntrySeeds, peekSeed, putSeed, toSeed } from '../nav/entrySeeds';
import { detailPath, entryFromLocation, playPath } from '../nav/routes';

afterEach(clearEntrySeeds);

describe('title and playback entries', () => {
  it('round-trips encoded title, season and episode keys', () => {
    const entry = { key: 'show/one', seasonKey: 'season & two', episodeKey: 'ep+three', openDetails: true };
    expect(entryFromLocation(new URL(detailPath(entry), 'https://reelhouse.example'))).toEqual(entry);
    expect(playPath('episode/one', { fromStart: true })).toBe('/play/episode%2Fone?fromStart=true');
  });

  it('opens library episodes at their show and keeps the episode identity', () => {
    const episode = metadataToMediaItem({
      ratingKey: '456',
      key: '/library/metadata/456',
      genres: [],
      media: [],
      type: 'episode',
      title: 'Episode',
      grandparentRatingKey: '123',
    });
    expect(itemOpenRoute(episode)).toBe('/detail/123?episode=456');
    expect(toSeed(episode).key).toBe('123');
  });

  it('caps the seed cache at 20, honours recency and drops non-relative art', () => {
    const seed = toSeed(metadataToMediaItem({
      ratingKey: '1', key: '/library/metadata/1', type: 'movie', title: 'Movie', genres: [], media: [],
    }));
    for (let index = 0; index < 20; index++) putSeed({ ...seed, key: String(index) });
    expect(peekSeed('0')).toBeDefined();
    putSeed({
      ...seed,
      key: '20',
      artPath: '/library/metadata/20/art',
      logoPath: 'https://images.example/logo',
      posterPath: '/library/metadata/20/thumb?signature=sample',
    });
    expect(peekSeed('1')).toBeUndefined();
    expect(peekSeed('0')).toBeDefined();
    expect(peekSeed('20')).toMatchObject({
      artPath: '/library/metadata/20/art',
      logoPath: null,
      posterPath: null,
    });
  });
});
