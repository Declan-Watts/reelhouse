/**
 * Browser client for TMDB through the same-origin /tmdb proxy (web/server.ts holds the token).
 * Any failure (no proxy, no token, TMDB down) reads as "no rows"; callers never surface it.
 */
import { readWithTimeout } from './http';
import { tmdbDiscoverQuery, TMDB_MAX_PAGES, type TmdbFilter, type TmdbKind, type TmdbSort } from './tmdbGenres';

export const TMDB_PROXY_BASE = '/tmdb/3';
export const TMDB_POSTER_BASE = 'https://image.tmdb.org/t/p/w342';
const TMDB_TIMEOUT_MS = 6000;
const PAGE_CACHE_TTL_MS = 10 * 60 * 1000;
const PAGE_CACHE_MAX = 100;

export interface TmdbTitle {
  id: number;
  kind: TmdbKind;
  title: string;
  year: number | null;
  posterPath: string;
}

export interface TmdbPage { items: TmdbTitle[]; page: number; totalPages: number }

export function tmdbPosterUrl(posterPath: string): string {
  return `${TMDB_POSTER_BASE}${posterPath}`;
}

/** Stable key for one TMDB title. */
export function tmdbTitleKey(title: Pick<TmdbTitle, 'kind' | 'id'>): string {
  return `${title.kind}:${title.id}`;
}

function yearOf(date: unknown): number | null {
  if (typeof date !== 'string') return null;
  const year = Number(date.slice(0, 4));
  return /^\d{4}/.test(date) && Number.isFinite(year) ? year : null;
}

/** Parses a /discover page. Titles without a poster or name are dropped. */
export function parseTmdbPage(body: unknown, kind: TmdbKind): TmdbPage {
  const root = body && typeof body === 'object' ? body as Record<string, unknown> : {};
  const results = Array.isArray(root.results) ? root.results : [];
  const page = typeof root.page === 'number' && root.page >= 1 ? root.page : 1;
  const totalPages = typeof root.total_pages === 'number' && root.total_pages >= 0
    ? Math.min(root.total_pages, TMDB_MAX_PAGES) : 0;
  const seen = new Set<number>();
  const items: TmdbTitle[] = [];
  for (const raw of results) {
    if (!raw || typeof raw !== 'object') continue;
    const row = raw as Record<string, unknown>;
    const id = row.id;
    const name = kind === 'movie' ? row.title : row.name;
    const posterPath = row.poster_path;
    if (typeof id !== 'number' || !Number.isSafeInteger(id) || seen.has(id)) continue;
    if (typeof name !== 'string' || !name.trim() || typeof posterPath !== 'string' || !posterPath.startsWith('/')) continue;
    seen.add(id);
    items.push({
      id,
      kind,
      title: name.trim(),
      year: yearOf(kind === 'movie' ? row.release_date : row.first_air_date),
      posterPath,
    });
  }
  return { items, page, totalPages };
}

export class TmdbApi {
  private readonly fetchFn: typeof fetch;
  private readonly base: string;
  private readonly clock: () => Date;
  private enabledPromise: Promise<boolean> | null = null;
  private readonly pages = new Map<string, { atMs: number; page: TmdbPage }>();

  constructor(options: { fetchFn?: typeof fetch; base?: string; clock?: () => Date } = {}) {
    this.fetchFn = options.fetchFn ?? ((input, init) => fetch(input, init));
    this.base = options.base ?? TMDB_PROXY_BASE;
    this.clock = options.clock ?? (() => new Date());
  }

  /** True when the proxy answers with TMDB JSON. Remembered for the session once it succeeds. */
  enabled(): Promise<boolean> {
    this.enabledPromise ??= this.getJson('/genre/movie/list?language=en-US')
      .then((body) => Array.isArray((body as { genres?: unknown }).genres))
      .catch(() => false)
      .then((on) => {
        if (!on) this.enabledPromise = null;
        return on;
      });
    return this.enabledPromise;
  }

  async discover(kind: TmdbKind, filter: TmdbFilter, sort: TmdbSort, page = 1, signal?: AbortSignal): Promise<TmdbPage> {
    const now = this.clock();
    const path = `/discover/${kind}?${tmdbDiscoverQuery(kind, filter, sort, page, now).toString()}`;
    const hit = this.pages.get(path);
    if (hit && now.getTime() - hit.atMs < PAGE_CACHE_TTL_MS) return hit.page;
    const result = parseTmdbPage(await this.getJson(path, signal), kind);
    this.pages.delete(path);
    this.pages.set(path, { atMs: now.getTime(), page: result });
    if (this.pages.size > PAGE_CACHE_MAX) this.pages.delete(this.pages.keys().next().value ?? '');
    return result;
  }

  /** Cached page or null, so a returning screen can render without a loading flash. */
  peek(kind: TmdbKind, filter: TmdbFilter, sort: TmdbSort, page = 1): TmdbPage | null {
    const now = this.clock();
    const hit = this.pages.get(`/discover/${kind}?${tmdbDiscoverQuery(kind, filter, sort, page, now).toString()}`);
    return hit && now.getTime() - hit.atMs < PAGE_CACHE_TTL_MS ? hit.page : null;
  }

  private getJson(path: string, signal?: AbortSignal): Promise<unknown> {
    return readWithTimeout(this.fetchFn, `${this.base}${path}`, { headers: { Accept: 'application/json' } }, (response) => {
      if (!response.ok) throw new Error(`TMDB proxy answered ${response.status}`);
      if (!(response.headers.get('content-type') ?? '').includes('json')) throw new Error('TMDB proxy is not configured');
      return response.json() as Promise<unknown>;
    }, { timeoutMs: TMDB_TIMEOUT_MS, signal });
  }
}
