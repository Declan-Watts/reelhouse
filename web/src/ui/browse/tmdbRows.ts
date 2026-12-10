import { tmdbTitleKey, type TmdbTitle } from '../../data/tmdbApi';
import type { TmdbKind, TmdbRowKey } from '../../data/tmdbGenres';
import { genrePageTitleKey } from '../../data/tmdbLibrary';
import type { MediaItem } from '../../data/plexModels';

export interface TmdbRowView { kind: TmdbKind; row: TmdbRowKey; items: TmdbTitle[] }

/** Keys for titles the Plex shelves already show, so TMDB rows skip them. */
export function plexShelfTitleKeys(items: readonly MediaItem[]): string[] {
  return items.flatMap((item) => {
    const type = item.type.toLowerCase();
    const kind = type === 'movie' ? 'movie' : type === 'show' ? 'tv' : null;
    return kind ? [genrePageTitleKey(kind, item.title, item.year)] : [];
  });
}

/**
 * Rows in page order with each title shown once: a title already on a Plex shelf or an earlier
 * TMDB row is dropped (by tmdb id, or by kind + title + year against Plex). Empty rows are removed.
 */
export function buildTmdbRows(rows: readonly TmdbRowView[], excludeKeys: ReadonlySet<string>): TmdbRowView[] {
  const seen = new Set(excludeKeys);
  return rows.flatMap((row) => {
    const items = row.items.filter((item) => {
      const idKey = tmdbTitleKey(item);
      const titleKey = genrePageTitleKey(item.kind, item.title, item.year);
      if (seen.has(idKey) || seen.has(titleKey)) return false;
      seen.add(idKey);
      seen.add(titleKey);
      return true;
    });
    return items.length > 0 ? [{ ...row, items }] : [];
  });
}
