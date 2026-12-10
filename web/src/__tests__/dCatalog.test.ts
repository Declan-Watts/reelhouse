import { afterEach, expect, it, vi } from 'vitest';
import { CatalogRepository } from '../data/catalogRepository';
import { PlexDiscoverApi } from '../data/plexDiscoverApi';
import { PlexServerApi } from '../data/plexServerApi';
import { metadataToMediaItem, NOT_IN_LIBRARY, parseMetadataDto } from '../data/plexModels';
import { MutationQueue, applyMutationOverlay } from '../data/mutationQueue';
import { SessionStore } from '../data/sessionStore';
import { rankSearchResults } from '../data/stagedSearch';

const server = { id: 'one', name: 'Test', baseUrl: 'https://server.example.test', accessToken: 'fake-server' };
const session = { authToken: 'fake-account', server, clientId: 'client' };
const item = (key: string, title: string) => ({
  ratingKey: key, title, type: 'movie', guid: `plex://movie/${key}`,
});
const cloud = (key: string, title: string) => metadataToMediaItem(parseMetadataDto(item(key, title))!, NOT_IN_LIBRARY);
const body = (fields: object) => Response.json({ MediaContainer: fields });

function services(fetchFn: typeof fetch, sessionProvider = async () => session) {
  const serverApi = new PlexServerApi({ fetchFn });
  const discoverApi = new PlexDiscoverApi({ fetchFn, discoverBaseUrl: 'https://discover.example.test' });
  return { serverApi, discoverApi, catalog: new CatalogRepository({ serverApi, discoverApi, sessionProvider }) };
}

function deferred<T>() {
  let resolve!: (value: T) => void;
  const promise = new Promise<T>((done) => { resolve = done; });
  return { promise, resolve };
}

afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

it('uses header paging and filtered character offsets, deduplicates append and preserves collection order', async () => {
  const { catalog } = services(async (input, init) => {
    const url = new URL(String(input));
    switch (url.pathname) {
      case '/library/sections/1/all': {
        const headers = new Headers(init?.headers);
        expect(headers.get('X-Plex-Container-Start')).toBe('3');
        expect(headers.get('X-Plex-Container-Size')).toBe('2');
        expect(url.searchParams.get('X-Plex-Container-Start')).toBeNull();
        expect(url.searchParams.get('genre')).toBe('2,7');
        expect(url.searchParams.get('unwatched')).toBe('1');
        expect(url.searchParams.get('sort')).toBe('titleSort');
        return body({ offset: 3, totalSize: 11, Metadata: [item('old', 'Old'), item('new', 'New')] });
      }
      case '/library/sections/1/firstCharacter':
        expect(Object.fromEntries(url.searchParams)).toEqual({ sort: 'titleSort', genre: '2,7', unwatched: '1' });
        return body({ Directory: [{ title: '#', size: 3 }, { title: 'A', size: 8 }] });
      case '/library/collections/8/children':
        expect([...url.searchParams]).toEqual([]);
        return body({ offset: 0, totalSize: 2, Metadata: [item('1', 'Z'), item('2', 'A')] });
      case '/library/sections/1/genre':
        return body({ Directory: [{ key: '2', title: 'Sci-Fi' }, { key: '7', title: 'Science Fiction' }] });
      default: throw new Error(url.pathname);
    }
  });
  const query = { unwatched: true, genreIds: ['2', '7'] };
  const page = await catalog.fetchLibraryPage('1', query, 3, 2, undefined, new Set(['old']));
  expect(page.items.map((entry) => entry.ratingKey)).toEqual(['new']);
  expect(page).toMatchObject({ totalSize: 11, nextOffset: 5 });
  const repeated = await catalog.fetchLibraryPage('1', query, 3, 2, undefined, new Set(['old', 'new']));
  expect(repeated).toMatchObject({ items: [], nextOffset: null });
  expect(await catalog.fetchFirstCharacters('1', query)).toEqual([
    { label: '#', count: 3, offset: 0 }, { label: 'A', count: 8, offset: 3 },
  ]);
  expect((await catalog.fetchCollectionPage('8')).items.map(({ title }) => title)).toEqual(['Z', 'A']);
  expect(await catalog.genreGroups('1')).toEqual([{ label: 'Science Fiction', slug: 'science-fiction', tagIds: ['2', '7'] }]);
});

it('normalizes episode and season entries and fetches the show header independently', async () => {
  const calls: string[] = [];
  const episode = { ratingKey: 'e', type: 'episode', title: 'Pilot', parentRatingKey: 's', grandparentRatingKey: 'show' };
  const season = { ratingKey: 's', type: 'season', title: 'Season', index: 1, parentRatingKey: 'show' };
  const { serverApi } = services(async (input) => {
    const url = new URL(String(input));
    calls.push(url.pathname + url.search);
    const route = url.pathname.split('/').at(-1);
    if (route === 'e' || route === 'allLeaves') return body({ Metadata: [episode] });
    if (route === 's' || route === 'children') return body({ Metadata: [season] });
    return body({ Metadata: [{ ratingKey: 'show', type: 'show', title: 'Test', OnDeck: { Metadata: episode },
      Image: [{ type: 'clearLogo', url: '/image/logo' }] }] });
  });
  expect(await serverApi.resolveEntry(server, 'client', 'e')).toEqual({ key: 'show', seasonKey: 's', episodeKey: 'e' });
  expect(await serverApi.resolveEntry(server, 'client', 's')).toEqual({ key: 'show', seasonKey: 's' });
  calls.length = 0;
  const header = await serverApi.fetchShowHeader(server, 'client', 'show');
  expect(header.onDeckEpisode).toMatchObject({ ratingKey: 'e', clearLogoPath: '/image/logo' });
  expect(calls).toEqual(['/library/metadata/show?includeOnDeck=1']);
  const [loaded] = await serverApi.fetchShowEpisodes(server, 'client', 'show');
  expect(loaded?.episodes[0]).toMatchObject({ ratingKey: 'e', parentIndex: 1 });
  expect(calls.slice(1).sort()).toEqual(['/library/metadata/show/allLeaves', '/library/metadata/show/children']);
});

it('publishes server hits before catalog and drops superseded search generations', async () => {
  const slowCatalog = deferred<Response>();
  const oldCatalogStarted = deferred<void>();
  const { catalog } = services(async (input, init) => {
    const url = new URL(String(input));
    const query = url.searchParams.get('query');
    if (url.pathname === '/hubs/search') {
      expect(url.searchParams.get('limit')).toBe('30');
      return body({ Hub: [{ type: 'movie', Metadata: query === 'Top Gun' ? [
        item('gear', 'Top Gear'), item('gun', 'Top Gun Maverick'), item('unrelated', 'Something Else'),
      ] : [] }] });
    }
    if (url.pathname === '/library/search') {
      if (query === 'Top Gun') {
        oldCatalogStarted.resolve();
        init?.signal?.addEventListener('abort', () => slowCatalog.resolve(body({ Metadata: [] })), { once: true });
        return slowCatalog.promise;
      }
      return body({ SearchResults: [] });
    }
    return body({ Directory: [] });
  });
  const first = catalog.searchStaged('Top Gun');
  const initial = await first.next();
  expect(initial.value).toMatchObject({ server: { kind: 'pending' }, catalog: { kind: 'pending' } });
  const local = await first.next();
  expect(local.value).toMatchObject({
    server: { kind: 'loaded', items: [{ title: 'Top Gun Maverick' }, { title: 'Top Gear' }] }, catalog: { kind: 'pending' },
  });
  await oldCatalogStarted.promise;
  const waiting = first.next();
  const next = catalog.searchStaged('zzzzqq');
  await next.next();
  expect((await waiting).done).toBe(true);
  const stages = [];
  for await (const stage of next) stages.push(stage);
  expect(stages.at(-1)).toMatchObject({ generation: 2, server: { items: [] }, catalog: { items: [] } });
  expect(rankSearchResults('Top Gun', Array.from({ length: 35 }, (_, i) => cloud(String(i), `Top Gun ${i}`)))).toHaveLength(30);
});

it('distinguishes failed and stale section indexes, then rechecks with the current stamp', async () => {
  let stamp = 1;
  let mode: 'partial' | 'failed' | 'complete' = 'partial';
  const { catalog } = services(async (input) => {
    const path = new URL(String(input)).pathname;
    if (path === '/library/sections') return body({
      Directory: [{ key: '1', title: 'Movies', type: 'movie', contentChangedAt: stamp }],
    });
    if (mode === 'failed') return new Response('', { status: 500 });
    return body({ size: 1, totalSize: mode === 'partial' ? 2 : 1, Metadata: [item('available', 'Available')] });
  });
  expect(await catalog.availability(cloud('absent', 'Absent'))).toEqual({ kind: 'unknown' });
  expect(await catalog.availability(cloud('available', 'Available'))).toEqual({ kind: 'available', key: 'available' });
  mode = 'complete';
  expect(await catalog.availability(cloud('absent', 'Absent'), true)).toEqual({ kind: 'missing' });
  stamp += 1;
  mode = 'failed';
  expect(await catalog.availability(cloud('absent', 'Absent'), true)).toEqual({ kind: 'unknown' });
  expect(await catalog.availability(cloud('available', 'Available'))).toEqual({ kind: 'unknown' });
});

it('merges a stale watchlist fetch under a successful toggle and keeps timestamp-less provider order', async () => {
  const started = deferred<void>();
  const oldList = deferred<Response>();
  const { catalog } = services(async (input, init) => {
    const path = new URL(String(input)).pathname;
    if (path === '/library/sections/watchlist/all') {
      started.resolve();
      return oldList.promise;
    }
    expect(init?.method).toBe('PUT');
    expect(path).toBe('/actions/addToWatchlist');
    return new Response(null, { status: 204 });
  });
  const refresh = catalog.watchlistStore.refresh();
  await started.promise;
  const versions: number[] = [];
  catalog.watchlistStore.subscribe((state) => versions.push(state.version));
  await catalog.watchlistStore.add(cloud('new', 'New'));
  oldList.resolve(body({ size: 2, totalSize: 2, Metadata: [item('z', 'Z'), item('a', 'A')] }));
  expect((await refresh).items.map(({ ratingKey }) => ratingKey)).toEqual(['new', 'z', 'a']);
  expect(await catalog.membership('new')).toBe('member');
  expect(await catalog.membership('unknown')).toBe('notMember');
  expect(versions.length).toBe(2);
  expect(versions[1]).toBeGreaterThan(versions[0]!);
});

it('delays writes, overlays until commit, rolls back on failure and drops pending work on scope change', async () => {
  vi.useFakeTimers();
  const writes: string[] = [];
  let fail = true;
  let active = session;
  let writeGate: Promise<void> | undefined;
  const queue = new MutationQueue(async () => active, async (_session, change) => {
    if (change.kind === 'watched') writes.push(change.key);
    if (fail) throw new Error('Rejected');
    await writeGate;
  });
  const action = { kind: 'watched', key: 'one', watched: true } as const;
  await queue.enqueue(action);
  expect(applyMutationOverlay([cloud('one', 'One')], queue.getState())[0]?.viewCount).toBe(1);
  await vi.advanceTimersByTimeAsync(4999);
  expect(writes).toEqual([]);
  expect(queue.undo()).toBe(true);
  await vi.advanceTimersByTimeAsync(1);
  expect(writes).toEqual([]);
  await queue.enqueue(action);
  await queue.enqueue({ ...action, key: 'two' });
  await vi.advanceTimersByTimeAsync(0);
  expect(writes).toEqual(['one']);
  expect(queue.getState().failure?.action).toEqual(action);
  expect(queue.getState().committed).toBeNull();
  fail = false;
  expect(queue.retry()).toBe(true);
  expect(queue.cancelWatched('two')).toBe(true);
  await vi.advanceTimersByTimeAsync(0);
  expect(writes).toEqual(['one', 'one']);
  expect(queue.getState().committed).toEqual({ action, sequence: 1, serverId: server.id, scopeGeneration: 0 });
  await queue.enqueue(action);
  active = { ...session, server: { ...server, id: 'two' } };
  await vi.advanceTimersByTimeAsync(5000);
  expect(writes).toEqual(['one', 'one']);

  const gate = deferred<void>();
  writeGate = gate.promise;
  await queue.enqueue(action);
  await vi.advanceTimersByTimeAsync(5000);
  expect(queue.getState().inFlight).toEqual([action]);
  queue.reset();
  gate.resolve();
  await vi.advanceTimersByTimeAsync(0);
  expect(queue.getState().committed).toBeNull();

  await queue.enqueue(action);
  await vi.advanceTimersByTimeAsync(5000);
  expect(queue.getState().committed).toEqual({ action, sequence: 2, serverId: active.server.id, scopeGeneration: 1 });
});

it('persists reactive device settings and keeps history scoped while clearing the browse anchor', () => {
  const values = new Map<string, string>();
  vi.stubGlobal('window', { localStorage: {
    getItem: (key: string) => values.get(key) ?? null,
    setItem: (key: string, value: string) => values.set(key, value),
    removeItem: (key: string) => values.delete(key),
  } });
  const store = new SessionStore();
  store.saveAuthToken('fake');
  store.saveSelectedServer(server);
  const listener = vi.fn();
  store.subscribePreferences(listener);
  store.setAutoplayNext(false);
  store.setReduceMotion('on');
  for (let i = 0; i < 9; i++) store.recordRecentSearch(`Query ${i}`);
  store.recordRecentSearch('query 5');
  store.saveBrowseState({ sectionId: '1', view: 'genre', sort: 'titleSort', offset: 120, focusedKey: 'anchor' });
  expect(new SessionStore().getPreferences()).toMatchObject({ autoplayNext: false, reduceMotion: 'on',
    recentSearches: ['query 5', 'Query 8', 'Query 7', 'Query 6', 'Query 4', 'Query 3', 'Query 2', 'Query 1'],
    browseState: { offset: 0, view: 'genre' },
  });
  expect(store.getPreferences().browseState?.focusedKey).toBeUndefined();
  expect(listener).toHaveBeenCalled();
  store.saveSelectedServer({ ...server, id: 'two' });
  expect(store.getPreferences()).toMatchObject({ browseState: null, recentSearches: [] });
  store.saveSelectedServer(server);
  expect(store.getPreferences().recentSearches[0]).toBe('query 5');
  store.clearRecentSearches();
  expect(store.getPreferences().recentSearches).toEqual([]);
});

it('sends Continue Watching removal once and writes only loaded episode keys for a bulk mark', async () => {
  const writes: Array<[string | undefined, string, string | null]> = [];
  const { serverApi, catalog } = services(async (input, init) => {
    const url = new URL(String(input));
    writes.push([init?.method, url.pathname, url.searchParams.get('ratingKey') ?? url.searchParams.get('key')]);
    return new Response(null, { status: 204 });
  });
  await serverApi.removeFromContinueWatching(server, 'client', 'episode');
  const episode = (ratingKey: string) => parseMetadataDto({ ratingKey, type: 'episode' })!;
  const progress = vi.fn();
  await catalog.markEpisodes([episode('e1'), episode('e2'), episode('e1')], true, progress);
  expect(writes).toEqual([
    ['PUT', '/actions/removeFromContinueWatching', 'episode'],
    ['GET', '/:/scrobble', 'e1'],
    ['GET', '/:/scrobble', 'e2'],
  ]);
  expect(progress.mock.calls).toEqual([[0, 2], [1, 2], [2, 2]]);
});

it('uses supplied saved timestamps and leaves missing timestamps in provider order', async () => {
  const { discoverApi } = services(async () => body({
    size: 4, totalSize: 4, Metadata: [
      item('empty1', 'First fallback'),
      { ...item('old', 'Old'), watchlistedAt: 100 },
      item('empty2', 'Second fallback'),
      { ...item('recent', 'Recent'), UserState: { watchlistedAt: 300 } },
    ],
  }));
  const result = await discoverApi.fetchWatchlist(session.authToken, session.clientId);
  expect(result.map(({ ratingKey }) => ratingKey)).toEqual(['recent', 'old', 'empty1', 'empty2']);
});
