import { mergeSearchResults } from '../../data/catalogRepository';
import type { DiscoverGenre } from '../../data/plexDiscoverApi';
import {
  inLibrary,
  NOT_IN_LIBRARY,
  UNKNOWN_AVAILABILITY,
  type MediaItem,
} from '../../data/plexModels';
import type { Availability, GenreGroup } from '../../data/reelhouseContracts';

export function mergeBrowseGenres(server: readonly GenreGroup[], discover: readonly DiscoverGenre[]): GenreGroup[] {
  const groups = new Map(server.map((group) => [group.slug, group]));
  for (const { group } of discover) {
    if (!groups.has(group.slug)) groups.set(group.slug, group);
  }
  return [...groups.values()];
}

export function discoverShelfItems(items: readonly MediaItem[], type?: string): MediaItem[] {
  const filtered = items.filter((item) => !type || item.type.toLowerCase() === type.toLowerCase());
  const seen = new Set<string>();
  return mergeSearchResults([], filtered, new Map()).filter((item) => {
    if (seen.has(item.ratingKey)) return false;
    seen.add(item.ratingKey);
    return true;
  });
}

export function withBrowseAvailability(item: MediaItem, match: Availability): MediaItem {
  const availability = match.kind === 'available' ? inLibrary(match.key)
    : match.kind === 'missing' ? NOT_IN_LIBRARY : UNKNOWN_AVAILABILITY;
  return { ...item, availability };
}
