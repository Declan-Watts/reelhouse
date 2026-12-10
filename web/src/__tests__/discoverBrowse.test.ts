import { describe, expect, it, vi } from 'vitest';
import { emptyIndexView, enrichIndexedItem } from '../data/catalogRepository';
import { discoverShelfItems, mergeBrowseGenres, withBrowseAvailability } from '../ui/browse/discoverBrowse';
import {
  DISCOVER_GENRE_SHELVES,
  type DiscoverGenreShelf,
  parseDiscoverGenres,
  parseDiscoverGenreShelf,
  PlexDiscoverApi,
} from '../data/plexDiscoverApi';
import { itemOpenRoute } from '../data/plexModels';
import { barStateFromSearchParams, barStateToSearchParams } from '../ui/browse/browseState';

const directory = JSON.stringify({ MediaContainer: { Directory: [
  { key: '/library/categories/action', title: 'Action' },
  { key: '/library/categories/action', title: 'Duplicate' },
  { key: '/library/categories/sci-fi-and-fantasy', title: 'Sci-Fi & Fantasy' },
  { key: '/library/categories/anime', title: 'Anime' },
  { key: 'https://example.com/library/categories/drama', title: 'Drama' },
] } });
const shelf = JSON.stringify({ MediaContainer: { title: 'Trending in Action', Metadata: [
  { ratingKey: 'abc', guid: 'plex://movie/abc', type: 'movie', title: 'Movie' },
  { ratingKey: '456', guid: 'plex://show/456', type: 'show', title: 'Show' },
  { ratingKey: 'duplicate', guid: 'plex://movie/abc', type: 'movie', title: 'Duplicate' },
  { ratingKey: 'ep', type: 'episode', title: 'Episode' },
] } });
const trending = DISCOVER_GENRE_SHELVES[0];

describe('Browse Discover', () => {
  it('merges server genres by the existing canonical slug and keeps all server IDs', () => {
    const genres = parseDiscoverGenres(directory);
    expect(genres.map(({ slug }) => slug)).toEqual(['action', 'sci-fi-and-fantasy', 'anime']);
    const server = [
      { label: 'Action', slug: 'action', tagIds: ['2', '9'] },
      { label: 'Indie', slug: 'indie', tagIds: ['7'] },
    ];
    const merged = mergeBrowseGenres(server, genres);
    expect(merged.map(({ slug }) => slug)).toEqual(['action', 'indie', 'sci-fi-fantasy', 'anime']);
    expect(merged.slice(0, 2)).toEqual(server);
    expect(merged[3]?.tagIds).toEqual([]);
  });

  it('keeps Plex shelf titles, filters types and deduplicates each shelf independently', () => {
    const contents = parseDiscoverGenreShelf(shelf, trending);
    expect(contents.title).toBe('Trending in Action');
    expect(discoverShelfItems(contents.items).map((item) => item.ratingKey)).toEqual(['abc', '456']);
    expect(discoverShelfItems(contents.items, 'movie').map((item) => item.ratingKey)).toEqual(['abc']);
    expect(discoverShelfItems(contents.items, 'show').map((item) => item.ratingKey)).toEqual(['456']);
    expect(parseDiscoverGenreShelf('{"MediaContainer":{"size":0}}', DISCOVER_GENRE_SHELVES[3]))
      .toEqual({ title: 'New releases', items: [] });
  });

  it('opens a verified GUID match on the server and sends the rest to the Discover title route', () => {
    const title = parseDiscoverGenreShelf(shelf, trending).items[0]!;
    const indexed = enrichIndexedItem(title, {
      ...emptyIndexView(),
      verified: new Map([[title.guid!, { ratingKey: '42', addedAt: null }]]),
    });
    expect(indexed.availability).toEqual({ kind: 'inLibrary', ratingKey: '42' });
    expect(itemOpenRoute(withBrowseAvailability(title, { kind: 'available', key: '42' }))).toBe('/detail/42');
    expect(itemOpenRoute(withBrowseAvailability(title, { kind: 'missing' }))).toBe('/title/abc');
    expect(withBrowseAvailability(title, { kind: 'unknown' }).availability.kind).toBe('unknown');
  });

  it('shares successful shelf requests per account and retries only a failed shelf', async () => {
    const urls: string[] = [];
    const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
      const url = new URL(String(input));
      urls.push(url.pathname);
      if (urls.length === 1) return new Response('', { status: 403 });
      return new Response(shelf);
    });
    vi.stubGlobal('fetch', fetchMock);
    try {
      const api = new PlexDiscoverApi();
      const load = (account: string, row: DiscoverGenreShelf = trending) =>
        api.fetchGenreShelf(account, 'client', 'action', row);
      await expect(load('account-a')).rejects.toThrow();
      const first = load('account-a');
      expect(load('account-a')).toBe(first);
      await first;
      await load('account-b');
      await load('account-b', DISCOVER_GENRE_SHELVES[3]);
      await load('account-a');
      expect(urls).toEqual([
        '/library/categories/action/trending-action',
        '/library/categories/action/trending-action',
        '/library/categories/action/trending-action',
        '/library/categories/action/recently-released',
      ]);
    } finally {
      vi.unstubAllGlobals();
    }
  });

  it('round-trips the server drill-in with the existing genre filter and sort', () => {
    const params = new URLSearchParams('genre=action&genreView=server&unwatched=1&sort=rating%3Adesc');
    const bar = barStateFromSearchParams(params, []);
    expect(bar?.genreServer).toBe(true);
    expect(bar?.genreUnwatched).toBe(true);
    expect(barStateToSearchParams(bar!, null).get('genreView')).toBe('server');
    expect(barStateToSearchParams(bar!, null).get('sort')).toBe('rating:desc');
  });
});
