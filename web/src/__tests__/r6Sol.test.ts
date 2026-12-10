import { afterEach, describe, expect, it, vi } from 'vitest';
import { enrichWithAvailability } from '../data/catalogRepository';
import { GENRE_CACHE_TTL_MS, PlexDiscoverApi } from '../data/plexDiscoverApi';
import { NOT_IN_LIBRARY, UNKNOWN_AVAILABILITY, inLibrary, type MediaItem } from '../data/plexModels';
import {
  clearSavedSearchState,
  getSavedSearchState,
  rememberSearchQuery,
  setSavedSearchState,
} from '../ui/search/searchResults';

function discoverItem(key: string, type = 'movie'): MediaItem {
  return {
    ratingKey: key, type, title: key, showTitle: null, summary: '', year: 2024, contentRating: null,
    seasonNumber: null, episodeNumber: null, durationMs: 0, viewOffsetMs: 0, artPath: null,
    landscapePath: null, posterPath: null, grandparentRatingKey: null, guid: `plex://${type}/${key}`,
    availability: UNKNOWN_AVAILABILITY, onWatchlist: false, grandparentGuid: null, genres: [],
    libraryAddedAt: null, originallyAvailableAt: null,
  } as MediaItem;
}

function searchState(sessionScope: string, queryText: string) {
  return {
    sessionScope, queryText, scope: 'all' as const, staged: null, previousServer: [], previousCatalog: [],
    focusedFocusId: null, scrollTop: 0, rowScrollLeft: 0,
  };
}

describe('R6 Sol web data fixes', () => {
  it('N-17: a failed or incomplete library index gives Unknown, not Not on your server', () => {
    const item = discoverItem('a');
    expect(enrichWithAvailability([item], null)[0]?.availability).toEqual(UNKNOWN_AVAILABILITY);
    const incomplete = { entries: new Map(), verified: new Map(), completeKinds: new Set(['show']) };
    expect(enrichWithAvailability([item], incomplete)[0]?.availability).toEqual(UNKNOWN_AVAILABILITY);
    const complete = { entries: new Map(), verified: new Map(), completeKinds: new Set(['movie']) };
    expect(enrichWithAvailability([item], complete)[0]?.availability).toEqual(NOT_IN_LIBRARY);
    const found = { ...complete, entries: new Map([['plex://movie/a', { ratingKey: '9', addedAt: null }]]) };
    expect(enrichWithAvailability([item], found)[0]?.availability).toEqual(inLibrary('9'));
  });

  it('N-18: genre directories refresh after the TTL and on clear', async () => {
    let now = 0;
    let calls = 0;
    const api = new PlexDiscoverApi({
      clock: () => now,
      fetchFn: async () => {
        calls += 1;
        return new Response(JSON.stringify({ MediaContainer: { Directory: [] } }), { status: 200 });
      },
    });
    await api.fetchGenreDirectory('token', 'client');
    await api.fetchGenreDirectory('token', 'client');
    expect(calls).toBe(1);
    now = GENRE_CACHE_TTL_MS;
    await api.fetchGenreDirectory('token', 'client');
    expect(calls).toBe(2);
    api.clearGenreCache();
    await api.fetchGenreDirectory('token', 'client');
    expect(calls).toBe(3);
  });

  afterEach(() => vi.unstubAllGlobals());

  it('N-20: search query is kept per server and bounded', () => {
    const storage = new Map<string, string>();
    vi.stubGlobal('window', {
      sessionStorage: {
        getItem: (key: string) => storage.get(key) ?? null,
        setItem: (key: string, value: string) => storage.set(key, value),
        removeItem: (key: string) => storage.delete(key),
      },
    });
    clearSavedSearchState();
    setSavedSearchState(searchState('acct:A', 'Dune'));
    setSavedSearchState(searchState('acct:B', 'Alien'));
    expect(getSavedSearchState('acct:A')?.queryText).toBe('Dune');
    expect(getSavedSearchState('acct:B')?.queryText).toBe('Alien');
    clearSavedSearchState();

    let stored = {};
    for (const id of ['a:1', 'a:2', 'a:3', 'a:4', 'a:5']) stored = rememberSearchQuery(stored, id, id, 'all');
    stored = rememberSearchQuery(stored, 'a:2', 'again', 'all');
    expect(Object.keys(stored)).toEqual(['a:3', 'a:4', 'a:5', 'a:2']);
  });
});
