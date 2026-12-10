import { isMetadataEpisode, isMetadataShow, isMetadataWatched, type PlexMetadataDto } from './plexModels';

export interface PlexSeason {
  metadata: PlexMetadataDto;
  episodes: PlexMetadataDto[];
}

export function seasonTotal(season: PlexSeason): number {
  return season.metadata.leafCount ?? season.episodes.length;
}

export function seasonWatched(season: PlexSeason): number {
  return season.metadata.viewedLeafCount ?? season.episodes.filter(isMetadataWatched).length;
}

export interface PlexDetail {
  metadata: PlexMetadataDto;
  seasons: PlexSeason[];
  onDeckEpisode?: PlexMetadataDto | null;
}

export function detailTotal(detail: PlexDetail): number {
  return detail.metadata.leafCount ?? detail.seasons.reduce((acc, s) => acc + seasonTotal(s), 0);
}

export function detailWatched(detail: PlexDetail): number {
  return detail.metadata.viewedLeafCount ?? detail.seasons.reduce((acc, s) => acc + seasonWatched(s), 0);
}

export function isDetailWatched(detail: PlexDetail): boolean {
  if (isMetadataShow(detail.metadata)) {
    const total = detailTotal(detail);
    return total > 0 && detailWatched(detail) >= total;
  }
  return isMetadataWatched(detail.metadata);
}

export interface ContinueEpisode {
  episode: PlexMetadataDto;
  restartingShow: boolean;
}

export function selectContinueEpisode(
  episodes: PlexMetadataDto[],
  onDeckEpisode?: PlexMetadataDto | null,
): ContinueEpisode | null {
  if (onDeckEpisode && isMetadataEpisode(onDeckEpisode)) {
    const matched = episodes.find((ep) => ep.ratingKey === onDeckEpisode.ratingKey) ?? onDeckEpisode;
    return { episode: matched, restartingShow: false };
  }
  if (episodes.length === 0) return null;

  // Skip Specials (season 0) unless a show only has Specials.
  const regular = episodes.filter((ep) => ep.parentIndex !== 0);
  const candidates = regular.length > 0 ? regular : episodes;

  const inProgress = candidates.find((ep) => (ep.viewOffset ?? 0) > 0);
  if (inProgress) return { episode: inProgress, restartingShow: false };

  // Prefer the first unwatched episode after the last watched episode so old skipped ones don't win.
  let lastWatchedIdx = -1;
  for (let i = candidates.length - 1; i >= 0; i--) {
    const ep = candidates[i];
    if (ep && isMetadataWatched(ep)) {
      lastWatchedIdx = i;
      break;
    }
  }
  const nextAfterWatched =
    lastWatchedIdx >= 0
      ? candidates.slice(lastWatchedIdx + 1).find((ep) => !isMetadataWatched(ep))
      : undefined;
  const unwatched = nextAfterWatched ?? candidates.find((ep) => !isMetadataWatched(ep));
  if (unwatched) return { episode: unwatched, restartingShow: false };

  const first =
    candidates.find((ep) => ep.parentIndex === 1 && ep.index === 1) ?? candidates[0] ?? null;
  return first ? { episode: first, restartingShow: true } : null;
}
