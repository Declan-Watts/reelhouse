import { describe, expect, it } from 'vitest';
import {
  CatalogRepository,
  interleave,
  mergeSearchResults,
  selectReadyFromWatchlist,
  selectRequestedFromWatchlist,
} from '../data/catalogRepository';
import { PlexDiscoverApi } from '../data/plexDiscoverApi';
import {
  inLibrary,
  itemDetailRatingKey,
  NOT_IN_LIBRARY,
  type LibraryIndexEntry,
  type MediaItem,
  type SelectedServer,
} from '../data/plexModels';
import { PlexServerApi } from '../data/plexServerApi';

const server: SelectedServer = {
  id: 'srv-1',
  name: 'Home Plex',
  baseUrl: 'https://server.example.test:32400',
  accessToken: 'server-secret-token',
};

const session = {
  authToken: 'account-secret-token',
  server,
  clientId: 'client-123',
};

function discoverItem(ratingKey: string, title: string, guid: string): MediaItem {
  return {
    ratingKey,
    type: 'movie',
    title,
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
    guid,
    availability: NOT_IN_LIBRARY,
    onWatchlist: true,
    grandparentGuid: null,
    genres: [],
    libraryAddedAt: null,
    originallyAvailableAt: null,
  };
}

describe('CatalogRepositoryTest', () => {
  it('interleaves two arrays evenly', () => {
    expect(interleave(['a', 'b', 'c'], ['1', '2'])).toEqual(['a', '1', 'b', '2', 'c']);
    expect(interleave([], ['1', '2'])).toEqual(['1', '2']);
  });

  it('merges search deduplicating by guid and enriching from library index and watchlist', () => {
    const libraryDune: MediaItem = {
      ratingKey: '9494',
      type: 'movie',
      title: 'Dune',
      showTitle: null,
      summary: 'Library copy',
      year: 2021,
      contentRating: 'PG-13',
      seasonNumber: null,
      episodeNumber: null,
      durationMs: 9_300_000,
      viewOffsetMs: 0,
      artPath: '/library/metadata/9494/art/1',
      landscapePath: '/library/metadata/9494/art/1',
      posterPath: '/library/metadata/9494/thumb/1',
      grandparentRatingKey: null,
      guid: 'plex://movie/5d776cac47dd6e001f6ee059',
      availability: inLibrary('9494'),
      onWatchlist: false,
      grandparentGuid: null,
      genres: [],
      libraryAddedAt: null,
      originallyAvailableAt: null,
    };
    const discoverDuneDup: MediaItem = {
      ...libraryDune,
      ratingKey: '5d776cac47dd6e001f6ee059',
      availability: NOT_IN_LIBRARY,
    };
    const discoverDuneTwo: MediaItem = {
      ...libraryDune,
      ratingKey: '5eb8f22237ccbe0041723253',
      title: 'Dune: Part Two',
      year: 2024,
      guid: 'plex://movie/5eb8f22237ccbe0041723253',
      availability: NOT_IN_LIBRARY,
    };
    const discoverDune1984InIndex: MediaItem = {
      ...libraryDune,
      ratingKey: '5d7768273c3c2a001fbcb51a',
      title: 'Dune',
      year: 1984,
      guid: 'plex://movie/5d7768273c3c2a001fbcb51a',
      availability: NOT_IN_LIBRARY,
    };

    const merged = mergeSearchResults(
      [libraryDune],
      [discoverDuneDup, discoverDuneTwo, discoverDune1984InIndex],
      new Map<string, LibraryIndexEntry>([
        ['plex://movie/5d7768273c3c2a001fbcb51a', { ratingKey: '7777', addedAt: 1700000000 }],
      ]),
      new Set(['5eb8f22237ccbe0041723253']),
    );

    expect(merged).toHaveLength(3);
    expect(merged[0]?.ratingKey).toBe('9494');
    expect(merged[0]?.availability).toEqual(inLibrary('9494'));
    expect(merged[0]?.onWatchlist).toBe(false);
    expect(merged[1]?.title).toBe('Dune: Part Two');
    expect(merged[1]?.availability).toEqual(NOT_IN_LIBRARY);
    expect(merged[1]?.onWatchlist).toBe(true);
    expect(merged[2]?.year).toBe(1984);
    expect(merged[2]?.availability).toEqual(inLibrary('7777'));
    expect(merged[2] ? itemDetailRatingKey(merged[2]) : null).toBe('7777');
  });

  it('splits watchlist into ready newest first and requested', () => {
    const dune1 = discoverItem('5d776cac47dd6e001f6ee059', 'Dune', 'plex://movie/5d776cac47dd6e001f6ee059');
    const dune2 = discoverItem('5eb8f22237ccbe0041723253', 'Dune: Part Two', 'plex://movie/5eb8f22237ccbe0041723253');
    const arrival = discoverItem('5d776b385af944001f1f6689', 'Arrival', 'plex://movie/5d776b385af944001f1f6689');

    const index = new Map<string, LibraryIndexEntry>([
      ['plex://movie/5d776cac47dd6e001f6ee059', { ratingKey: '9494', addedAt: 1700000100 }],
      ['plex://movie/5d776b385af944001f1f6689', { ratingKey: '9800', addedAt: 1755238573 }],
    ]);

    const ready = selectReadyFromWatchlist([dune1, dune2, arrival], index);
    expect(ready.map((i) => i.title)).toEqual(['Arrival', 'Dune']);
    expect(ready.map((i) => i.availability)).toEqual([inLibrary('9800'), inLibrary('9494')]);
    expect(ready.every((i) => i.onWatchlist)).toBe(true);

    const requested = selectRequestedFromWatchlist([dune1, dune2, arrival], index);
    expect(requested.map((i) => i.title)).toEqual(['Dune: Part Two']);
    expect(requested[0]?.availability).toEqual(NOT_IN_LIBRARY);
    expect(requested[0]?.onWatchlist).toBe(true);
  });

  it('uses isolated tokens, caches GUID index, interleaves related, and supports fallback', async () => {
    let nowMs = 1_000_000;
    const recordedRequests: Array<{ url: URL; method: string; headers: Headers }> = [];

    const fakeFetch: typeof fetch = async (input, init) => {
      const url = new URL(typeof input === 'string' ? input : input.toString());
      const method = (init?.method ?? 'GET').toUpperCase();
      const headers = new Headers(init?.headers);
      recordedRequests.push({ url, method, headers });

      const host = url.hostname;
      const path = url.pathname;
      const token = headers.get('X-Plex-Token');

      if (host === 'server.example.test') {
        expect(token).toBe('server-secret-token');
      } else if (host === 'discover.example.test') {
        expect(token).toBe('account-secret-token');
      } else {
        throw new Error(`Unexpected host: ${host}`);
      }

      const ok = (body: unknown) =>
        new Response(JSON.stringify(body), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        });

      if (host === 'server.example.test' && path === '/library/sections') {
        return ok({
          MediaContainer: {
            Directory: [
              { key: '1', type: 'movie', title: 'Movies', hidden: 0 },
              { key: '2', type: 'show', title: 'TV Shows', hidden: 0 },
              { key: '3', type: 'artist', title: 'Music', hidden: 0 },
            ],
          },
        });
      }
      if (host === 'server.example.test' && path === '/library/sections/1/genre') {
        return ok({
          MediaContainer: {
            Directory: [
              { key: '33', title: 'Action' },
              { key: '18', title: 'Science Fiction' },
            ],
          },
        });
      }
      if (host === 'server.example.test' && path === '/library/sections/1/all' && url.searchParams.get('genre') === '18') {
        return ok({
          MediaContainer: {
            Metadata: [
              { ratingKey: '9494', guid: 'plex://movie/5d776cac47dd6e001f6ee059', type: 'movie', title: 'Dune', year: 2021, addedAt: 1755238573 },
            ],
          },
        });
      }
      if (host === 'server.example.test' && path === '/library/sections/1/all') {
        return ok({
          MediaContainer: {
            size: 1,
            Metadata: [
              { ratingKey: '9494', guid: 'plex://movie/5d776cac47dd6e001f6ee059', type: 'movie', title: 'Dune', addedAt: 1755238573 },
            ],
          },
        });
      }
      if (host === 'server.example.test' && path === '/library/sections/2/all') {
        return ok({
          MediaContainer: {
            size: 1,
            Metadata: [
              { ratingKey: '19934', guid: 'plex://show/5d9c086f2df347001e3b27b0', type: 'show', title: 'Arrested Development', addedAt: 1790000000 },
            ],
          },
        });
      }
      if (host === 'server.example.test' && path === '/hubs/search') {
        return ok({
          MediaContainer: {
            Hub: [
              {
                title: 'Movies',
                type: 'movie',
                Metadata: [
                  { ratingKey: '9494', guid: 'plex://movie/5d776cac47dd6e001f6ee059', type: 'movie', title: 'Dune', year: 2021 },
                ],
              },
            ],
          },
        });
      }
      if (host === 'server.example.test' && path === '/library/all') {
        if (url.searchParams.get('guid') === 'plex://movie/999999999999999999999999') {
          return ok({
            MediaContainer: {
              Metadata: [
                { ratingKey: '4242', guid: 'plex://movie/999999999999999999999999', type: 'movie', title: 'Newly Added', addedAt: 1799999999 },
              ],
            },
          });
        }
        return ok({ MediaContainer: { size: 0 } });
      }
      if (host === 'server.example.test' && path === '/library/metadata/9494/similar') {
        return ok({
          MediaContainer: {
            Metadata: [
              { ratingKey: '9500', guid: 'plex://movie/sim1', type: 'movie', title: 'Arrival', year: 2016 },
            ],
          },
        });
      }
      if (host === 'discover.example.test' && path === '/library/search') {
        return ok({
          MediaContainer: {
            SearchResults: [
              {
                id: 'external',
                SearchResult: [
                  { score: 0.93, Metadata: { ratingKey: '5d776cac47dd6e001f6ee059', guid: 'plex://movie/5d776cac47dd6e001f6ee059', type: 'movie', title: 'Dune', year: 2021 } },
                  { score: 0.77, Metadata: { ratingKey: '5eb8f22237ccbe0041723253', guid: 'plex://movie/5eb8f22237ccbe0041723253', type: 'movie', title: 'Dune: Part Two', year: 2024 } },
                ],
              },
            ],
          },
        });
      }
      if (host === 'discover.example.test' && path === '/hubs/sections/home') {
        return ok({
          MediaContainer: {
            Hub: [
              { title: 'New Trailers', type: 'clip', hubIdentifier: 'home.trailers', key: '/hubs/sections/home/trailers' },
              { title: 'Trending on Plex', type: 'mixed', hubIdentifier: 'home.trending-plex', key: '/hubs/sections/home/trending-plex' },
            ],
          },
        });
      }
      if (host === 'discover.example.test' && path === '/hubs/sections/home/trending-plex') {
        return ok({
          MediaContainer: {
            Metadata: [
              { ratingKey: '5d776cac47dd6e001f6ee059', guid: 'plex://movie/5d776cac47dd6e001f6ee059', type: 'movie', title: 'Dune', year: 2021 },
              { ratingKey: '5eb8f22237ccbe0041723253', guid: 'plex://movie/5eb8f22237ccbe0041723253', type: 'movie', title: 'Dune: Part Two', year: 2024 },
            ],
          },
        });
      }
      if (host === 'discover.example.test' && path === '/library/sections/watchlist/all') {
        return ok({
          MediaContainer: {
            Metadata: [
              { ratingKey: '5d776cac47dd6e001f6ee059', guid: 'plex://movie/5d776cac47dd6e001f6ee059', type: 'movie', title: 'Dune', year: 2021 },
              { ratingKey: '5eb8f22237ccbe0041723253', guid: 'plex://movie/5eb8f22237ccbe0041723253', type: 'movie', title: 'Dune: Part Two', year: 2024 },
            ],
          },
        });
      }
      if (host === 'discover.example.test' && (path === '/actions/addToWatchlist' || path === '/actions/removeFromWatchlist')) {
        expect(method).toBe('PUT');
        return ok({ MediaContainer: { size: 0 } });
      }
      if (host === 'discover.example.test' && path === '/library/metadata/5d776cac47dd6e001f6ee059/more-from-credits') {
        return ok({
          MediaContainer: {
            Metadata: [
              { ratingKey: '5d776cac47dd6e001f6ee059', guid: 'plex://movie/5d776cac47dd6e001f6ee059', type: 'movie', title: 'Dune', year: 2021 },
              { ratingKey: '5eb8f22237ccbe0041723253', guid: 'plex://movie/5eb8f22237ccbe0041723253', type: 'movie', title: 'Dune: Part Two', year: 2024 },
            ],
          },
        });
      }
      throw new Error(`Unhandled request: ${method} ${url.toString()}`);
    };

    const serverApi = new PlexServerApi({ deviceName: 'Test Web', fetchFn: fakeFetch });
    const discoverApi = new PlexDiscoverApi({
      deviceName: 'Test Web',
      discoverBaseUrl: 'https://discover.example.test',
      fetchFn: fakeFetch,
    });
    const repo = new CatalogRepository({
      serverApi,
      discoverApi,
      sessionProvider: async () => session,
      indexTtlMs: 60_000,
      clock: () => nowMs,
    });

    const sections = await repo.sections();
    expect(sections.map((s) => s.title)).toEqual(['Movies', 'TV Shows']);
    const genres = await repo.genres('1');
    expect(genres.map((g) => g.title)).toEqual(['Action', 'Science Fiction']);
    const sciFi = await repo.browse('1', '18');
    expect(sciFi).toHaveLength(1);
    expect(sciFi[0]?.onWatchlist).toBe(true);

    const rows = await repo.discoverRows();
    expect(rows).toHaveLength(1);
    expect(rows[0]?.title).toBe('Trending on Plex');
    expect(rows[0]?.items[0]?.availability).toEqual(inLibrary('9494'));
    expect(rows[0]?.items[1]?.availability).toEqual(NOT_IN_LIBRARY);
    expect(rows[0]?.items[1]?.onWatchlist).toBe(true);

    const searchItems = await repo.search('Dune');
    expect(searchItems).toHaveLength(2);
    expect(await repo.search('   ')).toEqual([]);

    const related = await repo.related(searchItems[0]!);
    expect(related.map((r) => r.title)).toEqual(['Dune: Part Two', 'Arrival']);
    expect(related[0]?.availability).toEqual(NOT_IN_LIBRARY);
    expect(related[1]?.availability).toEqual(inLibrary('9500'));

    const allWatchlist = await repo.watchlist();
    expect(allWatchlist).toHaveLength(2);
    expect(allWatchlist[0]?.libraryAddedAt).toBe(1755238573);
    expect(allWatchlist[1]?.libraryAddedAt).toBeNull();

    const ready = await repo.readyFromWatchlist();
    expect(ready.map((r) => r.title)).toEqual(['Dune']);
    const requested = await repo.requested();
    expect(requested.map((r) => r.title)).toEqual(['Dune: Part Two']);

    const countIndexCalls = () =>
      recordedRequests.filter(
        (r) =>
          r.url.hostname === 'server.example.test' &&
          (r.url.pathname === '/library/sections/1/all' || r.url.pathname === '/library/sections/2/all') &&
          !r.url.searchParams.has('genre'),
      ).length;
    expect(countIndexCalls()).toBe(2);

    expect(await repo.lookupAvailability(searchItems[0]!)).toEqual(inLibrary('9494'));
    const newlyAdded = discoverItem(
      '999999999999999999999999',
      'Newly Added',
      'plex://movie/999999999999999999999999',
    );
    expect(await repo.lookupAvailability(newlyAdded)).toEqual(inLibrary('4242'));
    expect(recordedRequests.filter((r) => r.url.pathname === '/library/all')).toHaveLength(1);
    expect(await repo.lookupAvailability(newlyAdded)).toEqual(inLibrary('4242'));
    expect(recordedRequests.filter((r) => r.url.pathname === '/library/all')).toHaveLength(1);

    const brandNew = discoverItem(
      'abcdef1234567890abcdef12',
      'New Film',
      'plex://movie/abcdef1234567890abcdef12',
    );
    await repo.addToWatchlist(brandNew);
    await repo.removeFromWatchlist(searchItems[0]!);

    nowMs += 61_000;
    await repo.readyFromWatchlist();
    expect(countIndexCalls()).toBe(4);
  });

  it('refuses non-relative hub keys to protect account token', async () => {
    const discoverApi = new PlexDiscoverApi({
      discoverBaseUrl: 'https://discover.example.test',
      fetchFn: async () => {
        throw new Error('Should not execute network call');
      },
    });

    await expect(
      discoverApi.fetchHubItems('token', 'client-1', 'https://evil.example/steal'),
    ).rejects.toThrow();
    await expect(
      discoverApi.fetchHubItems('token', 'client-1', '//evil.example/steal'),
    ).rejects.toThrow();
  });
});
