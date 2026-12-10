import { MAX_HOME_GENRE_ROWS, MAX_RECOMMENDED_CARDS, type HomeGenreRow } from './homeRecommendations';
import type { MediaItem, MediaRow } from './plexModels';
import { scopeFingerprint } from './sessionStore';

export interface SavedHomeGenre {
  sectionId: string;
  genreId: string;
  title: string;
}

export interface HomeArt {
  path: string;
  width: number;
  height: number;
}

export const HOME_BACKDROP_SIZE = { width: 1280, height: 720 };
export const HOME_CONTINUE_SIZE = { width: 420, height: 236 };

export interface HomeSnapshot {
  serverId: string;
  savedAtMs: number;
  libraryRows: MediaRow[];
  /** Every watchlist title, on-server ones first. */
  watchlist: MediaItem[];
  discoverRows: MediaRow[];
  becauseYouWatchedTitle: string | null;
  relatedItems: MediaItem[];
  genres: SavedHomeGenre[];
  heroArt?: HomeArt;
  continueArt?: HomeArt[];
  secondarySavedAtMs?: number;
  relatedSeedKey?: string | null;
  topPicks?: MediaItem[];
  genreRows?: HomeGenreRow[];
  topGenreSlugs?: string[];
  recommendationsSavedAtMs?: number;
}

const KEY_PREFIX = 'plexui_home_snapshot_';
const MAX_ITEMS_PER_ROW = 20;
const MAX_WATCHLIST_ITEMS = 30;
/**
 * Rows above a genre row claim at most 20 titles each (Top picks, Because you watched, earlier genre rows),
 * so 100 candidates restore the same 20 cards as the live, uncapped list.
 */
const MAX_GENRE_ROW_ITEMS = MAX_RECOMMENDED_CARDS * (MAX_HOME_GENRE_ROWS + 2);
const MAX_GENRES = 24;
const MAX_STORAGE_BYTES = 1_000_000;

export function homeArtDescriptor(path: string | null, size: Omit<HomeArt, 'path'>): HomeArt | undefined {
  return path && /^\/(?!\/)[^?#]*$/.test(path) ? { path, ...size } : undefined;
}

function safeArt(path: string | null | undefined): string | null {
  if (!path) return null;
  if (homeArtDescriptor(path, HOME_BACKDROP_SIZE)) return path;
  try {
    const url = new URL(path);
    if (url.protocol === 'https:' && !url.username && !url.password && !url.search && !url.hash) return path;
  } catch { /* Unsupported artwork path. */ }
  return null;
}

function snapshotItem(item: MediaItem): MediaItem {
  return {
    ...item,
    artPath: safeArt(item.artPath),
    landscapePath: safeArt(item.landscapePath),
    posterPath: safeArt(item.posterPath),
    clearLogoPath: safeArt(item.clearLogoPath) ?? undefined,
  };
}

function storageKey(serverId: string, authToken: string): string {
  return `${KEY_PREFIX}${scopeFingerprint(authToken)}_${encodeURIComponent(serverId)}`;
}

function safeStorage(): Storage | null {
  try {
    return typeof window !== 'undefined' ? window.localStorage : null;
  } catch {
    return null;
  }
}

/**
 * Persists a token-free Home snapshot per server in localStorage so cold starts
 * and back-navigation show real rows immediately while refreshing in the background.
 */
export class HomeSnapshotStore {
  private readonly storageProvider: () => Storage | null;
  private recent: { key: string; snapshot: HomeSnapshot } | null = null;

  constructor(storageProvider: () => Storage | null = safeStorage) {
    this.storageProvider = storageProvider;
  }

  load(serverId: string, authToken = ''): HomeSnapshot | null {
    const key = storageKey(serverId, authToken);
    if (this.recent?.key === key) return this.recent.snapshot;
    const storage = this.storageProvider();
    if (!storage) return null;
    try {
      const raw = storage.getItem(key);
      if (!raw) return null;
      const parsed = JSON.parse(raw) as Partial<HomeSnapshot>;
      if (
        parsed.serverId !== serverId ||
        !Array.isArray(parsed.libraryRows) ||
        parsed.libraryRows.length === 0
      ) {
        return null;
      }
      return {
        serverId: parsed.serverId,
        savedAtMs: typeof parsed.savedAtMs === 'number' ? parsed.savedAtMs : 0,
        libraryRows: parsed.libraryRows,
        watchlist: Array.isArray(parsed.watchlist) ? parsed.watchlist : [],
        discoverRows: Array.isArray(parsed.discoverRows) ? parsed.discoverRows : [],
        becauseYouWatchedTitle:
          typeof parsed.becauseYouWatchedTitle === 'string' ? parsed.becauseYouWatchedTitle : null,
        relatedItems: Array.isArray(parsed.relatedItems) ? parsed.relatedItems : [],
        genres: Array.isArray(parsed.genres) ? parsed.genres : [],
        heroArt: parsed.heroArt,
        continueArt: parsed.continueArt,
        secondarySavedAtMs: parsed.secondarySavedAtMs,
        relatedSeedKey: parsed.relatedSeedKey,
        topPicks: Array.isArray(parsed.topPicks) ? parsed.topPicks : undefined,
        genreRows: Array.isArray(parsed.genreRows) ? parsed.genreRows : undefined,
        topGenreSlugs: Array.isArray(parsed.topGenreSlugs) ? parsed.topGenreSlugs : undefined,
        recommendationsSavedAtMs: parsed.recommendationsSavedAtMs,
      };
    } catch {
      return null;
    }
  }

  remember(snapshot: HomeSnapshot, authToken: string): void {
    if (snapshot.libraryRows.length) this.recent = { key: storageKey(snapshot.serverId, authToken), snapshot };
  }

  save(snapshot: HomeSnapshot, authToken = ''): void {
    const storage = this.storageProvider();
    if (!storage || snapshot.libraryRows.length === 0) return;
    const trimmed: HomeSnapshot = {
      serverId: snapshot.serverId,
      savedAtMs: snapshot.savedAtMs,
      libraryRows: snapshot.libraryRows.map((row) => ({
        ...row,
        items: row.items.slice(0, MAX_ITEMS_PER_ROW).map(snapshotItem),
      })),
      watchlist: snapshot.watchlist.slice(0, MAX_WATCHLIST_ITEMS).map(snapshotItem),
      discoverRows: snapshot.discoverRows.map((row) => ({
        ...row,
        items: row.items.slice(0, MAX_ITEMS_PER_ROW).map(snapshotItem),
      })),
      becauseYouWatchedTitle: snapshot.becauseYouWatchedTitle,
      relatedItems: snapshot.relatedItems.slice(0, MAX_ITEMS_PER_ROW).map(snapshotItem),
      genres: snapshot.genres.slice(0, MAX_GENRES),
      heroArt: snapshot.heroArt,
      continueArt: snapshot.continueArt,
      secondarySavedAtMs: snapshot.secondarySavedAtMs,
      relatedSeedKey: snapshot.relatedSeedKey,
      topPicks: snapshot.topPicks?.slice(0, MAX_ITEMS_PER_ROW).map(snapshotItem),
      genreRows: snapshot.genreRows?.map((row) => ({
        // Genre cards show only art, title and status, so the summary stays out of storage.
        ...row, items: row.items.slice(0, MAX_GENRE_ROW_ITEMS).map((item) => ({ ...snapshotItem(item), summary: '', tagline: undefined })),
      })),
      topGenreSlugs: snapshot.topGenreSlugs,
      recommendationsSavedAtMs: snapshot.recommendationsSavedAtMs,
    };
    try {
      const encoded = JSON.stringify(trimmed);
      if (encoded.length > MAX_STORAGE_BYTES) return;
      storage.setItem(storageKey(trimmed.serverId, authToken), encoded);
    } catch {
      // Ignore quota errors or private browsing storage restrictions.
    }
  }

  clear(serverId?: string): void {
    if (!serverId || this.recent?.snapshot.serverId === serverId) this.recent = null;
    const storage = this.storageProvider();
    if (!storage) return;
    try {
      const keysToRemove: string[] = [];
      for (let i = 0; i < storage.length; i++) {
        const key = storage.key(i);
        if (key?.startsWith(KEY_PREFIX) && (!serverId || key.endsWith(`_${encodeURIComponent(serverId)}`))) {
          keysToRemove.push(key);
        }
      }
      for (const key of keysToRemove) {
        storage.removeItem(key);
      }
    } catch {
      // Ignore storage errors.
    }
  }
}
