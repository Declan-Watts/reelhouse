import { describe, expect, it } from 'vitest';
import {
  buildGenreRowCandidates,
  buildTopPicks,
  claimRecommendationRows,
  continueWatchingTitles,
  discoverSlugForGenre,
  genreAffinity,
  orderExploreGenres,
  orderHomeWatchlist,
  parseWatchHistory,
  roundRobin,
  topGenres,
  watchedKeys,
  type WatchedTitle,
} from '../data/homeRecommendations';
import type { HomeSnapshot } from '../data/homeSnapshotStore';
import { inLibrary, NOT_IN_LIBRARY, type MediaItem } from '../data/plexModels';
import { ROW_CONTINUE_WATCHING, ROW_ON_DECK, ROW_RECENTLY_ADDED } from '../data/plexServerApi';
import {
  assembleHomeRows,
  genreRowId,
  homeCardBadgeLabel,
  ROW_BECAUSE_YOU_WATCHED,
  ROW_EXPLORE_GENRES,
  ROW_TOP_PICKS,
  ROW_YOUR_WATCHLIST,
} from '../ui/home/homeRows';
import { homeRequestBudget, loadRecommendations, RECOMMENDATIONS_MAX_AGE_MS } from '../ui/home/useHomeData';

/**
 * Round 7 shared cases. The same table lives in app/src/test/.../HomeRecommendationsTest.kt.
 * NOW is fixed; ages are in days before NOW.
 */
const NOW = 1_800_000_000;
const DAY = 24 * 60 * 60;
const daysAgo = (days: number) => NOW - days * DAY;

function item(key: string, opts: Partial<MediaItem> & { onServer?: boolean } = {}): MediaItem {
  const { onServer = true, ...rest } = opts;
  const type = rest.type ?? 'movie';
  return {
    ratingKey: key, type, title: key, showTitle: null, summary: '', year: 2024, contentRating: null,
    seasonNumber: null, episodeNumber: null, durationMs: 0, viewOffsetMs: 0, artPath: null, landscapePath: null,
    posterPath: null, grandparentRatingKey: null, guid: `plex://${type}/${key}`,
    availability: onServer ? inLibrary(key) : NOT_IN_LIBRARY, onWatchlist: false, grandparentGuid: null,
    genres: [], libraryAddedAt: null, originallyAvailableAt: null, ...rest,
  };
}

function watched(key: string, genres: string[], ageDays: number, type: 'movie' | 'show' = 'movie'): WatchedTitle {
  return { key, type, guid: `plex://${type}/${key}`, genres, lastViewedAt: daysAgo(ageDays), item: item(key, { type, genres }) };
}

const keys = (items: readonly MediaItem[]) => items.map((entry) => entry.ratingKey);
const slugs = (titles: WatchedTitle[]) => topGenres(genreAffinity(titles, NOW)).map((genre) => genre.slug);

describe('genre affinity (shared cases)', () => {
  it('A1 scores +1 per title and +1 more when watched in the last 30 days', () => {
    const affinity = genreAffinity([
      watched('a', ['Action', 'Drama'], 5),
      watched('b', ['Action'], 40),
      watched('c', ['Drama'], 2, 'show'),
    ], NOW);
    const bySlug = Object.fromEntries(affinity.map((genre) => [genre.slug, genre]));
    expect(bySlug.action).toMatchObject({ score: 3, titleCount: 2, types: ['movie'] });
    expect(bySlug.drama).toMatchObject({ score: 4, titleCount: 2 });
    expect(bySlug.drama?.types.sort()).toEqual(['movie', 'show']);
  });

  it('A2 needs score >= 2 and at least 2 distinct titles', () => {
    expect(slugs([watched('a', ['Comedy'], 1)])).toEqual([]);
    expect(slugs([watched('a', ['Horror'], 90), watched('b', ['Horror'], 120)])).toEqual(['horror']);
  });

  it('A3 orders by score, ties by most recent watch', () => {
    expect(slugs([
      watched('t1', ['Thriller'], 50), watched('t2', ['Thriller'], 60),
      watched('c1', ['Crime'], 45), watched('c2', ['Crime'], 70),
      watched('d1', ['Drama'], 1), watched('d2', ['Drama'], 100),
    ])).toEqual(['drama', 'crime', 'thriller']);
  });

  it('A4 the 30-day bonus includes exactly 30 days and excludes 31', () => {
    const [genre] = genreAffinity([watched('a', ['War'], 30), watched('b', ['War'], 31)], NOW);
    expect(genre?.score).toBe(3);
  });

  it('A5 counts a show once however many times it appears', () => {
    const episode = (key: string) => item(key, {
      type: 'episode', grandparentRatingKey: 'show-1', grandparentGuid: 'plex://show/show-1', showTitle: 'Below Deck',
    });
    const titles = [
      ...continueWatchingTitles([episode('e1'), episode('e2')]),
      watched('show-1', ['Reality'], 3, 'show'),
    ];
    expect(genreAffinity(titles, NOW)).toEqual([
      expect.objectContaining({ slug: 'reality', score: 2, titleCount: 1, types: ['show'] }),
    ]);
  });

  it('A6 keeps at most 3 genres', () => {
    const genres = ['Action', 'Comedy', 'Drama', 'Horror'];
    expect(slugs([watched('a', genres, 1), watched('b', genres, 2)])).toHaveLength(3);
  });

  it('A7 uses the Browse slug normalisation', () => {
    const [genre] = topGenres(genreAffinity([
      watched('a', ['Sci-Fi & Fantasy'], 1, 'show'), watched('b', ['Science Fiction & Fantasy'], 2, 'show'),
    ], NOW));
    expect(genre).toMatchObject({ slug: 'sci-fi-fantasy', titleCount: 2 });
    // Discover slug from the label, with the same aliases as TV discoverGenreSlug.
    expect(discoverSlugForGenre(genre!.label)).toBe('sci-fi-and-fantasy');
    expect(discoverSlugForGenre('Science Fiction')).toBe('sci-fi-and-fantasy');
    expect(discoverSlugForGenre('Adventure')).toBe('action');
    expect(discoverSlugForGenre('Mystery')).toBe('thriller');
    expect(discoverSlugForGenre('Action')).toBe('action');
    expect(discoverSlugForGenre('Biography')).toBeNull();
    expect(discoverSlugForGenre('History')).toBeNull();
  });

  it('A8 no history gives no genres', () => {
    expect(slugs([])).toEqual([]);
  });
});

describe('interleave and dedupe (shared cases)', () => {
  it('B1 interleaves seeds round-robin', () => {
    expect(roundRobin([['a1', 'a2', 'a3'], ['b1'], ['c1', 'c2']])).toEqual(['a1', 'b1', 'c1', 'a2', 'c2', 'a3']);
  });

  it('B2 top picks: round-robin, then genre row 1, deduped, watched dropped, up to 20', () => {
    const seen = watchedKeys([watched('w', [], 1)]);
    const picks = buildTopPicks(
      [[item('a1'), item('w'), item('a2')], [item('b1'), item('a1')]],
      [item('g1'), item('b1'), item('g2')],
      seen,
    );
    expect(keys(picks)).toEqual(['a1', 'b1', 'a2', 'g1', 'g2']);
    const many = Array.from({ length: 30 }, (_, i) => item(`m${i}`));
    expect(buildTopPicks([many], [], new Set())).toHaveLength(20);
  });

  it('B3 a title shows in at most one recommendation row; later rows fill from their own list', () => {
    const [picks, because, genre] = claimRecommendationRows([
      [item('x'), item('y')],
      [item('y'), item('z')],
      [item('x'), item('z'), item('w')],
    ]);
    expect([keys(picks!), keys(because!), keys(genre!)]).toEqual([['x', 'y'], ['z'], ['w']]);
    const long = Array.from({ length: 25 }, (_, i) => item(`n${i}`));
    const [first, second] = claimRecommendationRows([long.slice(0, 10), long]);
    expect(keys(second!)).toEqual(keys(long.slice(10, 25)));
    expect(first).toHaveLength(10);
  });

  it('B5 a genre row removes titles shown in earlier rows first, then caps at 20', () => {
    const candidates = Array.from({ length: 45 }, (_, i) => item(`c${i}`));
    const genreRow = buildGenreRowCandidates(candidates, [], new Set(), ['movie']);
    expect(genreRow).toHaveLength(45);
    const [picks, because, genre] = claimRecommendationRows([candidates.slice(0, 20), candidates.slice(20, 40), genreRow]);
    expect(keys(picks!)).toEqual(keys(candidates.slice(0, 20)));
    expect(keys(because!)).toEqual(keys(candidates.slice(20, 40)));
    expect(keys(genre!)).toEqual(['c40', 'c41', 'c42', 'c43', 'c44']);
  });

  it('B4 genre rows: Discover first, then server titles, same media types, no watched titles', () => {
    const seen = watchedKeys([watched('dune', [], 1)]);
    const rows = buildGenreRowCandidates(
      [item('t1', { onServer: false }), item('dune'), item('s1', { type: 'show', onServer: false }), item('p1')],
      [item('p1'), item('srv1')],
      seen,
      ['movie'],
    );
    expect(keys(rows)).toEqual(['t1', 'p1', 'srv1']);
  });
});

describe('Home row order (shared cases)', () => {
  const row = (id: string, items: MediaItem[], title = id) => ({ id, title, cardStyle: 'POSTER_2_3' as const, items });

  it('C1 puts personal rows above Recently Added', () => {
    const rows = assembleHomeRows({
      libraryRows: [
        row(ROW_RECENTLY_ADDED, [item('ra')]),
        { ...row(ROW_CONTINUE_WATCHING, [item('cw')]), cardStyle: 'LANDSCAPE_16_9' },
        row(ROW_ON_DECK, [item('od')]),
      ],
      watchlist: [item('wl')],
      topPicks: [item('tp'), item('shared')],
      discoverRows: [
        row('home.trending-plex', [item('tr', { onServer: false })], 'Trending on Plex'),
        row('home.top_watchlisted', [item('mw', { onServer: false })], 'Most watchlisted'),
        row('home.coming-soon', [item('cs', { onServer: false })], 'Coming soon'),
      ],
      becauseYouWatchedTitle: 'Dune',
      relatedItems: [item('shared'), item('rel')],
      genreRows: [
        { slug: 'action', label: 'Action', items: [item('shared'), item('act')] },
        { slug: 'drama', label: 'Drama', items: [] },
      ],
      topGenreSlugs: ['drama', 'action'],
      genres: [
        { sectionId: '1', genreId: '1', title: 'Action' },
        { sectionId: '1', genreId: '2', title: 'Comedy' },
        { sectionId: '1', genreId: '3', title: 'Drama' },
      ],
    });
    expect(rows.map((r) => [r.id, r.title])).toEqual([
      [ROW_CONTINUE_WATCHING, ROW_CONTINUE_WATCHING],
      [ROW_ON_DECK, ROW_ON_DECK],
      [ROW_YOUR_WATCHLIST, 'Your watchlist'],
      [ROW_TOP_PICKS, 'Top picks for you'],
      ['home.trending-plex', 'Trending now'],
      [ROW_BECAUSE_YOU_WATCHED, 'Because you watched Dune'],
      [genreRowId('action'), 'Action for you'],
      ['home.top_watchlisted', 'Most watchlisted'],
      ['home.coming-soon', 'Coming soon'],
      [ROW_RECENTLY_ADDED, ROW_RECENTLY_ADDED],
      [ROW_EXPLORE_GENRES, 'Explore genres'],
    ]);
    const media = (id: string) => {
      const found = rows.find((r) => r.id === id);
      return found?.type === 'media' ? keys(found.row.items) : [];
    };
    expect(media(ROW_TOP_PICKS)).toEqual(['tp', 'shared']);
    expect(media(ROW_BECAUSE_YOU_WATCHED)).toEqual(['rel']);
    expect(media(genreRowId('action'))).toEqual(['act']);
    const explore = rows.at(-1);
    expect(explore?.type === 'genres' && explore.genres.map((genre) => genre.title)).toEqual(['Drama', 'Action', 'Comedy']);
  });

  it('C2 drops every empty row', () => {
    const rows = assembleHomeRows({ libraryRows: [row(ROW_RECENTLY_ADDED, [item('ra')])], becauseYouWatchedTitle: 'Dune' });
    expect(rows.map((r) => r.id)).toEqual([ROW_RECENTLY_ADDED]);
  });

  it('C3 watchlist: on-server titles first, newest arrivals first, then the rest in order, up to 30', () => {
    const ordered = orderHomeWatchlist([
      item('missing1', { onServer: false }),
      item('old', { libraryAddedAt: daysAgo(100) }),
      item('missing2', { onServer: false }),
      item('fresh', { libraryAddedAt: daysAgo(1) }),
    ]);
    expect(keys(ordered)).toEqual(['fresh', 'old', 'missing1', 'missing2']);
    expect(orderHomeWatchlist(Array.from({ length: 40 }, (_, i) => item(`w${i}`)))).toHaveLength(30);
  });

  it('C4 watchlist badges: New, Coming soon, otherwise the card shows Not on your server', () => {
    const today = '2026-12-08';
    const now = Math.floor(Date.parse('2026-12-08T12:00:00Z') / 1000);
    expect(homeCardBadgeLabel(item('a', { libraryAddedAt: now - DAY }), 'WATCHLIST', now, today)).toBe('New');
    expect(homeCardBadgeLabel(item('b', { onServer: false, originallyAvailableAt: '2027-03-01' }), 'WATCHLIST', now, today))
      .toBe('Coming soon');
    expect(homeCardBadgeLabel(item('c', { onServer: false, onWatchlist: true }), 'WATCHLIST', now, today)).toBeNull();
    expect(homeCardBadgeLabel(item('d'), 'GENRE', now, today)).toBe('On your server');
    expect(homeCardBadgeLabel(item('e', { onServer: false }), 'GENRE', now, today)).toBeNull();
  });

  it('C5 Explore genres keeps its order without history', () => {
    const genres = [{ title: 'Comedy' }, { title: 'Action' }];
    expect(orderExploreGenres(genres, [])).toEqual(genres);
  });
});

describe('recommendation cache window', () => {
  it('reuses Top picks and genre rows for 10 minutes, then reloads them', () => {
    const saved: HomeSnapshot = {
      serverId: 's', savedAtMs: 0, libraryRows: [], discoverRows: [], watchlist: [], becauseYouWatchedTitle: null,
      relatedItems: [], genres: [], secondarySavedAtMs: 0, recommendationsSavedAtMs: 0,
    };
    expect(RECOMMENDATIONS_MAX_AGE_MS).toBe(10 * 60 * 1000);
    expect(homeRequestBudget(saved, RECOMMENDATIONS_MAX_AGE_MS - 1).reloadRecommendations).toBe(false);
    expect(homeRequestBudget(saved, RECOMMENDATIONS_MAX_AGE_MS).reloadRecommendations).toBe(true);
    expect(homeRequestBudget(saved, 1, true).reloadRecommendations).toBe(true);
  });
});

describe('Home snapshot genre rows', () => {
  it('keeps enough genre candidates to restore the same cards, without summaries', async () => {
    const { HomeSnapshotStore } = await import('../data/homeSnapshotStore');
    const data = new Map<string, string>();
    const storage = {
      get length() { return data.size; }, clear: () => data.clear(), key: (i: number) => [...data.keys()][i] ?? null,
      getItem: (k: string) => data.get(k) ?? null, setItem: (k: string, v: string) => { data.set(k, v); },
      removeItem: (k: string) => { data.delete(k); },
    } satisfies Storage;
    const store = new HomeSnapshotStore(() => storage);
    const items = Array.from({ length: 120 }, (_, i) => item(`g${i}`, { summary: 'Long summary' }));
    store.save({
      serverId: 's', savedAtMs: 1, libraryRows: [{ id: ROW_RECENTLY_ADDED, title: 'Recently Added', cardStyle: 'POSTER_2_3', items: [item('ra')] }],
      discoverRows: [], watchlist: [], becauseYouWatchedTitle: null, relatedItems: [], genres: [],
      genreRows: [{ slug: 'action', label: 'Action', items }],
    }, 'token');
    const restored = store.load('s', 'token')?.genreRows?.[0]?.items ?? [];
    expect(restored).toHaveLength(100);
    expect(restored[0]?.summary).toBe('');
  });
});

describe('watch history parsing', () => {
  it('keeps watched movies and shows only', () => {
    const body = JSON.stringify({ MediaContainer: { Metadata: [
      { ratingKey: '1', type: 'movie', title: 'Dune', guid: 'plex://movie/d', lastViewedAt: NOW, Genre: [{ tag: 'Action' }] },
      { ratingKey: '2', type: 'movie', title: 'Unwatched', guid: 'plex://movie/u' },
      { ratingKey: '3', type: 'show', title: 'Below Deck', guid: 'plex://show/b', lastViewedAt: NOW - 5 },
    ] } });
    expect(parseWatchHistory(body).map((title) => [title.key, title.type, title.genres, title.lastViewedAt]))
      .toEqual([['1', 'movie', ['Action'], NOW], ['3', 'show', [], NOW - 5]]);
  });
});

describe('loadRecommendations', () => {
  const baseSnapshot = (): HomeSnapshot => ({
    serverId: 's', savedAtMs: 0, libraryRows: [], discoverRows: [], watchlist: [], becauseYouWatchedTitle: null,
    relatedItems: [], genres: [],
  });

  function harness(overrides: Partial<Parameters<typeof loadRecommendations>[0]> = {}) {
    let snapshot = baseSnapshot();
    const calls: string[] = [];
    const catalog = {
      watchHistory: async () => [watched('a', ['Action'], 1), watched('b', ['Action', 'Biography'], 2), watched('c', ['Biography'], 3)],
      related: async (seed: MediaItem) => { calls.push(`related:${seed.ratingKey}`); return [item(`rel-${seed.ratingKey}`), item('a')]; },
      discoverGenreItems: async (slug: string) => { calls.push(`discover:${slug}`); return [item(`d-${slug}`, { onServer: false })]; },
      serverGenreItems: async (slug: string) => { calls.push(`server:${slug}`); return [item(`s-${slug}`)]; },
      ...overrides,
    };
    const run = () => loadRecommendations(catalog, [], new AbortController().signal,
      (patch) => { snapshot = { ...snapshot, ...patch }; }, () => snapshot, NOW);
    return { run, calls, snapshot: () => snapshot };
  }

  it('builds genre rows and top picks from the watch history', async () => {
    const { run, calls, snapshot } = harness();
    await run();
    expect(snapshot().topGenreSlugs).toEqual(['action', 'biography']);
    expect(snapshot().genreRows?.map((row) => [row.label, keys(row.items)])).toEqual([
      ['Action', ['d-action', 's-action']],
      ['Biography', ['s-biography']],
    ]);
    expect(calls).not.toContain('discover:biography');
    expect(keys(snapshot().topPicks ?? [])).toEqual(['rel-a', 'rel-b', 'rel-c', 'd-action', 's-action']);
  });

  it('hides rows whose requests fail', async () => {
    const { run, snapshot } = harness({
      related: async () => { throw new Error('offline'); },
      discoverGenreItems: async () => { throw new Error('offline'); },
      serverGenreItems: async () => { throw new Error('offline'); },
    });
    await run();
    expect(snapshot().genreRows?.every((row) => row.items.length === 0)).toBe(true);
    expect(snapshot().topPicks).toEqual([]);
    const rows = assembleHomeRows({ ...snapshot(), libraryRows: [{ id: ROW_RECENTLY_ADDED, title: 'Recently Added', cardStyle: 'POSTER_2_3', items: [item('ra')] }] });
    expect(rows.map((r) => r.id)).toEqual([ROW_RECENTLY_ADDED]);
  });

  it('adds nothing without watch history', async () => {
    const { run, calls, snapshot } = harness({ watchHistory: async () => [] });
    await run();
    expect(snapshot().genreRows).toEqual([]);
    expect(snapshot().topPicks).toEqual([]);
    expect(calls).toEqual([]);
  });
});

describe('Round 7 data requests', () => {
  it('reads watch history and unwatched genre titles with the probed params', async () => {
    const { CatalogRepository } = await import('../data/catalogRepository');
    const { PlexServerApi } = await import('../data/plexServerApi');
    const { PlexDiscoverApi } = await import('../data/plexDiscoverApi');
    const seen: URL[] = [];
    const ok = (body: unknown) => new Response(JSON.stringify(body), { status: 200 });
    const fakeFetch: typeof fetch = async (input) => {
      const url = new URL(typeof input === 'string' ? input : input instanceof URL ? input.href : input.url);
      seen.push(url);
      if (url.pathname === '/library/sections') {
        return ok({ MediaContainer: { Directory: [
          { key: '1', type: 'movie', title: 'Movies' }, { key: '2', type: 'show', title: 'TV' }, { key: '3', type: 'artist', title: 'Music' },
        ] } });
      }
      if (url.pathname.endsWith('/genre')) return ok({ MediaContainer: { Directory: [{ key: '7', title: 'Action' }] } });
      if (url.pathname.endsWith('/all') && url.searchParams.get('sort') === 'lastViewedAt:desc') {
        return ok({ MediaContainer: { Metadata: [
          { ratingKey: `${url.pathname.split('/')[3]}0`, type: url.pathname.includes('/1/') ? 'movie' : 'show', title: 'T', lastViewedAt: NOW },
        ] } });
      }
      if (url.pathname.endsWith('/all')) {
        return ok({ MediaContainer: { Metadata: [
          { ratingKey: 'low', type: 'movie', title: 'Low', audienceRating: 5 }, { ratingKey: 'high', type: 'movie', title: 'High', audienceRating: 9 },
        ] } });
      }
      throw new Error(`Unexpected ${url.pathname}`);
    };
    const repo = new CatalogRepository({
      serverApi: new PlexServerApi({ fetchFn: fakeFetch }),
      discoverApi: new PlexDiscoverApi({ fetchFn: fakeFetch, discoverBaseUrl: 'https://discover.example.test' }),
      sessionProvider: async () => ({ authToken: 't', clientId: 'c', server: { id: 's', name: 'S', baseUrl: 'https://pms.example.test', accessToken: 'a' } }),
    });

    expect((await repo.watchHistory()).map((title) => [title.key, title.type])).toEqual([['10', 'movie'], ['20', 'show']]);
    const history = seen.filter((url) => url.searchParams.get('sort') === 'lastViewedAt:desc');
    expect(history.map((url) => url.pathname)).toEqual(['/library/sections/1/all', '/library/sections/2/all']);
    expect(history[0]?.searchParams.get('X-Plex-Container-Size')).toBe('100');
    expect(history[0]?.searchParams.get('lastViewedAt>>')).toBe('0');
    expect(history[0]?.search).toContain('lastViewedAt%3E%3E=0');

    expect(keys(await repo.serverGenreItems('action', ['movie']))).toEqual(['high', 'low']);
    const genre = seen.find((url) => url.searchParams.get('sort') === 'audienceRating:desc');
    expect(genre?.pathname).toBe('/library/sections/1/all');
    expect(genre?.searchParams.get('genre')).toBe('7');
    expect(genre?.searchParams.get('unwatched')).toBe('1');
  });
});
