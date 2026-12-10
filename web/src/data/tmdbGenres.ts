/**
 * Plex genre slug to TMDB discover filter, kept identical to the TV table
 * (reports/progress/R10-genre-map.md). Keys are the slugs `mergeGenreGroups` produces.
 *
 * Keyword ids were looked up once with /3/search/keyword on 2026-12-08 and are hard-coded on purpose:
 *   5565 biography, 6075 sports, 333328 sport, 4344 musical, 779 martial arts, 9715 superhero,
 *   9807 film noir, 210024 anime, 4325 game show, 10637 food, 1918 cooking, 9935 travel,
 *   282633 history, 192772 historical drama, 15060 period drama, 315058 horror,
 *   256183 supernatural horror, 283297 music, 246377 music documentary, 9840 romance,
 *   316362 thriller, 12565 psychological thriller, 207317 christmas, 10617 disaster, 470 spy,
 *   9716 stand-up comedy, 390054 teen, 33722 true crime.
 */

export type TmdbKind = 'movie' | 'tv';

export interface TmdbFilter {
  /** TMDB query parameter. */
  param: 'with_genres' | 'with_keywords';
  /** Ids joined with `|` (OR). */
  ids: readonly number[];
}

export interface TmdbGenreFilters { movie: TmdbFilter | null; tv: TmdbFilter | null }

const g = (...ids: number[]): TmdbFilter => ({ param: 'with_genres', ids });
const k = (...ids: number[]): TmdbFilter => ({ param: 'with_keywords', ids });
const both = (filter: TmdbFilter): TmdbGenreFilters => ({ movie: filter, tv: filter });

const SPORT = k(6075, 333328);
const THRILLER: TmdbGenreFilters = { movie: g(53), tv: k(316362, 12565) };
const WAR: TmdbGenreFilters = { movie: g(10752), tv: g(10768) };
const TALK: TmdbGenreFilters = { movie: null, tv: g(10767) };

export const TMDB_GENRE_MAP: Readonly<Record<string, TmdbGenreFilters>> = {
  action: { movie: g(28), tv: g(10759) },
  adventure: { movie: g(12), tv: g(10759) },
  'action-adventure': { movie: g(28, 12), tv: g(10759) },
  animation: both(g(16)),
  anime: both(k(210024)),
  biography: both(k(5565)),
  children: { movie: g(10751), tv: g(10762) },
  christmas: both(k(207317)),
  comedy: both(g(35)),
  crime: both(g(80)),
  disaster: both(k(10617)),
  documentary: both(g(99)),
  drama: both(g(18)),
  family: both(g(10751)),
  fantasy: { movie: g(14), tv: g(10765) },
  'film-noir': both(k(9807)),
  food: both(k(10637, 1918)),
  'game-show': { movie: null, tv: k(4325) },
  history: { movie: g(36), tv: k(282633, 192772, 15060) },
  horror: { movie: g(27), tv: k(315058, 256183) },
  'martial-arts': both(k(779)),
  music: { movie: g(10402), tv: k(283297, 246377) },
  musical: both(k(4344)),
  mystery: both(g(9648)),
  news: { movie: null, tv: g(10763) },
  reality: { movie: null, tv: g(10764) },
  romance: { movie: g(10749), tv: k(9840) },
  'science-fiction': { movie: g(878), tv: g(10765) },
  'sci-fi-fantasy': { movie: g(878, 14), tv: g(10765) },
  soap: { movie: null, tv: g(10766) },
  sport: both(SPORT),
  sports: both(SPORT),
  spy: both(k(470)),
  'stand-up-comedy': both(k(9716)),
  superhero: both(k(9715)),
  suspense: THRILLER,
  talk: TALK,
  'talk-show': TALK,
  teen: both(k(390054)),
  thriller: THRILLER,
  travel: both(k(9935)),
  'true-crime': both(k(33722)),
  'tv-movie': { movie: g(10770), tv: null },
  war: WAR,
  'war-and-politics': WAR,
  western: both(g(37)),
};

export function tmdbGenreFilters(slug: string | null | undefined): TmdbGenreFilters | null {
  return (slug && TMDB_GENRE_MAP[slug]) || null;
}

/** Which kinds a genre page shows: the section's kind only, or both when there is no library section. */
export function tmdbKindsFor(slug: string, sectionType?: string | null): TmdbKind[] {
  const filters = tmdbGenreFilters(slug);
  if (!filters) return [];
  const type = sectionType?.toLowerCase();
  const wanted: TmdbKind[] = type === 'movie' ? ['movie'] : type === 'show' ? ['tv'] : ['movie', 'tv'];
  return wanted.filter((kind) => filters[kind] !== null);
}

export type TmdbRowKey = 'popular' | 'top-rated' | 'new';
export type TmdbSort = 'popular' | 'top-rated' | 'newest' | 'a-z';

export const TMDB_ROWS: readonly { key: TmdbRowKey; sort: TmdbSort }[] = [
  { key: 'popular', sort: 'popular' },
  { key: 'top-rated', sort: 'top-rated' },
  { key: 'new', sort: 'newest' },
];

export const TMDB_SORTS: readonly { key: TmdbSort; label: string }[] = [
  { key: 'popular', label: 'Popular' },
  { key: 'top-rated', label: 'Top rated' },
  { key: 'newest', label: 'Newest' },
  { key: 'a-z', label: 'A to Z' },
];

export const TMDB_MAX_PAGES = 25;
const TOP_RATED_MIN_VOTES: Record<TmdbKind, number> = { movie: 300, tv: 150 };
const NEW_MIN_VOTES = 20;

export function parseTmdbSort(value: string | null | undefined): TmdbSort | null {
  return TMDB_SORTS.some((sort) => sort.key === value) ? (value as TmdbSort) : null;
}

export function tmdbRowTitle(row: TmdbRowKey, genre: string, kind: TmdbKind, bothKinds: boolean): string {
  const base = row === 'popular' ? `Popular in ${genre}` : row === 'top-rated' ? `Top rated ${genre}` : `New ${genre}`;
  return bothKinds ? `${base} · ${kind === 'movie' ? 'Movies' : 'Shows'}` : base;
}

function isoDate(date: Date): string {
  return date.toISOString().slice(0, 10);
}

/** Query for /3/discover/{kind}: filter, sort, vote floors and the no-future-dates rule. */
export function tmdbDiscoverQuery(
  kind: TmdbKind, filter: TmdbFilter, sort: TmdbSort, page: number, today: Date = new Date(),
): URLSearchParams {
  const params = new URLSearchParams({
    include_adult: 'false',
    language: 'en-US',
    page: String(Math.min(Math.max(1, Math.floor(page)), TMDB_MAX_PAGES)),
    [filter.param]: filter.ids.join('|'),
  });
  const dateField = kind === 'movie' ? 'primary_release_date' : 'first_air_date';
  switch (sort) {
    case 'popular':
      params.set('sort_by', 'popularity.desc');
      break;
    case 'top-rated':
      params.set('sort_by', 'vote_average.desc');
      params.set('vote_count.gte', String(TOP_RATED_MIN_VOTES[kind]));
      break;
    case 'newest':
      params.set('sort_by', `${dateField}.desc`);
      params.set(`${dateField}.lte`, isoDate(today));
      params.set('vote_count.gte', String(NEW_MIN_VOTES));
      break;
    case 'a-z':
      params.set('sort_by', kind === 'movie' ? 'title.asc' : 'name.asc');
      params.set('vote_count.gte', String(NEW_MIN_VOTES));
      break;
  }
  return params;
}
