import { describe, expect, it } from 'vitest';
import { CatalogRepository } from '../data/catalogRepository';
import { mergeGenreGroups } from '../data/libraryBrowse';
import { PlexDiscoverApi } from '../data/plexDiscoverApi';
import { inLibrary, NOT_IN_LIBRARY, UNKNOWN_AVAILABILITY, type MediaItem, type SelectedServer } from '../data/plexModels';
import { PlexServerApi } from '../data/plexServerApi';
import { parseTmdbPage, TmdbApi, tmdbPosterUrl, type TmdbTitle } from '../data/tmdbApi';
import {
  parseTmdbSort,
  tmdbDiscoverQuery,
  tmdbGenreFilters,
  tmdbKindsFor,
  tmdbRowTitle,
  TMDB_GENRE_MAP,
} from '../data/tmdbGenres';
import {
  bestTmdbMatch,
  libraryItemForTmdb,
  parseTmdbGuidIndex,
  tmdbAvailability,
} from '../data/tmdbLibrary';
import { resolveBackAction } from '../nav/backNavigation';
import { createTmdbProxy, normalizeTmdbQuery } from '../server/tmdbProxy';
import { buildBrowseGridScrollKey } from '../ui/browse/browseSessionCache';
import {
  barStateFromSearchParams,
  barStateToSearchParams,
  INITIAL_BROWSE_BAR_STATE,
  parseTmdbList,
  reduceBrowseBar,
} from '../ui/browse/browseState';
import { buildTmdbRows, plexShelfTitleKeys } from '../ui/browse/tmdbRows';
import { Vocabulary } from '../ui/kit/vocabulary';

const TOKEN = 'test-read-token-value';
const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });

function title(id: number, name: string, year: number | null = 2020, kind: 'movie' | 'tv' = 'movie'): TmdbTitle {
  return { id, kind, title: name, year, posterPath: `/p${id}.jpg` };
}

function plexItem(partial: Partial<MediaItem> & Pick<MediaItem, 'ratingKey' | 'title' | 'type'>): MediaItem {
  return {
    showTitle: null, summary: '', year: null, contentRating: null, seasonNumber: null, episodeNumber: null,
    durationMs: 0, viewOffsetMs: 0, artPath: null, landscapePath: null, posterPath: null, grandparentRatingKey: null,
    guid: null, availability: NOT_IN_LIBRARY, onWatchlist: false, grandparentGuid: null, genres: [],
    libraryAddedAt: null, originallyAvailableAt: null, ...partial,
  };
}

describe('R10 genre map', () => {
  it('keys match the slugs Plex genre groups produce', () => {
    const plexTitles = ['Action', 'Biography', 'Sport', 'Musical', 'Martial Arts', 'Superhero', 'Film-Noir', 'Sci-Fi & Fantasy',
      'Science Fiction', 'War & Politics', 'Action & Adventure', 'Game Show', 'Talk Show', 'Documentaries', 'Kids', 'History', 'Reality-TV'];
    const groups = mergeGenreGroups(plexTitles.map((t, i) => ({ id: String(i), title: t })));
    for (const group of groups) expect(TMDB_GENRE_MAP[group.slug], group.slug).toBeDefined();
  });

  it('uses real TMDB genres where they exist and keywords where they do not', () => {
    expect(tmdbGenreFilters('action')).toEqual({ movie: { param: 'with_genres', ids: [28] }, tv: { param: 'with_genres', ids: [10759] } });
    expect(tmdbGenreFilters('war')?.tv).toEqual({ param: 'with_genres', ids: [10768] });
    expect(tmdbGenreFilters('history')?.movie).toEqual({ param: 'with_genres', ids: [36] });
    expect(tmdbGenreFilters('documentary')?.movie?.ids).toEqual([99]);
    expect(tmdbGenreFilters('music')?.movie?.ids).toEqual([10402]);
    expect(tmdbGenreFilters('biography')).toEqual({ movie: { param: 'with_keywords', ids: [5565] }, tv: { param: 'with_keywords', ids: [5565] } });
    expect(tmdbGenreFilters('sport')?.movie).toEqual({ param: 'with_keywords', ids: [6075, 333328] });
    expect(tmdbGenreFilters('musical')?.movie?.ids).toEqual([4344]);
    expect(tmdbGenreFilters('martial-arts')?.movie?.ids).toEqual([779]);
    expect(tmdbGenreFilters('superhero')?.movie?.ids).toEqual([9715]);
    expect(tmdbGenreFilters('unknown-genre')).toBeNull();
    expect(tmdbGenreFilters(null)).toBeNull();
  });

  it('picks kinds from the library section and skips kinds TMDB has no filter for', () => {
    expect(tmdbKindsFor('biography', 'movie')).toEqual(['movie']);
    expect(tmdbKindsFor('biography', 'show')).toEqual(['tv']);
    expect(tmdbKindsFor('biography')).toEqual(['movie', 'tv']);
    expect(tmdbKindsFor('reality', 'movie')).toEqual([]);
    expect(tmdbKindsFor('reality')).toEqual(['tv']);
    expect(tmdbKindsFor('nope')).toEqual([]);
  });

  it('builds the row queries with vote floors and no future dates', () => {
    const today = new Date('2026-12-08T12:00:00Z');
    const filter = { param: 'with_keywords' as const, ids: [6075, 333328] };
    const popular = tmdbDiscoverQuery('movie', filter, 'popular', 1, today);
    expect(popular.get('sort_by')).toBe('popularity.desc');
    expect(popular.get('with_keywords')).toBe('6075|333328');
    expect(popular.get('include_adult')).toBe('false');
    expect(tmdbDiscoverQuery('movie', filter, 'top-rated', 1, today).get('vote_count.gte')).toBe('300');
    expect(tmdbDiscoverQuery('tv', filter, 'top-rated', 1, today).get('vote_count.gte')).toBe('150');
    const newest = tmdbDiscoverQuery('movie', filter, 'newest', 2, today);
    expect(newest.get('sort_by')).toBe('primary_release_date.desc');
    expect(newest.get('primary_release_date.lte')).toBe('2026-12-08');
    expect(newest.get('vote_count.gte')).toBe('20');
    expect(newest.get('page')).toBe('2');
    const tvNew = tmdbDiscoverQuery('tv', filter, 'newest', 1, today);
    expect(tvNew.get('sort_by')).toBe('first_air_date.desc');
    expect(tvNew.get('first_air_date.lte')).toBe('2026-12-08');
    expect(tmdbDiscoverQuery('tv', filter, 'a-z', 1, today).get('sort_by')).toBe('name.asc');
    expect(tmdbDiscoverQuery('movie', filter, 'a-z', 99, today).get('page')).toBe('25');
    expect(parseTmdbSort('newest')).toBe('newest');
    expect(parseTmdbSort('bogus')).toBeNull();
  });

  it('names rows and adds the kind only when both kinds show', () => {
    expect(tmdbRowTitle('popular', 'Biography', 'movie', false)).toBe('Popular in Biography');
    expect(tmdbRowTitle('top-rated', 'Sport', 'tv', true)).toBe('Top rated Sport · Shows');
    expect(tmdbRowTitle('new', 'War', 'movie', true)).toBe('New War · Movies');
    expect(Vocabulary.TMDB_ATTRIBUTION).toBe('This product uses the TMDB API but is not endorsed or certified by TMDB.');
  });
});

describe('R10 TMDB client', () => {
  it('parses discover pages, drops titles without posters and caps pages at 25', () => {
    const page = parseTmdbPage({
      page: 1,
      total_pages: 400,
      results: [
        { id: 1, title: 'Rocky', release_date: '1976-11-21', poster_path: '/r.jpg' },
        { id: 2, title: 'No poster', release_date: '2000-01-01', poster_path: null },
        { id: 1, title: 'Rocky again', poster_path: '/r.jpg' },
        { id: 3, title: 'Undated', release_date: '', poster_path: '/u.jpg' },
      ],
    }, 'movie');
    expect(page.totalPages).toBe(25);
    expect(page.items).toEqual([
      { id: 1, kind: 'movie', title: 'Rocky', year: 1976, posterPath: '/r.jpg' },
      { id: 3, kind: 'movie', title: 'Undated', year: null, posterPath: '/u.jpg' },
    ]);
    expect(parseTmdbPage({ results: [{ id: 9, name: 'Glee', first_air_date: '2009-05-19', poster_path: '/g.jpg' }] }, 'tv').items[0])
      .toEqual({ id: 9, kind: 'tv', title: 'Glee', year: 2009, posterPath: '/g.jpg' });
    expect(parseTmdbPage(null, 'movie')).toEqual({ items: [], page: 1, totalPages: 0 });
    expect(tmdbPosterUrl('/r.jpg')).toBe('https://image.tmdb.org/t/p/w342/r.jpg');
  });

  it('is off when the proxy is missing (SPA fallback HTML or 404) and on with TMDB JSON', async () => {
    const html = new TmdbApi({ fetchFn: async () => new Response('<html></html>', { headers: { 'Content-Type': 'text/html' } }) });
    expect(await html.enabled()).toBe(false);
    const missing = new TmdbApi({ fetchFn: async () => json({ error: 'not found' }, 404) });
    expect(await missing.enabled()).toBe(false);
    const down = new TmdbApi({ fetchFn: async () => { throw new TypeError('network'); } });
    expect(await down.enabled()).toBe(false);
    const on = new TmdbApi({ fetchFn: async () => json({ genres: [] }) });
    expect(await on.enabled()).toBe(true);
  });

  it('calls the same-origin proxy and caches pages', async () => {
    const urls: string[] = [];
    const api = new TmdbApi({
      clock: () => new Date('2026-12-08T00:00:00Z'),
      fetchFn: async (input) => {
        urls.push(String(input));
        return json({ page: 1, total_pages: 3, results: [{ id: 7, title: 'Seven', release_date: '1995-09-22', poster_path: '/7.jpg' }] });
      },
    });
    const filter = { param: 'with_genres' as const, ids: [28] };
    expect(api.peek('movie', filter, 'popular')).toBeNull();
    const first = await api.discover('movie', filter, 'popular');
    const second = await api.discover('movie', filter, 'popular');
    expect(second).toBe(first);
    expect(api.peek('movie', filter, 'popular')).toBe(first);
    expect(urls).toHaveLength(1);
    expect(urls[0]).toMatch(/^\/tmdb\/3\/discover\/movie\?/);
    expect(urls[0]).toContain('with_genres=28');
  });
});

describe('R10 TMDB proxy', () => {
  function upstream(status = 200, body: unknown = { results: [] }) {
    const calls: { url: string; headers: Headers; method: string }[] = [];
    const fetchFn = (async (input: RequestInfo | URL, init?: RequestInit) => {
      calls.push({ url: String(input), headers: new Headers(init?.headers), method: init?.method ?? 'GET' });
      return json(body, status);
    }) as typeof fetch;
    return { calls, fetchFn };
  }

  it('answers 404 with no token and never calls TMDB', async () => {
    const { calls, fetchFn } = upstream();
    const proxy = createTmdbProxy({ token: '', fetchFn });
    const response = await proxy(new Request('http://localhost/tmdb/3/discover/movie'));
    expect(response.status).toBe(404);
    expect(calls).toHaveLength(0);
  });

  it('allows only the listed paths and GET', async () => {
    const { calls, fetchFn } = upstream();
    const proxy = createTmdbProxy({ token: TOKEN, fetchFn });
    expect((await proxy(new Request('http://localhost/tmdb/3/account'))).status).toBe(404);
    expect((await proxy(new Request('http://localhost/tmdb/3/discover/movie/../../account'))).status).toBe(404);
    expect((await proxy(new Request('http://localhost/tmdb/3/movie/603'))).status).toBe(404);
    expect((await proxy(new Request('http://localhost/tmdb/3/discover/movie', { method: 'POST', body: '{}' }))).status).toBe(405);
    expect(calls).toHaveLength(0);
    expect((await proxy(new Request('http://localhost/tmdb/3/genre/tv/list'))).status).toBe(200);
    expect((await proxy(new Request('http://localhost/tmdb/3/discover/tv?page=1'))).status).toBe(200);
  });

  it('adds the Bearer token, drops incoming headers and api_key, and never echoes the token', async () => {
    const { calls, fetchFn } = upstream();
    const proxy = createTmdbProxy({ token: TOKEN, fetchFn });
    const response = await proxy(new Request('http://localhost/tmdb/3/discover/movie?page=1&api_key=x&with_genres=28', {
      headers: { Cookie: 'a=b', 'X-Plex-Token': 'plex', Authorization: 'Bearer other' },
    }));
    expect(response.status).toBe(200);
    expect(await response.text()).not.toContain(TOKEN);
    expect(calls[0]?.url).toBe('https://api.themoviedb.org/3/discover/movie?page=1&with_genres=28');
    expect(calls[0]?.headers.get('authorization')).toBe(`Bearer ${TOKEN}`);
    expect(calls[0]?.headers.get('cookie')).toBeNull();
    expect(calls[0]?.headers.get('x-plex-token')).toBeNull();
    expect(normalizeTmdbQuery('?b=2&a=1&API_KEY=z')).toBe('a=1&b=2');
  });

  it('caches 200s for ten minutes in a small LRU and never caches failures', async () => {
    let nowMs = 0;
    const { calls, fetchFn } = upstream();
    const proxy = createTmdbProxy({ token: TOKEN, fetchFn, now: () => nowMs, maxEntries: 2 });
    const get = (q: string) => proxy(new Request(`http://localhost/tmdb/3/discover/movie?${q}`));
    await get('page=1');
    await get('page=1');
    expect(calls).toHaveLength(1);
    nowMs = 10 * 60 * 1000 + 1;
    await get('page=1');
    expect(calls).toHaveLength(2);
    await get('page=2');
    await get('page=3');
    await get('page=1');
    expect(calls).toHaveLength(5);

    const failing = upstream(500, { status_message: 'boom' });
    const failingProxy = createTmdbProxy({ token: TOKEN, fetchFn: failing.fetchFn });
    expect((await failingProxy(new Request('http://localhost/tmdb/3/discover/tv'))).status).toBe(500);
    await failingProxy(new Request('http://localhost/tmdb/3/discover/tv'));
    expect(failing.calls).toHaveLength(2);
  });

  it('answers 502 when TMDB cannot be reached', async () => {
    const proxy = createTmdbProxy({ token: TOKEN, fetchFn: (async () => { throw new Error('down'); }) as typeof fetch });
    const response = await proxy(new Request('http://localhost/tmdb/3/discover/movie'));
    expect(response.status).toBe(502);
    expect(await response.text()).not.toContain(TOKEN);
  });
});

describe('R10 library matching and rows', () => {
  it('reads tmdb guids per kind from a section listing', () => {
    const index = parseTmdbGuidIndex(JSON.stringify({
      MediaContainer: {
        Metadata: [
          { ratingKey: '10', type: 'movie', Guid: [{ id: 'imdb://tt1' }, { id: 'tmdb://603' }] },
          { ratingKey: 11, type: 'show', Guid: [{ id: 'tmdb://603' }, { id: 'tvdb://5' }] },
          { ratingKey: '12', type: 'episode', Guid: [{ id: 'tmdb://9' }] },
          { ratingKey: '13', type: 'movie' },
        ],
      },
    }));
    expect([...index]).toEqual([['movie:603', '10'], ['tv:603', '11']]);
    expect(tmdbAvailability(title(603, 'The Matrix'), index)).toEqual(inLibrary('10'));
    expect(tmdbAvailability(title(604, 'Reloaded'), index)).toEqual(NOT_IN_LIBRARY);
    expect(tmdbAvailability(title(604, 'Reloaded'), null)).toEqual(UNKNOWN_AVAILABILITY);
  });

  it('builds a library item that opens the server title', () => {
    const item = libraryItemForTmdb(title(603, 'The Matrix', 1999), '10');
    expect(item).toMatchObject({ ratingKey: '10', type: 'movie', title: 'The Matrix', year: 1999, availability: inLibrary('10') });
    expect(libraryItemForTmdb(title(1, 'Glee', 2009, 'tv'), '20').type).toBe('show');
  });

  it('resolves to the Plex title with the same kind, title and year, library first', () => {
    const discover = plexItem({ ratingKey: 'abc', type: 'movie', title: 'Rocky', year: 1976 });
    const library = plexItem({ ratingKey: '5', type: 'movie', title: 'Rocky', year: 1977, availability: inLibrary('5') });
    const show = plexItem({ ratingKey: 'def', type: 'show', title: 'Rocky', year: 1976 });
    const wrongYear = plexItem({ ratingKey: 'ghi', type: 'movie', title: 'Rocky', year: 2006 });
    expect(bestTmdbMatch(title(1, 'Rocky', 1976), [show, wrongYear, discover, library])).toBe(library);
    expect(bestTmdbMatch(title(1, 'Rocky', 1976), [show, wrongYear, discover])).toBe(discover);
    expect(bestTmdbMatch(title(1, 'Rocky', 1976, 'tv'), [discover, show])).toBe(show);
    expect(bestTmdbMatch(title(1, 'Creed', 2015), [discover])).toBeNull();
  });

  it('shows each title once across Plex shelves and TMDB rows, dropping empty rows', () => {
    const exclude = new Set(plexShelfTitleKeys([
      plexItem({ ratingKey: 'x', type: 'movie', title: 'Rocky', year: 1976 }),
      plexItem({ ratingKey: 'y', type: 'episode', title: 'Pilot', year: 2001 }),
    ]));
    const rows = buildTmdbRows([
      { kind: 'movie', row: 'popular', items: [title(1, 'Rocky', 1976), title(2, 'Creed', 2015)] },
      { kind: 'movie', row: 'top-rated', items: [title(2, 'Creed', 2015), title(3, 'Raging Bull', 1980)] },
      { kind: 'movie', row: 'new', items: [title(1, 'Rocky', 1976)] },
      { kind: 'tv', row: 'popular', items: [title(2, 'Creed', 2015, 'tv')] },
    ], exclude);
    expect(rows.map((row) => [row.kind, row.row, row.items.map((item) => item.id)])).toEqual([
      ['movie', 'popular', [2]],
      ['movie', 'top-rated', [3]],
      ['tv', 'popular', [2]],
    ]);
  });

  it('catalog reads tmdb guids across video sections and caches them', async () => {
    const server: SelectedServer = { id: 'srv', name: 'Home', baseUrl: 'https://server.example.test:32400', accessToken: 'server-token' };
    const seen: URL[] = [];
    const fetchFn = (async (input: RequestInfo | URL) => {
      const url = new URL(String(input));
      seen.push(url);
      if (url.pathname === '/library/sections') {
        return json({ MediaContainer: { Directory: [{ key: '1', type: 'movie', title: 'Movies' }, { key: '2', type: 'show', title: 'TV' }] } });
      }
      if (url.pathname === '/library/sections/1/all') {
        return json({ MediaContainer: { Metadata: [{ ratingKey: '10', type: 'movie', Guid: [{ id: 'tmdb://603' }] }] } });
      }
      if (url.pathname === '/library/sections/2/all') return json({ error: 'down' }, 500);
      throw new Error(`Unhandled ${url}`);
    }) as typeof fetch;
    const repo = new CatalogRepository({
      serverApi: new PlexServerApi({ deviceName: 'Test', fetchFn }),
      discoverApi: new PlexDiscoverApi({ deviceName: 'Test', fetchFn }),
      sessionProvider: async () => ({ authToken: 'account', server, clientId: 'c' }),
      clock: () => 0,
    });
    const index = await repo.tmdbLibraryIndex();
    expect([...index]).toEqual([['movie:603', '10']]);
    const sectionCall = seen.find((url) => url.pathname === '/library/sections/1/all');
    expect(sectionCall?.searchParams.get('includeGuids')).toBe('1');
    expect(sectionCall?.searchParams.get('excludeElements')?.split(',')).not.toContain('Guid');
    const calls = seen.length;
    expect(await repo.tmdbLibraryIndex()).toBe(index);
    expect(seen.length).toBe(calls);
  });
});

describe('R10 See all routing', () => {
  const sections = [{ id: '1', type: 'movie', title: 'Movies' }] as Parameters<typeof barStateFromSearchParams>[1];

  it('round-trips the See all list and sort through the URL', () => {
    const bar = barStateFromSearchParams(new URLSearchParams('section=1&genre=biography&genreView=discover&list=movie-top-rated&listSort=a-z'), sections);
    expect(bar).toMatchObject({ genreSlug: 'biography', tmdbList: 'movie-top-rated', tmdbSort: 'a-z' });
    expect(barStateToSearchParams(bar!, '1').toString()).toBe('section=1&genre=biography&genreView=discover&list=movie-top-rated&listSort=a-z');
    expect(barStateFromSearchParams(new URLSearchParams('genre=biography&list=bogus'), sections)?.tmdbList).toBeUndefined();
    expect(parseTmdbList('tv-new')).toEqual({ id: 'tv-new', kind: 'tv', row: 'new' });
    expect(parseTmdbList('movie-')).toBeNull();
  });

  it('clears the list when the genre changes and keeps a separate scroll key', () => {
    const inList = { ...INITIAL_BROWSE_BAR_STATE, sectionId: '1', genreSlug: 'sport', genreServer: false, tmdbList: 'movie-new', tmdbSort: null };
    expect(reduceBrowseBar(inList, { kind: 'exitGenre' }).tmdbList).toBeNull();
    expect(reduceBrowseBar(inList, { kind: 'openGenre', genreSlug: 'war' }).tmdbList).toBeNull();
    expect(buildBrowseGridScrollKey(inList, 0)).not.toBe(buildBrowseGridScrollKey({ ...inList, tmdbList: null }, 0));
  });

  it('Back from See all returns to the genre page, not the genre list', () => {
    expect(resolveBackAction({
      pathname: '/browse', search: '?genre=sport&genreView=discover&list=movie-popular&listSort=newest', hasModal: false, topTabsFocused: false,
    })).toEqual({ kind: 'exit-browse-genre', to: '/browse?genre=sport&genreView=discover' });
  });
});

describe('TMDB proxy per-client limit (public site)', () => {
  it('turns away a client after its uncached calls for the minute, others still pass', async () => {
    const fetchFn = (async () => new Response('{"results":[]}', { status: 200, headers: { 'content-type': 'application/json' } })) as unknown as typeof fetch;
    const proxy = createTmdbProxy({ token: 't', fetchFn, perClientPerMin: 2, now: () => 0 });
    const req = (page: number) => new Request(`http://x/tmdb/3/discover/movie?page=${page}`);
    expect((await proxy(req(1), 'a')).status).toBe(200);
    expect((await proxy(req(2), 'a')).status).toBe(200);
    expect((await proxy(req(3), 'a')).status).toBe(429);
    expect((await proxy(req(1), 'a')).status).toBe(200); // cached, no upstream call
    expect((await proxy(req(3), 'b')).status).toBe(200);
  });
});
