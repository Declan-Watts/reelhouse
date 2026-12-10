import { itemDetailRatingKey, itemDiscoverRatingKey, isItemInLibrary, type MediaItem } from '../data/plexModels';

export interface TitleSeed {
  key: string;
  type: string;
  title: string;
  year: number | null;
  summary: string;
  artPath: string | null;
  logoPath: string | null;
  posterPath: string | null;
}

const capacity = 20;
const seeds = new Map<string, TitleSeed>();

function serverRelativePath(path: string | null): string | null {
  if (!path?.startsWith('/') || path.startsWith('//') || /[?#\\\s]/.test(path)) return null;
  return path;
}

export function toSeed(item: MediaItem, logoPath: string | null = null): TitleSeed {
  const detailKey = itemDetailRatingKey(item);
  return {
    key: isItemInLibrary(item) ? detailKey : itemDiscoverRatingKey(item) ?? detailKey,
    type: item.type,
    title: item.title,
    year: item.year,
    summary: item.summary,
    artPath: serverRelativePath(item.artPath),
    logoPath: serverRelativePath(logoPath),
    posterPath: serverRelativePath(item.posterPath),
  };
}

export function putSeed(seed: TitleSeed): void {
  seeds.delete(seed.key);
  seeds.set(seed.key, {
    ...seed,
    artPath: serverRelativePath(seed.artPath),
    logoPath: serverRelativePath(seed.logoPath),
    posterPath: serverRelativePath(seed.posterPath),
  });
  const oldest = seeds.keys().next().value;
  if (seeds.size > capacity && oldest !== undefined) seeds.delete(oldest);
}

export function peekSeed(key: string): TitleSeed | undefined {
  const seed = seeds.get(key);
  if (seed) {
    seeds.delete(key);
    seeds.set(key, seed);
  }
  return seed;
}

export function clearEntrySeeds(): void {
  seeds.clear();
}
