import { describe, expect, it } from 'vitest';
import {
  inLibrary,
  NOT_IN_LIBRARY,
  UNKNOWN_AVAILABILITY,
  type MediaAvailability,
  type MediaItem,
} from '../data/plexModels';
import { MAX_EPISODE_SEARCH_HITS, rankSearchResults } from '../data/stagedSearch';
import {
  searchCardBadgeLabel,
  searchCardSubtitle,
  searchCardTitle,
} from '../ui/search/SearchScreen';
import {
  clearSavedSearchState,
  deriveStagedSearchView,
  getSavedSearchState,
  SEARCH_RESULT_LIMIT,
  setSavedSearchState,
} from '../ui/search/searchResults';
import {
  groupWatchlistItems,
  nextFocusKeyAfterRemoval,
  orderedWatchlistKeys,
  selectWatchlistSuggestions,
} from '../ui/watchlist/watchlistGrouping';

function sampleItem(opts: {
  key: string;
  title: string;
  type?: string;
  availability?: MediaAvailability;
  libraryAddedAt?: number | null;
  watchlistedAt?: number;
}): MediaItem {
  const type = opts.type ?? 'movie';
  return {
    ratingKey: opts.key,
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
    guid: `plex://${type}/${opts.key}`,
    availability: opts.availability ?? inLibrary(opts.key),
    onWatchlist: true,
    grandparentGuid: null,
    genres: [],
    libraryAddedAt: opts.libraryAddedAt ?? null,
    originallyAvailableAt: null,
    watchlistedAt: opts.watchlistedAt,
  };
}

function sampleEpisode(opts: {
  key: string;
  title: string;
  showTitle: string;
  season: number;
  episode: number;
}): MediaItem {
  return {
    ratingKey: opts.key,
    type: 'episode',
    title: opts.title,
    showTitle: opts.showTitle,
    summary: '',
    year: 2006,
    contentRating: null,
    seasonNumber: opts.season,
    episodeNumber: opts.episode,
    durationMs: 1_400_000,
    viewOffsetMs: 0,
    artPath: null,
    landscapePath: null,
    posterPath: null,
    grandparentRatingKey: 'show-avatar',
    guid: `plex://episode/${opts.key}`,
    availability: inLibrary(opts.key),
    onWatchlist: false,
    grandparentGuid: 'plex://show/show-avatar',
    genres: [],
    libraryAddedAt: null,
    originallyAvailableAt: null,
  };
}

describe('S5 Search & Watchlist logic', () => {
  it('relevance drops zero-token matches and ranks Top Gun above Top Gear', () => {
    const items = [
      sampleItem({ key: '1', title: 'SPY x FAMILY' }),
      sampleItem({ key: '2', title: 'X-Men: First Class' }),
      sampleItem({ key: '3', title: 'Top Gear' }),
      sampleItem({ key: '4', title: 'Top Gun: Maverick' }),
      sampleItem({ key: '5', title: 'Top Gun' }),
    ];

    expect(rankSearchResults('zzzzqq', items)).toEqual([]);
    expect(rankSearchResults('Top Gun', items).map((i) => i.title)).toEqual([
      'Top Gun: Maverick',
      'Top Gun',
      'Top Gear',
    ]);
  });

  it('derives staged search with server hits first, reserved catalog, failures, updating hint and cap', () => {
    const dune = sampleItem({ key: '1', title: 'Dune' });
    const stage1 = deriveStagedSearchView(
      {
        generation: 1,
        server: { kind: 'loaded', items: [dune] },
        catalog: { kind: 'pending' },
      },
      [],
      [],
      'all',
    );
    expect(stage1.server).toEqual({ kind: 'loaded', items: [dune] });
    expect(stage1.catalog).toEqual({ kind: 'loading' });
    expect(stage1.bothLoadedAndEmpty).toBe(false);

    const stageUpdating = deriveStagedSearchView(
      {
        generation: 2,
        server: { kind: 'pending' },
        catalog: { kind: 'pending' },
      },
      [dune],
      [],
      'all',
    );
    expect(stageUpdating.isUpdating).toBe(true);
    expect(stageUpdating.server).toEqual({ kind: 'loaded', items: [dune] });

    const stageFailedServer = deriveStagedSearchView(
      {
        generation: 3,
        server: { kind: 'failed', error: new Error('offline') },
        catalog: {
          kind: 'loaded',
          items: [sampleItem({ key: 'u1', title: 'Unknown Title', availability: UNKNOWN_AVAILABILITY })],
        },
      },
      [],
      [],
      'all',
    );
    expect(stageFailedServer.server).toEqual({ kind: 'failed' });
    expect(stageFailedServer.catalogHasUnknownAvailability).toBe(true);
    expect(stageFailedServer.bothLoadedAndEmpty).toBe(false);

    const thirty = Array.from({ length: SEARCH_RESULT_LIMIT }, (_, idx) =>
      sampleItem({ key: `k${idx}`, title: `Result ${idx}` }),
    );
    const stageCap = deriveStagedSearchView(
      {
        generation: 4,
        server: { kind: 'loaded', items: thirty },
        catalog: { kind: 'loaded', items: [] },
      },
      [],
      [],
      'all',
    );
    expect(stageCap.atCap).toBe(true);
  });

  it('scopes persisted search screen state to the active account and server', () => {
    clearSavedSearchState();
    setSavedSearchState({
      sessionScope: 'account-1:srv-1',
      queryText: 'Dune',
      scope: 'movie',
      staged: null,
      previousServer: [],
      previousCatalog: [],
      focusedFocusId: 'search-server-movie-1',
      scrollTop: 120,
      rowScrollLeft: 220,
    });
    expect(getSavedSearchState('account-1:srv-1')?.queryText).toBe('Dune');
    expect(getSavedSearchState('account-2:srv-1')).toBeNull();
    expect(getSavedSearchState('account-1:srv-2')).toBeNull();
    clearSavedSearchState();
  });

  it('groups watchlist into Ready, Waiting, and Unknown and respects timestamp vs Title sort', () => {
    const readyOld = sampleItem({
      key: 'd1',
      title: 'Zodiac',
      availability: inLibrary('10'),
      libraryAddedAt: 1_700_000_000,
    });
    const readyNew = sampleItem({
      key: 'd2',
      title: 'Arrival',
      availability: inLibrary('20'),
      libraryAddedAt: 1_800_000_000,
    });
    const waiting1 = sampleItem({
      key: 'd3',
      title: 'Interstellar',
      availability: NOT_IN_LIBRARY,
    });
    const waiting2 = sampleItem({
      key: 'd4',
      title: 'Blade Runner',
      availability: NOT_IN_LIBRARY,
    });
    const unknown = sampleItem({
      key: 'd5',
      title: 'Dune: Messiah',
      availability: UNKNOWN_AVAILABILITY,
    });

    const grouped = groupWatchlistItems(
      [readyOld, readyNew, waiting1, waiting2, unknown],
      'saved',
    );
    expect(grouped.hasTimestamps).toBe(false);
    // Untimestamped default preserves provider/source order across Ready, Waiting and Unknown (Sol D3).
    expect(grouped.ready.map((i) => i.title)).toEqual(['Zodiac', 'Arrival']);
    expect(grouped.waiting.map((i) => i.title)).toEqual(['Interstellar', 'Blade Runner']);
    expect(grouped.unknown.map((i) => i.title)).toEqual(['Dune: Messiah']);
    expect(orderedWatchlistKeys(grouped)).toEqual(['d1', 'd2', 'd3', 'd4', 'd5']);

    const byTitle = groupWatchlistItems(
      [readyOld, readyNew, waiting1, waiting2, unknown],
      'title',
    );
    expect(byTitle.ready.map((i) => i.title)).toEqual(['Arrival', 'Zodiac']);
    expect(byTitle.waiting.map((i) => i.title)).toEqual(['Blade Runner', 'Interstellar']);

    // Ready respects watchlistedAt save order even when libraryAddedAt is reversed.
    const timestamped = groupWatchlistItems(
      [
        { ...readyOld, watchlistedAt: 900 },
        { ...readyNew, watchlistedAt: 200 },
        { ...waiting1, watchlistedAt: 100 },
        { ...waiting2, watchlistedAt: 500 },
      ],
      'saved',
    );
    expect(timestamped.hasTimestamps).toBe(true);
    expect(timestamped.ready.map((i) => i.title)).toEqual(['Zodiac', 'Arrival']);
    expect(timestamped.waiting.map((i) => i.title)).toEqual(['Blade Runner', 'Interstellar']);
  });

  it('collapses Avatar episodes into the show and only surfaces better-matching episodes after shows', () => {
    const show = sampleItem({ key: 'show-avatar', title: 'Avatar: The Last Airbender', type: 'show' });
    const movie = sampleItem({ key: 'movie-avatar', title: 'Avatar', type: 'movie' });
    const epRoku = sampleEpisode({ key: 'ep-1', title: 'Avatar Roku', showTitle: 'Avatar: The Last Airbender', season: 1, episode: 8 });
    const epState = sampleEpisode({ key: 'ep-2', title: 'The Avatar State', showTitle: 'Avatar: The Last Airbender', season: 2, episode: 1 });
    const epReturns = sampleEpisode({ key: 'ep-3', title: 'The Avatar Returns', showTitle: 'Avatar: The Last Airbender', season: 1, episode: 2 });
    const epDay = sampleEpisode({ key: 'ep-4', title: 'Avatar Day', showTitle: 'Avatar: The Last Airbender', season: 2, episode: 5 });
    const epSiege = sampleEpisode({ key: 'ep-5', title: 'The Siege of the North, Part 2', showTitle: 'Avatar: The Last Airbender', season: 1, episode: 20 });
    const epBlue = sampleEpisode({ key: 'ep-6', title: 'The Blue Spirit', showTitle: 'Avatar: The Last Airbender', season: 1, episode: 13 });
    const fillers = Array.from({ length: 26 }, (_, idx) =>
      sampleEpisode({ key: `ep-${idx + 7}`, title: `Chapter ${idx + 7}`, showTitle: 'Avatar: The Last Airbender', season: 1, episode: idx + 7 }),
    );
    const fixture = [show, movie, epRoku, epState, epReturns, epDay, epSiege, epBlue, ...fillers];

    // Searching "avatar": one card per show (plus movie), zero episodes, never hitting 30 cap.
    const avatarHits = rankSearchResults('avatar', fixture);
    expect(avatarHits.map((i) => i.ratingKey)).toEqual(['show-avatar', 'movie-avatar']);

    // Stop word "the" does not cause "The Avatar State" to beat the show.
    expect(rankSearchResults('the avatar', fixture).map((i) => i.ratingKey)).toEqual([
      'show-avatar',
      'movie-avatar',
    ]);

    // Searching "avatar day": shows and movies first, then "Avatar Day" episode hit after them.
    expect(rankSearchResults('avatar day', fixture).map((i) => i.ratingKey)).toEqual([
      'show-avatar',
      'movie-avatar',
      'ep-4',
    ]);

    // Episode-specific query surfaces that episode.
    expect(rankSearchResults('blue spirit', fixture).map((i) => i.ratingKey)).toEqual(['ep-6']);

    // Episode presentation labels episodes distinctly.
    expect(searchCardTitle(epDay)).toBe('Avatar Day');
    expect(searchCardSubtitle(epDay)).toBe('S2 E5 · Avatar: The Last Airbender');
    expect(searchCardBadgeLabel(epDay)).toBe('Episode');
    expect(searchCardBadgeLabel(show)).toBeNull();

    // Many matching episodes across shows are capped to MAX_EPISODE_SEARCH_HITS after movies/shows.
    const pilotMovie = sampleItem({ key: 'm-pilot', title: 'The Pilot', type: 'movie' });
    const manyPilots = Array.from({ length: 10 }, (_, idx) =>
      sampleEpisode({ key: `p-${idx + 1}`, title: 'Pilot', showTitle: `Show ${idx + 1}`, season: 1, episode: 1 }),
    );
    const pilotHits = rankSearchResults('pilot', [...manyPilots, pilotMovie]);
    expect(pilotHits[0]?.ratingKey).toBe('m-pilot');
    expect(pilotHits.filter((i) => i.type === 'episode')).toHaveLength(MAX_EPISODE_SEARCH_HITS);
    expect(pilotHits).toHaveLength(1 + MAX_EPISODE_SEARCH_HITS);
  });

  it('surfaces an available Trending title in Watchlist empty-state suggestions when present', () => {
    const c1 = sampleItem({ key: 'c1', title: 'Cloud One', availability: NOT_IN_LIBRARY });
    const c2 = sampleItem({ key: 'c2', title: 'Cloud Two', availability: NOT_IN_LIBRARY });
    const c3 = sampleItem({ key: 'c3', title: 'Cloud Three', availability: NOT_IN_LIBRARY });
    const local4 = sampleItem({ key: 'l4', title: 'On Server Pick', availability: inLibrary('l4') });

    expect(selectWatchlistSuggestions([c1, c2, c3, local4], 3).map((i) => i.ratingKey)).toEqual([
      'l4',
      'c1',
      'c2',
    ]);
    expect(selectWatchlistSuggestions([c1, c2, c3], 3).map((i) => i.ratingKey)).toEqual([
      'c1',
      'c2',
      'c3',
    ]);
  });

  it('picks the next or previous surviving focus key on removal', () => {
    const keys = ['a', 'b', 'c'];
    expect(nextFocusKeyAfterRemoval(keys, 'a')).toBe('b');
    expect(nextFocusKeyAfterRemoval(keys, 'b')).toBe('c');
    expect(nextFocusKeyAfterRemoval(keys, 'c')).toBe('b');
    expect(nextFocusKeyAfterRemoval(['only'], 'only')).toBeNull();
  });
});
