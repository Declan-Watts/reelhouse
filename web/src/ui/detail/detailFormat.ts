import type { PlexMetadataDto } from '../../data/plexModels';
import { formatPosition, formatRuntime } from '../kit/vocabulary';

export function detailMetaLine(
  metadata: PlexMetadataDto,
  includeRuntime: boolean,
  includeRating = true,
): string {
  const runtime = includeRuntime ? formatRuntime(metadata.duration ?? 0) : null;
  const year = metadata.year && metadata.year > 0 ? String(metadata.year) : null;
  const rating =
    includeRating && metadata.contentRating && metadata.contentRating.trim().length > 0
      ? metadata.contentRating
      : null;
  const genres = metadata.genres
    .map((g) => g.tag)
    .filter((tag) => tag.trim().length > 0)
    .slice(0, 3);

  const parts = includeRating
    ? [year, rating, runtime, ...genres]
    : [year, ...genres, runtime];
  return parts.filter((p): p is string => Boolean(p)).join(' · ');
}

export function formatOffset(positionMs: number): string {
  return formatPosition(positionMs);
}
