/**
 * Matching TMDB titles against the library and resolving them to a Plex title to open.
 * Library matching uses the `tmdb://` Guid elements Plex returns with includeGuids=1.
 */
import { normalizeDownloadTitle } from './downloads';
import {
  inLibrary,
  metadataToMediaItem,
  NOT_IN_LIBRARY,
  parseMetadataDto,
  UNKNOWN_AVAILABILITY,
  type MediaAvailability,
  type MediaItem,
} from './plexModels';
import type { TmdbTitle } from './tmdbApi';
import { tmdbTitleKey } from './tmdbApi';

/** `movie:603` / `tv:1399` to library ratingKey. */
export type TmdbLibraryIndex = ReadonlyMap<string, string>;

export function parseTmdbGuidIndex(body: string): Map<string, string> {
  const index = new Map<string, string>();
  const root = JSON.parse(body) as { MediaContainer?: { Metadata?: unknown } };
  const rows = Array.isArray(root?.MediaContainer?.Metadata) ? root.MediaContainer.Metadata : [];
  for (const raw of rows) {
    if (!raw || typeof raw !== 'object') continue;
    const row = raw as { ratingKey?: unknown; type?: unknown; Guid?: unknown };
    const ratingKey = typeof row.ratingKey === 'string' || typeof row.ratingKey === 'number' ? String(row.ratingKey).trim() : '';
    const kind = row.type === 'movie' ? 'movie' : row.type === 'show' ? 'tv' : null;
    if (!ratingKey || !kind || !Array.isArray(row.Guid)) continue;
    for (const guid of row.Guid) {
      const id = (guid as { id?: unknown } | null)?.id;
      const match = typeof id === 'string' ? /^tmdb:\/\/(\d+)$/.exec(id.trim()) : null;
      if (match?.[1] && !index.has(`${kind}:${match[1]}`)) index.set(`${kind}:${match[1]}`, ratingKey);
    }
  }
  return index;
}

/** On server, not on server, or unknown when the library index could not be read. */
export function tmdbAvailability(title: TmdbTitle, index: TmdbLibraryIndex | null): MediaAvailability {
  if (!index) return UNKNOWN_AVAILABILITY;
  const key = index.get(tmdbTitleKey(title));
  return key ? inLibrary(key) : NOT_IN_LIBRARY;
}

/** Minimal library item for a TMDB title on the server; the detail screen loads the rest. */
export function libraryItemForTmdb(title: TmdbTitle, ratingKey: string): MediaItem {
  const dto = parseMetadataDto({ ratingKey, type: title.kind === 'movie' ? 'movie' : 'show', title: title.title, year: title.year ?? undefined });
  if (!dto) throw new Error('Could not build a library item');
  return metadataToMediaItem(dto, inLibrary(ratingKey));
}

function sameTitle(title: TmdbTitle, item: MediaItem): boolean {
  const type = item.type.toLowerCase();
  if ((title.kind === 'movie') !== (type === 'movie')) return false;
  if (title.kind === 'tv' && type !== 'show') return false;
  const yearOk = title.year == null || item.year == null || Math.abs(title.year - item.year) <= 1;
  return yearOk && normalizeDownloadTitle(item.title) === normalizeDownloadTitle(title.title);
}

/** Best Plex search result for a TMDB title: same kind, same title, year within one; library copies first. */
export function bestTmdbMatch(title: TmdbTitle, candidates: readonly MediaItem[]): MediaItem | null {
  const matches = candidates.filter((item) => sameTitle(title, item));
  return matches.find((item) => item.availability.kind === 'inLibrary') ?? matches[0] ?? null;
}

/** Dedupe key used across Plex shelves and TMDB rows on one genre page. */
export function genrePageTitleKey(kind: 'movie' | 'tv', title: string, year: number | null): string {
  return `${kind}|${normalizeDownloadTitle(title)}|${year ?? ''}`;
}
