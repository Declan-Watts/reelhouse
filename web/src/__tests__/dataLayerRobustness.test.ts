import { describe, expect, it } from 'vitest';
import { AuthRecoveryCoordinator, type AuthSessionActions } from '../data/authRecoveryCoordinator';
import { CatalogRepository } from '../data/catalogRepository';
import { HomeSnapshotStore } from '../data/homeSnapshotStore';
import { classifyPlexError, fetchWithTimeout, PlexHttpError } from '../data/http';
import { StorageLibraryIndexCache } from '../data/libraryIndexCache';
import { PlexAuthApi } from '../data/plexAuthApi';
import { PlexDiscoverApi } from '../data/plexDiscoverApi';
import {
  inLibrary,
  parseMetadataContainer,
  type MediaItem,
  type PlexServer,
  type SelectedServer,
} from '../data/plexModels';
import { PlexServerApi, ROW_RECENTLY_ADDED } from '../data/plexServerApi';
import { selectContinueEpisode } from '../data/plexShow';
import { ServerConnectionManager } from '../data/serverConnectionManager';
import { ServerDiscovery } from '../data/serverDiscovery';

function createMemoryStorage(): Storage {
  const map = new Map<string, string>();
  return {
    get length() {
      return map.size;
    },
    clear() {
      map.clear();
    },
    getItem(key: string) {
      return map.get(key) ?? null;
    },
    key(index: number) {
      return Array.from(map.keys())[index] ?? null;
    },
    removeItem(key: string) {
      map.delete(key);
    },
    setItem(key: string, value: string) {
      map.set(key, value);
    },
  };
}

const server: SelectedServer = {
  id: 'srv-1',
  name: 'Home Plex',
  baseUrl: 'https://server.example.test:32400',
  accessToken: 'srv-token',
};

const session = {
  authToken: 'acct-token',
  server,
  clientId: 'client-1',
};

describe('Data layer speed and robustness (A3)', () => {
  it('enforces AbortController timeouts and external cancellation in fetchWithTimeout', async () => {
    const slowFetch: typeof fetch = (_input, init) =>
      new Promise((_resolve, reject) => {
        init?.signal?.addEventListener('abort', () => {
          reject(new DOMException('Aborted', 'AbortError'));
        });
      });

    await expect(
      fetchWithTimeout(slowFetch, 'https://example.test/slow', { method: 'GET' }, { timeoutMs: 25 }),
    ).rejects.toThrow(/timed out/i);

    const external = new AbortController();
    const pending = fetchWithTimeout(
      slowFetch,
      'https://example.test/cancel',
      { method: 'GET' },
      { timeoutMs: 5000, signal: external.signal },
    );
    external.abort();
    await expect(pending).rejects.toMatchObject({ name: 'AbortError' });
  });

  it('deduplicates Home fan-out with single-flight caches and paginates watchlist', async () => {
    const counts = new Map<string, number>();
    const bump = (path: string) => counts.set(path, (counts.get(path) ?? 0) + 1);

    const fakeFetch: typeof fetch = async (input) => {
      const url = new URL(String(input));
      bump(url.pathname);
      const ok = (body: unknown) =>
        new Response(JSON.stringify(body), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        });
      if (url.pathname === '/library/sections') {
        return ok({
          MediaContainer: {
            Directory: [
              { key: '1', type: 'movie', title: 'Movies', hidden: 0, contentChangedAt: 100, updatedAt: 10, scannedAt: 20 },
            ],
          },
        });
      }
      if (url.pathname === '/library/sections/1/genre') {
        return ok({ MediaContainer: { Directory: [{ key: '10', title: 'Action' }] } });
      }
      if (url.pathname === '/library/sections/1/all') {
        expect(url.searchParams.get('excludeElements')).toBeTruthy();
        expect(url.searchParams.get('excludeFields')).toBeTruthy();
        return ok({
          MediaContainer: {
            Metadata: [{ ratingKey: '101', guid: 'plex://movie/aaa', addedAt: 1700000000 }],
          },
        });
      }
      if (url.pathname === '/library/sections/watchlist/all') {
        const start = Number(url.searchParams.get('X-Plex-Container-Start') ?? '0');
        if (start === 0) {
          return ok({
            MediaContainer: {
              size: 1,
              totalSize: 2,
              Metadata: [{ ratingKey: 'aaa', guid: 'plex://movie/aaa', type: 'movie', title: 'Dune' }],
            },
          });
        }
        return ok({
          MediaContainer: {
            size: 1,
            totalSize: 2,
            Metadata: [{ ratingKey: 'bbb', guid: 'plex://movie/bbb', type: 'movie', title: 'Arrival' }],
          },
        });
      }
      if (url.pathname === '/hubs/sections/home') {
        return ok({
          MediaContainer: {
            Hub: [{ title: 'Trending on Plex', hubIdentifier: 'home.trending-plex', key: '/hubs/sections/home/trending-plex' }],
          },
        });
      }
      if (url.pathname === '/hubs/sections/home/trending-plex') {
        return ok({
          MediaContainer: {
            Metadata: [{ ratingKey: 'aaa', guid: 'plex://movie/aaa', type: 'movie', title: 'Dune' }],
          },
        });
      }
      throw new Error(`Unexpected ${url.toString()}`);
    };

    const repo = new CatalogRepository({
      serverApi: new PlexServerApi({ fetchFn: fakeFetch }),
      discoverApi: new PlexDiscoverApi({ fetchFn: fakeFetch, discoverBaseUrl: 'https://discover.example.test' }),
      sessionProvider: async () => session,
    });

    const [wl, , , , ] = await Promise.all([
      repo.watchlist(),
      repo.discoverRows(),
      repo.sections(),
      repo.genres('1'),
      repo.genres('1'),
    ]);
    expect(wl.map((i) => i.title)).toEqual(['Dune', 'Arrival']);
    expect(await repo.isOnWatchlist('bbb')).toBe(true);
    expect(await repo.isOnWatchlist('zzz')).toBe(false);
    expect((await repo.trending()).map((i) => i.title)).toEqual(['Dune']);

    expect(counts.get('/library/sections')).toBe(1);
    expect(counts.get('/library/sections/1/genre')).toBe(1);
    expect(counts.get('/library/sections/watchlist/all')).toBe(2);
    expect(counts.get('/hubs/sections/home/trending-plex')).toBe(1);
  });

  it('persists library index across launches and refreshes only sections whose changeStamp moved', async () => {
    const storage = createMemoryStorage();
    const indexCache = new StorageLibraryIndexCache(() => storage);
    let stamp1 = 1000;
    let stamp2 = 2000;
    let nowMs = 10_000;
    const allCalls = new Map<string, number>();

    const fakeFetch: typeof fetch = async (input) => {
      const url = new URL(String(input));
      const ok = (body: unknown) => new Response(JSON.stringify(body), { status: 200 });
      if (url.pathname === '/library/sections') {
        return ok({
          MediaContainer: {
            Directory: [
              { key: '1', type: 'movie', title: 'Movies', hidden: 0, contentChangedAt: stamp1 },
              { key: '2', type: 'show', title: 'Shows', hidden: 0, contentChangedAt: stamp2 },
            ],
          },
        });
      }
      if (url.pathname === '/library/sections/1/all') {
        allCalls.set('1', (allCalls.get('1') ?? 0) + 1);
        return ok({ MediaContainer: { Metadata: [{ ratingKey: '11', guid: 'plex://movie/m1', addedAt: 100 }] } });
      }
      if (url.pathname === '/library/sections/2/all') {
        allCalls.set('2', (allCalls.get('2') ?? 0) + 1);
        return ok({ MediaContainer: { Metadata: [{ ratingKey: '22', guid: 'plex://show/s1', addedAt: 200 }] } });
      }
      if (url.pathname === '/library/sections/watchlist/all') {
        return ok({
          MediaContainer: {
            size: 1,
            totalSize: 1,
            Metadata: [{ ratingKey: 'm1', guid: 'plex://movie/m1', type: 'movie', title: 'Movie 1' }],
          },
        });
      }
      throw new Error(`Unexpected ${url.toString()}`);
    };

    const makeRepo = () =>
      new CatalogRepository({
        serverApi: new PlexServerApi({ fetchFn: fakeFetch }),
        discoverApi: new PlexDiscoverApi({ fetchFn: fakeFetch, discoverBaseUrl: 'https://discover.example.test' }),
        sessionProvider: async () => session,
        indexTtlMs: 60_000,
        clock: () => nowMs,
        indexCache,
      });

    const repo1 = makeRepo();
    expect(await repo1.readyFromWatchlist()).toHaveLength(1);
    expect(allCalls.get('1')).toBe(1);
    expect(allCalls.get('2')).toBe(1);

    // Cold start with persisted index and unchanged stamps -> 0 /all calls
    nowMs += 120_000;
    const repo2 = makeRepo();
    expect(await repo2.readyFromWatchlist()).toHaveLength(1);
    expect(allCalls.get('1')).toBe(1);
    expect(allCalls.get('2')).toBe(1);

    // Section 2 stamp moves -> only section 2 refetches
    stamp2 = 2001;
    nowMs += 120_000;
    expect(await repo2.readyFromWatchlist()).toHaveLength(1);
    expect(allCalls.get('1')).toBe(1);
    expect(allCalls.get('2')).toBe(2);
  });

  it('saves, trims, loads, and clears HomeSnapshotStore', () => {
    const storage = createMemoryStorage();
    const store = new HomeSnapshotStore(() => storage);
    const items: MediaItem[] = Array.from({ length: 25 }, (_, i) => ({
      ratingKey: String(i + 1),
      type: 'movie',
      title: `Movie ${i + 1}`,
      showTitle: null,
      summary: '',
      year: 2025,
      contentRating: 'PG',
      seasonNumber: null,
      episodeNumber: null,
      durationMs: 6_000_000,
      viewOffsetMs: 0,
      artPath: `/art/${i + 1}`,
      landscapePath: `/art/${i + 1}`,
      posterPath: `/thumb/${i + 1}`,
      grandparentRatingKey: null,
      guid: null,
      availability: inLibrary(String(i + 1)),
      onWatchlist: false,
      grandparentGuid: null,
      genres: [],
      libraryAddedAt: null,
      originallyAvailableAt: null,
    }));

    store.save({
      serverId: 'srv-1',
      savedAtMs: 1234,
      libraryRows: [{ id: 'recently_added', title: 'Recently Added', cardStyle: 'POSTER_2_3', items }],
      watchlist: [],
      discoverRows: [],
      becauseYouWatchedTitle: null,
      relatedItems: [],
      genres: [{ sectionId: '1', genreId: '10', title: 'Action' }],
    });

    const loaded = store.load('srv-1');
    expect(loaded?.libraryRows[0]?.items).toHaveLength(20);
    expect(loaded?.genres[0]?.title).toBe('Action');
    store.clear('srv-1');
    expect(store.load('srv-1')).toBeNull();
  });

  it('uses /allLeaves, parses OnDeck object, filters Recently Added to video, and fixes selectContinueEpisode', async () => {
    const paths: string[] = [];
    const fakeFetch: typeof fetch = async (input) => {
      const url = new URL(String(input));
      paths.push(url.pathname);
      const ok = (body: unknown) => new Response(JSON.stringify(body), { status: 200 });
      if (url.pathname === '/hubs/continueWatching') {
        return ok({ MediaContainer: { Metadata: [{ ratingKey: '1', type: 'movie', title: 'Dune' }] } });
      }
      if (url.pathname === '/library/recentlyAdded') {
        return ok({
          MediaContainer: {
            Metadata: [
              { ratingKey: '10', type: 'movie', title: 'Dune' },
              { ratingKey: '11', type: 'album', title: 'Soundtrack' },
              { ratingKey: '12', type: 'photo', title: 'Vacation' },
              { ratingKey: '13', type: 'season', title: 'Season 1', parentTitle: 'Severance' },
            ],
          },
        });
      }
      if (url.pathname === '/library/metadata/100') {
        expect(url.searchParams.get('includeOnDeck')).toBe('1');
        return ok({
          MediaContainer: {
            Metadata: [
              {
                ratingKey: '100',
                type: 'show',
                title: 'Test Show',
                OnDeck: {
                  Metadata: {
                    ratingKey: '205',
                    type: 'episode',
                    title: 'Ep 5',
                    parentIndex: 2,
                    index: 1,
                    parentRatingKey: '120',
                  },
                },
              },
            ],
          },
        });
      }
      if (url.pathname === '/library/metadata/100/children') {
        return ok({
          MediaContainer: {
            Metadata: [
              { ratingKey: '110', type: 'season', title: 'Season 1', index: 1 },
              { ratingKey: '120', type: 'season', title: 'Season 2', index: 2 },
            ],
          },
        });
      }
      if (url.pathname === '/library/metadata/100/allLeaves') {
        return ok({
          MediaContainer: {
            Metadata: [
              { ratingKey: '201', type: 'episode', title: 'S1E1', parentRatingKey: '110', parentIndex: 1, index: 1, viewCount: 1 },
              { ratingKey: '205', type: 'episode', title: 'S2E1', parentRatingKey: '120', parentIndex: 2, index: 1 },
            ],
          },
        });
      }
      throw new Error(`Unexpected ${url.toString()}`);
    };

    const api = new PlexServerApi({ fetchFn: fakeFetch });
    const homeRows = await api.fetchHomeRows(server, 'c1');
    const recent = homeRows.find((r) => r.id === ROW_RECENTLY_ADDED);
    expect(recent?.items.map((i) => i.ratingKey)).toEqual(['10', '13']);
    expect(paths).not.toContain('/library/onDeck');

    const detail = await api.fetchDetail(server, 'c1', '100');
    expect(detail.seasons).toHaveLength(2);
    expect(detail.onDeckEpisode?.ratingKey).toBe('205');
    expect(paths).not.toContain('/library/metadata/110/children');
    expect(paths).not.toContain('/library/metadata/120/children');

    // selectContinueEpisode skips Specials (S0) and old skipped episodes
    const episodes = parseMetadataContainer(
      JSON.stringify({
        MediaContainer: {
          Metadata: [
            { ratingKey: 's0e1', type: 'episode', title: 'Special', parentIndex: 0, index: 1 },
            { ratingKey: 's1e1', type: 'episode', title: 'Pilot', parentIndex: 1, index: 1, viewCount: 1 },
            { ratingKey: 's1e2', type: 'episode', title: 'Skipped', parentIndex: 1, index: 2 },
            { ratingKey: 's1e3', type: 'episode', title: 'Watched Later', parentIndex: 1, index: 3, viewCount: 1 },
            { ratingKey: 's1e4', type: 'episode', title: 'Next Up', parentIndex: 1, index: 4 },
          ],
        },
      }),
    );
    expect(selectContinueEpisode(episodes)?.episode.ratingKey).toBe('s1e4');
    expect(selectContinueEpisode(episodes.map((e) => ({ ...e, viewCount: undefined })))?.episode.ratingKey).toBe('s1e1');
    expect(selectContinueEpisode(episodes, episodes[2])?.episode.ratingKey).toBe('s1e2');
  });

  it('probes connections concurrently with a local-first grace window and relay fallback', async () => {
    const localUri = 'https://local.example.test:32400';
    const remoteUri = 'https://remote.example.test:32400';
    const relayUri = 'https://relay.example.test:443';
    const plexServer: PlexServer = {
      id: 'srv-1',
      name: 'Home Plex',
      accessToken: 'tok',
      owned: true,
      connections: [
        { protocol: 'https', address: '10.0.0.2', port: 32400, uri: localUri, local: true, relay: false, ipv6: false },
        { protocol: 'https', address: '1.2.3.4', port: 32400, uri: remoteUri, local: false, relay: false, ipv6: false },
        { protocol: 'https', address: '5.6.7.8', port: 443, uri: relayUri, local: false, relay: true, ipv6: false },
      ],
    };

    // Case 1: remote fast, local arrives within grace window -> local wins
    const discovery1 = new ServerDiscovery({
      localGraceWindowMs: 200,
      probeTimeoutMs: 1000,
      fetchFn: async (input) => {
        const url = new URL(String(input));
        if (url.hostname === 'local.example.test') {
          await new Promise((r) => setTimeout(r, 30));
          return new Response('{}', { status: 200 });
        }
        return new Response('{}', { status: 200 });
      },
    });
    const picked1 = await discovery1.resolveConnection(plexServer, 'c1', { httpsOnly: true });
    expect(picked1?.baseUrl).toBe(localUri);
    expect(picked1?.connectionKind).toBe('local');

    // Case 2: local hangs, remote fast -> remote wins after grace window
    const discovery2 = new ServerDiscovery({
      localGraceWindowMs: 50,
      probeTimeoutMs: 1000,
      fetchFn: async (input, init) => {
        const url = new URL(String(input));
        if (url.hostname === 'local.example.test') {
          return new Promise((_resolve, reject) => {
            init?.signal?.addEventListener('abort', () => reject(new DOMException('Aborted', 'AbortError')));
          });
        }
        return new Response('{}', { status: 200 });
      },
    });
    const picked2 = await discovery2.resolveConnection(plexServer, 'c1', { httpsOnly: true });
    expect(picked2?.baseUrl).toBe(remoteUri);
    expect(picked2?.connectionKind).toBe('remote');

    // Case 3: only relay succeeds -> relay wins when allowRelay=true, null when allowRelay=false
    const discovery3 = new ServerDiscovery({
      localGraceWindowMs: 30,
      probeTimeoutMs: 500,
      fetchFn: async (input) => {
        const url = new URL(String(input));
        if (url.hostname === 'relay.example.test') return new Response('{}', { status: 200 });
        throw new TypeError('Failed to fetch');
      },
    });
    const picked3 = await discovery3.resolveConnection(plexServer, 'c1', { httpsOnly: true, allowRelay: true });
    expect(picked3?.baseUrl).toBe(relayUri);
    expect(picked3?.connectionKind).toBe('relay');
    expect(
      await discovery3.resolveConnection(plexServer, 'c1', { httpsOnly: true, allowRelay: false }),
    ).toBeNull();
  });

  it('handles 401 account expiry vs shared server token rotation/revocation and relay re-probe', async () => {
    expect(classifyPlexError(new TypeError('offline'), false)).toBe('OFFLINE');
    expect(
      classifyPlexError(new PlexHttpError({ status: 401, target: 'discover', message: 'unauth' }), true),
    ).toBe('AUTH_EXPIRED');
    expect(
      classifyPlexError(new PlexHttpError({ status: 401, target: 'server', message: 'unauth' }), true),
    ).toBe('SERVER_ACCESS_REVOKED');

    let storedToken: string | null = 'acct-token';
    let storedServer: SelectedServer | null = {
      ...server,
      baseUrl: 'https://stale.example.test:32400',
      connectionKind: 'relay',
      resolvedAtMs: 0,
    };
    let cachesCleared = 0;

    const sessionActions: AuthSessionActions = {
      getAuthToken: () => storedToken,
      getSelectedServer: () => storedServer,
      saveSelectedServer: (s) => {
        storedServer = s;
      },
      clearSelectedServer: () => {
        storedServer = null;
      },
      signOut: () => {
        storedToken = null;
        storedServer = null;
      },
    };

    let resourcesBody: unknown = [
      {
        name: 'Home Plex',
        provides: 'server',
        clientIdentifier: 'srv-1',
        accessToken: 'rotated-token',
        owned: false,
        connections: [{ protocol: 'https', uri: 'https://fresh.example.test:32400', local: false, relay: false }],
      },
    ];
    let userStatus = 200;

    const fakeFetch: typeof fetch = async (input, init) => {
      const url = new URL(String(input));
      const headers = new Headers(init?.headers);
      if (url.hostname === 'plex.tv' && url.pathname === '/api/v2/user') {
        return new Response('{}', { status: userStatus });
      }
      if (url.hostname === 'plex.tv' && url.pathname === '/api/v2/resources') {
        return new Response(JSON.stringify(resourcesBody), { status: 200 });
      }
      if (url.hostname === 'fresh.example.test' && url.pathname === '/identity') {
        return new Response('{}', { status: 200 });
      }
      if (url.hostname === 'stale.example.test' && url.pathname === '/library/sections') {
        if (headers.get('X-Plex-Token') === 'srv-token') {
          return new Response('{}', { status: 401 });
        }
        return new Response(
          JSON.stringify({ MediaContainer: { Directory: [{ key: '1', type: 'movie', title: 'Movies' }] } }),
          { status: 200 },
        );
      }
      throw new Error(`Unexpected ${url.toString()}`);
    };

    const authApi = new PlexAuthApi({ fetchFn: fakeFetch });
    const discovery = new ServerDiscovery({ fetchFn: fakeFetch, localGraceWindowMs: 30 });
    const recovery = new AuthRecoveryCoordinator({
      authApi,
      sessionActions,
      onInvalidateCaches: () => {
        cachesCleared += 1;
      },
    });
    const manager = new ServerConnectionManager({
      authApi,
      discovery,
      sessionActions,
      authRecovery: recovery,
      clock: () => 100 * 60 * 1000,
    });
    const serverApi = new PlexServerApi({
      fetchFn: fakeFetch,
      connectionManager: manager,
      authRecovery: recovery,
    });

    // 1. Server 401 rotates token and retries transparently
    const sections = await serverApi.fetchSections(storedServer, 'c1');
    expect(sections).toHaveLength(1);
    expect(storedServer.accessToken).toBe('rotated-token');

    // 2. Relay reprobe upgrades off relay to direct URL
    const upgraded = await manager.reprobeIfRelay(storedServer, 'c1');
    expect(upgraded?.baseUrl).toBe('https://fresh.example.test:32400');
    expect(upgraded?.connectionKind).toBe('remote');

    // 3. Transient Discover 401 when /api/v2/user returns 200 does NOT sign out
    expect(await recovery.handleAccountUnauthorized('c1', 'acct-token')).toBe(false);
    expect(storedToken).toBe('acct-token');

    // 4. Shared server revoked -> clears selectedServer and sets notice
    resourcesBody = [];
    expect(await recovery.handleServerUnauthorized(storedServer, 'c1')).toBeNull();
    expect(storedServer).toBeNull();
    expect(recovery.consumeAuthNotice()).toContain('no longer available');

    // 5. Real account 401 -> signs out, clears caches, sets notice
    userStatus = 401;
    expect(await recovery.handleAccountUnauthorized('c1', 'acct-token')).toBe(true);
    expect(storedToken).toBeNull();
    expect(cachesCleared).toBeGreaterThanOrEqual(2);
    expect(recovery.consumeAuthNotice()).toContain('expired');
  });
});
