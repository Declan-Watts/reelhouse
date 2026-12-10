import { describe, expect, it } from 'vitest';
import {
  inLibrary,
  itemPrimaryTitle,
  NOT_IN_LIBRARY,
  type MediaItem,
} from '../data/plexModels';
import {
  ROW_CONTINUE_WATCHING,
  ROW_ON_DECK,
  ROW_RECENTLY_ADDED,
} from '../data/plexServerApi';
import {
  assembleHomeRows,
  collectHomeGenres,
  ROW_BECAUSE_YOU_WATCHED,
  ROW_EXPLORE_GENRES,
  ROW_YOUR_WATCHLIST,
  selectRelatedSeed,
} from '../ui/home/homeRows';

function sampleItem(opts: {
  ratingKey: string;
  title: string;
  type?: string;
  showTitle?: string | null;
  year?: number | null;
  contentRating?: string | null;
  seasonNumber?: number | null;
  episodeNumber?: number | null;
  durationMs?: number;
  viewOffsetMs?: number;
  guid?: string | null;
  grandparentGuid?: string | null;
  inLibrary?: boolean;
  libraryRatingKey?: string;
  onWatchlist?: boolean;
  genres?: string[];
  libraryAddedAt?: number | null;
}): MediaItem {
  const type = opts.type ?? 'movie';
  const isLib = opts.inLibrary ?? true;
  return {
    ratingKey: opts.ratingKey,
    type,
    title: opts.title,
    showTitle: opts.showTitle ?? null,
    summary: '',
    year: opts.year !== undefined ? opts.year : 2024,
    contentRating: opts.contentRating ?? null,
    seasonNumber: opts.seasonNumber ?? null,
    episodeNumber: opts.episodeNumber ?? null,
    durationMs: opts.durationMs ?? 0,
    viewOffsetMs: opts.viewOffsetMs ?? 0,
    artPath: null,
    landscapePath: null,
    posterPath: null,
    grandparentRatingKey: null,
    guid: opts.guid !== undefined ? opts.guid : `plex://${type}/${opts.ratingKey}`,
    availability: isLib ? inLibrary(opts.libraryRatingKey ?? opts.ratingKey) : NOT_IN_LIBRARY,
    onWatchlist: opts.onWatchlist ?? false,
    grandparentGuid: opts.grandparentGuid ?? null,
    genres: opts.genres ?? [],
    libraryAddedAt: opts.libraryAddedAt ?? null,
    originallyAvailableAt: null,
  };
}

describe('homeLogic', () => {
  it('assembles Home rows in spec order and drops empty rows', () => {
    const cwItem = sampleItem({
      ratingKey: 'cw-1',
      title: 'Lovesick Danny',
      type: 'episode',
      showTitle: 'Severance',
    });
    const onDeckItem = sampleItem({
      ratingKey: 'od-1',
      title: 'Episode 2',
      type: 'episode',
      showTitle: 'Silo',
    });
    const readyItem = sampleItem({
      ratingKey: 'wl-1',
      title: 'Arrival',
      onWatchlist: true,
      libraryAddedAt: 1_800_000_000,
    });
    const recentItem = sampleItem({ ratingKey: 'ra-1', title: 'Dune' });
    const trendingItem = sampleItem({
      ratingKey: 'tr-1',
      title: 'Alien: Romulus',
      inLibrary: false,
    });
    const comingSoonItem = sampleItem({
      ratingKey: 'cs-1',
      title: 'Dune: Messiah',
      inLibrary: false,
    });
    const relatedItem = sampleItem({
      ratingKey: 'rel-1',
      title: 'Dark Matter',
      inLibrary: false,
    });

    const rows = assembleHomeRows({
      libraryRows: [
        { id: ROW_RECENTLY_ADDED, title: 'Recently Added', cardStyle: 'POSTER_2_3', items: [recentItem] },
        { id: ROW_CONTINUE_WATCHING, title: 'Continue Watching', cardStyle: 'LANDSCAPE_16_9', items: [cwItem] },
        { id: ROW_ON_DECK, title: 'On Deck', cardStyle: 'POSTER_2_3', items: [onDeckItem] },
      ],
      watchlist: [readyItem],
      discoverRows: [
        { id: 'home.trending-plex', title: 'Trending on Plex', cardStyle: 'POSTER_2_3', items: [trendingItem] },
        { id: 'home.empty', title: 'Empty Hub', cardStyle: 'POSTER_2_3', items: [] },
        { id: 'home.coming-soon', title: 'Coming Soon', cardStyle: 'POSTER_2_3', items: [comingSoonItem] },
      ],
      becauseYouWatchedTitle: 'Severance',
      relatedItems: [relatedItem],
      genres: [{ sectionId: '1', genreId: '18', title: 'Sci-Fi' }],
    });

    expect(rows.map((r) => r.id)).toEqual([
      ROW_CONTINUE_WATCHING,
      ROW_ON_DECK,
      ROW_YOUR_WATCHLIST,
      'home.trending-plex',
      ROW_BECAUSE_YOU_WATCHED,
      'home.coming-soon',
      ROW_RECENTLY_ADDED,
      ROW_EXPLORE_GENRES,
    ]);

    const becauseRow = rows[4];
    expect(becauseRow?.type).toBe('media');
    if (becauseRow?.type === 'media') {
      expect(becauseRow.title).toBe('Because you watched Severance');
      expect(becauseRow.kind).toBe('BECAUSE_YOU_WATCHED');
    }
    expect(rows[7]?.type).toBe('genres');
  });

  it('skips all empty sections gracefully', () => {
    const recentItem = sampleItem({ ratingKey: 'ra-1', title: 'Dune' });
    const rows = assembleHomeRows({
      libraryRows: [
        { id: ROW_CONTINUE_WATCHING, title: 'Continue Watching', cardStyle: 'LANDSCAPE_16_9', items: [] },
        { id: ROW_RECENTLY_ADDED, title: 'Recently Added', cardStyle: 'POSTER_2_3', items: [recentItem] },
      ],
      watchlist: [],
      discoverRows: [],
      becauseYouWatchedTitle: 'Dune',
      relatedItems: [],
      genres: [],
    });

    expect(rows.map((r) => r.id)).toEqual([ROW_RECENTLY_ADDED]);
  });

  it('selects related seed from Continue Watching using show GUID for episodes', () => {
    const personalVideo = sampleItem({ ratingKey: '1', title: 'Home Movie', guid: 'local://1' });
    const episode = sampleItem({
      ratingKey: '2',
      type: 'episode',
      title: "Trojan's Horse",
      showTitle: 'Severance',
      guid: 'plex://episode/ep123',
      grandparentGuid: 'plex://show/show999',
    });
    const onDeckMovie = sampleItem({
      ratingKey: '3',
      title: 'Dune',
      guid: 'plex://movie/mov555',
    });

    const seed = selectRelatedSeed([
      {
        id: ROW_CONTINUE_WATCHING,
        title: 'Continue Watching',
        cardStyle: 'LANDSCAPE_16_9',
        items: [personalVideo, episode],
      },
      {
        id: ROW_ON_DECK,
        title: 'On Deck',
        cardStyle: 'POSTER_2_3',
        items: [onDeckMovie],
      },
    ]);
    expect(seed ? itemPrimaryTitle(seed) : null).toBe('Severance');
    expect(seed?.ratingKey).toBe('2');
  });

  it('collects genres deduplicating case-insensitively', () => {
    const movies = { id: '1', title: 'Movies', type: 'movie' };
    const shows = { id: '2', title: 'TV Shows', type: 'show' };
    const collected = collectHomeGenres([
      [movies, [{ id: '10', title: 'Action' }, { id: '11', title: 'Sci-Fi' }]],
      [shows, [{ id: '20', title: 'action' }, { id: '21', title: 'Comedy' }]],
    ]);
    expect(collected).toEqual([
      { sectionId: '1', genreId: '10', title: 'Action' },
      { sectionId: '1', genreId: '11', title: 'Sci-Fi' },
      { sectionId: '2', genreId: '21', title: 'Comedy' },
    ]);
  });
});
