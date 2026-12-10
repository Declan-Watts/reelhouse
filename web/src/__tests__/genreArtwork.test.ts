import { describe, expect, it, vi } from 'vitest';
import {
  CatalogRepository,
  GENRE_ART_CONCURRENCY,
  pickUniqueGenreArtPath,
} from '../data/catalogRepository';
import {
  DISCOVER_GENRE_SLUGS,
  mapGenreTitleToDiscoverSlug,
  PlexDiscoverApi,
} from '../data/plexDiscoverApi';
import type { SelectedServer } from '../data/plexModels';
import { PlexServerApi } from '../data/plexServerApi';

const server: SelectedServer = {
  id: 'srv-1',
  name: 'Test Server',
  baseUrl: 'https://plex.example:32400',
  accessToken: 'server-token',
};

describe('mapGenreTitleToDiscoverSlug', () => {
  it('maps all 17 canonical Discover genres', () => {
    const samples: Array<[string, string]> = [
      ['Action', 'action'],
      ['Animation', 'animation'],
      ['Anime', 'anime'],
      ['Comedy', 'comedy'],
      ['Crime', 'crime'],
      ['Documentary', 'documentary'],
      ['Drama', 'drama'],
      ['Family', 'family'],
      ['Horror', 'horror'],
      ['Music', 'music'],
      ['News', 'news'],
      ['Reality', 'reality'],
      ['Romance', 'romance'],
      ['Sci-Fi & Fantasy', 'sci-fi-and-fantasy'],
      ['Thriller', 'thriller'],
      ['War', 'war'],
      ['Western', 'western'],
    ];

    expect(samples).toHaveLength(DISCOVER_GENRE_SLUGS.length);
    for (const [title, expected] of samples) {
      expect(mapGenreTitleToDiscoverSlug(title)).toBe(expected);
    }
  });

  it('normalizes casing, whitespace, ampersands, and maps aliases', () => {
    expect(mapGenreTitleToDiscoverSlug('  ADVENTURE ')).toBe('action');
    expect(mapGenreTitleToDiscoverSlug('Science Fiction')).toBe('sci-fi-and-fantasy');
    expect(mapGenreTitleToDiscoverSlug('Sci-Fi')).toBe('sci-fi-and-fantasy');
    expect(mapGenreTitleToDiscoverSlug('Sci Fi')).toBe('sci-fi-and-fantasy');
    expect(mapGenreTitleToDiscoverSlug('Fantasy')).toBe('sci-fi-and-fantasy');
    expect(mapGenreTitleToDiscoverSlug('Sci-Fi&Fantasy')).toBe('sci-fi-and-fantasy');
    expect(mapGenreTitleToDiscoverSlug('Mystery')).toBe('thriller');
    expect(mapGenreTitleToDiscoverSlug('Suspense')).toBe('thriller');
    expect(mapGenreTitleToDiscoverSlug('Kids')).toBe('family');
    expect(mapGenreTitleToDiscoverSlug('Children')).toBe('family');
    expect(mapGenreTitleToDiscoverSlug('Musical')).toBe('music');
    expect(mapGenreTitleToDiscoverSlug('Reality-TV')).toBe('reality');
    expect(mapGenreTitleToDiscoverSlug('Reality TV')).toBe('reality');
  });

  it('returns null for unmapped or blank genre titles', () => {
    expect(mapGenreTitleToDiscoverSlug('Biography')).toBeNull();
    expect(mapGenreTitleToDiscoverSlug('History')).toBeNull();
    expect(mapGenreTitleToDiscoverSlug('Sport')).toBeNull();
    expect(mapGenreTitleToDiscoverSlug('Film-Noir')).toBeNull();
    expect(mapGenreTitleToDiscoverSlug('')).toBeNull();
    expect(mapGenreTitleToDiscoverSlug('   ')).toBeNull();
  });
});

describe('genreArtwork', () => {
  it('picks the first unused artwork path in a row, falling back to first candidate if all are used', () => {
    const used = new Set<string>(['https://metadata-static.plex.tv/art/1']);
    expect(
      pickUniqueGenreArtPath(
        ['https://metadata-static.plex.tv/art/1', 'https://image.tmdb.org/t/p/original/2.jpg'],
        used,
      ),
    ).toBe('https://image.tmdb.org/t/p/original/2.jpg');
    expect(pickUniqueGenreArtPath(['https://metadata-static.plex.tv/art/1'], used)).toBe(
      'https://metadata-static.plex.tv/art/1',
    );
    expect(pickUniqueGenreArtPath([], used)).toBeNull();
  });

  it('fetches Discover trending backdrops per slug, skips items without art, dedupes aliased requests, and caches misses', async () => {
    const discoverRequests: Array<{ url: URL; token: string | null }> = [];
    const serverRequests: URL[] = [];

    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit): Promise<Response> => {
      const url = new URL(String(input));
      const headers = new Headers(init?.headers);
      if (url.hostname === 'discover.provider.plex.tv') {
        discoverRequests.push({ url, token: headers.get('X-Plex-Token') });
        await new Promise((r) => setTimeout(r, 10));

        if (url.pathname === '/library/categories/action/trending-action') {
          return new Response(
            JSON.stringify({
              MediaContainer: {
                Metadata: [
                  { ratingKey: '1', type: 'movie', title: 'No Art', thumb: 'https://image.tmdb.org/poster.jpg' },
                  {
                    ratingKey: '2',
                    type: 'movie',
                    title: 'Popular Action 1',
                    art: 'https://metadata-static.plex.tv/art/action-1.jpg',
                    thumb: 'https://metadata-static.plex.tv/thumb/action-1.jpg',
                  },
                  {
                    ratingKey: '3',
                    type: 'show',
                    title: 'Popular Action 2',
                    art: 'https://image.tmdb.org/t/p/original/action-2.jpg',
                  },
                  {
                    ratingKey: '4',
                    type: 'movie',
                    title: 'Duplicate Art',
                    art: 'https://metadata-static.plex.tv/art/action-1.jpg',
                  },
                ],
              },
            }),
            { status: 200 },
          );
        }
        if (url.pathname === '/library/categories/western/trending-western') {
          return new Response(JSON.stringify({ MediaContainer: { Metadata: [] } }), { status: 200 });
        }
        return new Response('Server error', { status: 500 });
      }

      serverRequests.push(url);
      return new Response(JSON.stringify({ MediaContainer: { Metadata: [] } }), { status: 200 });
    });

    const serverApi = new PlexServerApi({ fetchFn: fetchMock as unknown as typeof fetch });
    const discoverApi = new PlexDiscoverApi({ fetchFn: fetchMock as unknown as typeof fetch });
    const repo = new CatalogRepository({
      serverApi,
      discoverApi,
      sessionProvider: async () => ({ authToken: 'account-token', server, clientId: 'cid' }),
    });

    // Action and Adventure both map to slug "action" -> only 1 Discover request even concurrently
    const [actionArt, adventureArt, westernArt, newsArt] = await Promise.all([
      repo.genreArtCandidates('1', '10', 'Action'),
      repo.genreArtCandidates('1', '11', 'Adventure'),
      repo.genreArtCandidates('1', '12', 'Western'),
      repo.genreArtCandidates('1', '13', 'News'),
    ]);

    expect(serverRequests).toHaveLength(0);
    expect(discoverRequests).toHaveLength(3);

    const actionReq = discoverRequests.find((r) => r.url.pathname === '/library/categories/action/trending-action');
    expect(actionReq).toBeDefined();
    expect(actionReq?.token).toBe('account-token');
    expect(actionReq?.url.searchParams.get('X-Plex-Container-Start')).toBe('0');
    expect(actionReq?.url.searchParams.get('X-Plex-Container-Size')).toBe('10');

    expect(actionArt).toEqual([
      'https://metadata-static.plex.tv/art/action-1.jpg',
      'https://image.tmdb.org/t/p/original/action-2.jpg',
    ]);
    expect(adventureArt).toEqual(actionArt);
    expect(westernArt).toEqual([]);
    expect(newsArt).toEqual([]);

    // Row deduplication picks distinct trending backdrops for Action vs Adventure
    const used = new Set<string>();
    const chosenAction = pickUniqueGenreArtPath(actionArt, used);
    if (chosenAction) used.add(chosenAction);
    const chosenAdventure = pickUniqueGenreArtPath(adventureArt, used);
    expect(chosenAction).toBe('https://metadata-static.plex.tv/art/action-1.jpg');
    expect(chosenAdventure).toBe('https://image.tmdb.org/t/p/original/action-2.jpg');

    // Hits and misses (both empty and error) are cached per slug across sections
    const countBefore = discoverRequests.length;
    expect(await repo.genreArtCandidates('2', '99', 'Adventure')).toEqual(actionArt);
    expect(await repo.genreArtCandidates('2', '98', 'Western')).toEqual([]);
    expect(await repo.genreArtCandidates('2', '97', 'News')).toEqual([]);
    expect(discoverRequests).toHaveLength(countBefore);
  });

  it('falls back to library artwork for unmapped genres, caches misses, and caps concurrency at 4', async () => {
    let active = 0;
    let maxActive = 0;
    const libraryUrls: URL[] = [];
    const discoverUrls: URL[] = [];

    const fetchMock = vi.fn(async (input: RequestInfo | URL): Promise<Response> => {
      active += 1;
      maxActive = Math.max(maxActive, active);
      const url = new URL(String(input));
      await new Promise((r) => setTimeout(r, 15));
      active -= 1;

      if (url.hostname === 'discover.provider.plex.tv') {
        discoverUrls.push(url);
        const slug = url.pathname.split('/')[3] ?? 'unknown';
        return new Response(
          JSON.stringify({
            MediaContainer: {
              Metadata: [
                {
                  ratingKey: '1',
                  type: 'movie',
                  title: `Popular ${slug}`,
                  art: `https://metadata-static.plex.tv/art/${slug}-1.jpg`,
                },
              ],
            },
          }),
          { status: 200 },
        );
      }

      libraryUrls.push(url);
      const genre = url.searchParams.get('genre');
      if (genre === 'empty') {
        return new Response(JSON.stringify({ MediaContainer: { Metadata: [] } }), { status: 200 });
      }
      return new Response(
        JSON.stringify({
          MediaContainer: {
            Metadata: [
              { ratingKey: '1', type: 'movie', title: 'A', art: `/art/${genre}-1`, thumb: `/thumb/${genre}-1` },
              { ratingKey: '2', type: 'movie', title: 'B', thumb: `/thumb/${genre}-2` },
            ],
          },
        }),
        { status: 200 },
      );
    });

    const serverApi = new PlexServerApi({ fetchFn: fetchMock as unknown as typeof fetch });
    const discoverApi = new PlexDiscoverApi({ fetchFn: fetchMock as unknown as typeof fetch });
    const repo = new CatalogRepository({
      serverApi,
      discoverApi,
      sessionProvider: async () => ({ authToken: 'acct', server, clientId: 'cid' }),
    });

    const requests: Array<[string, string]> = [
      ['g1', 'Biography'],
      ['g2', 'History'],
      ['g3', 'Sport'],
      ['g4', 'Action'],
      ['g5', 'Comedy'],
      ['g6', 'Drama'],
      ['empty', 'Film-Noir'],
    ];
    const results = await Promise.all(
      requests.map(([id, title]) => repo.genreArtCandidates('1', id, title)),
    );

    expect(maxActive).toBeLessThanOrEqual(GENRE_ART_CONCURRENCY);
    expect(maxActive).toBe(GENRE_ART_CONCURRENCY);
    expect(results[0]).toEqual(['/art/g1-1', '/thumb/g1-2']);
    expect(results[3]).toEqual(['https://metadata-static.plex.tv/art/action-1.jpg']);
    expect(results[6]).toEqual([]);

    expect(discoverUrls).toHaveLength(3);
    expect(libraryUrls).toHaveLength(4);
    for (const url of libraryUrls) {
      expect(url.searchParams.get('sort')).toBe('audienceRating:desc');
      expect(url.searchParams.get('X-Plex-Container-Start')).toBe('0');
      expect(url.searchParams.get('X-Plex-Container-Size')).toBe('3');
    }

    // Library hits and misses are cached
    const countBefore = libraryUrls.length;
    expect(await repo.genreArtCandidates('1', 'g1', 'Biography')).toEqual(['/art/g1-1', '/thumb/g1-2']);
    expect(await repo.genreArtCandidates('1', 'empty', 'Film-Noir')).toEqual([]);
    expect(libraryUrls).toHaveLength(countBefore);
  });
});
