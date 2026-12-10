/** Pure view logic for downloads. Mirrors app/.../ui/downloads/DownloadsLogic.kt. */
import type { DownloadGroup, DownloadItem, RetryOutcome } from '../../data/downloads';
import type { DownloadsResult } from '../../data/downloadsClient';
import type { MediaItem } from '../../data/plexModels';
import { itemDiscoverRatingKey } from '../../data/plexModels';
import { downloadsCopy } from './downloadsCopy';
import type { DownloadStatus } from './downloadsRows';
import {
  Vocabulary,
  downloadsStillLooking,
  formatDownloadingLine,
  formatEpisodeCode,
  formatFailedLine,
  formatPausedLine,
  formatSeasonName,
  formatStalledLine,
} from '../kit/vocabulary';

/** The one line under a download card, e.g. "Downloading 42%, about 12 min left". */
export function downloadStateLine(item: DownloadItem): string {
  switch (item.state) {
    case 'downloading':
      return item.message ? formatStalledLine(item.progress) : formatDownloadingLine(item.progress, item.etaSeconds);
    case 'paused':
      return formatPausedLine(item.progress);
    case 'queued':
      return Vocabulary.DOWNLOAD_QUEUED;
    case 'importing':
      return Vocabulary.DOWNLOAD_MOVING;
    case 'requested':
      return Vocabulary.DOWNLOAD_WAITING_APPROVAL;
    case 'searching':
      return Vocabulary.DOWNLOAD_SEARCHING;
    case 'failed':
      return formatFailedLine(item.message);
    case 'ready':
      return Vocabulary.DOWNLOAD_READY;
  }
}

/** Pill on the poster for shows: "S3 E7" or "Season 1". Movies have none. */
export function downloadBadge(item: DownloadItem): string | null {
  if (item.kind === 'episode') return formatEpisodeCode(item.season, item.episode);
  if (item.kind === 'season') return item.season != null ? formatSeasonName(item.season) : null;
  return null;
}

/** Thin bar on the card while a file is moving bytes (or paused part way). */
export function downloadProgressFraction(item: DownloadItem): number {
  if (item.state !== 'downloading' && item.state !== 'paused') return 0;
  return Math.min(1, Math.max(0, (item.progress ?? 0) / 100));
}

export function downloadGroupTitle(group: DownloadGroup, count: number): string {
  switch (group) {
    case 'active':
      return Vocabulary.DOWNLOADS_GROUP_ACTIVE;
    case 'moving':
      return Vocabulary.DOWNLOADS_GROUP_MOVING;
    case 'ready':
      return Vocabulary.DOWNLOADS_GROUP_READY;
    case 'failed':
      return Vocabulary.DOWNLOADS_GROUP_FAILED;
    case 'looking':
      return downloadsStillLooking(count);
  }
}

/** Message the screen shows instead of (or above) the list. Null when the list speaks for itself. */
export function downloadsMessage(result: DownloadsResult | null, hasItems: boolean): string | null {
  if (!result) return null;
  switch (result.kind) {
    case 'away':
      return Vocabulary.DOWNLOADS_HOME_NETWORK;
    case 'unauthorized':
      return Vocabulary.DOWNLOADS_NOT_ALLOWED;
    case 'unavailable':
      return Vocabulary.DOWNLOADS_UNAVAILABLE;
    case 'loaded':
      return hasItems ? null : Vocabulary.DOWNLOADS_EMPTY;
  }
}

/**
 * Where a card opens: ready titles open their server page, the rest open the title page.
 * Null when no Plex match is known yet.
 */
export function downloadOpenTarget(item: DownloadItem, match: MediaItem | null): MediaItem | null {
  if (!match) return null;
  if (item.state === 'ready') return match;
  return itemDiscoverRatingKey(match) ? { ...match, availability: { kind: 'notInLibrary' } } : match;
}

/**
 * What OK does on a W12 line: a show group opens or closes, or offers Try again for all its failed
 * episodes or Open when it has any; a failed title offers Try again or Open title; anything else
 * opens the title.
 */
export type DownloadOkAction = 'toggle' | 'choose' | 'chooseGroup' | 'open';

export function downloadOkAction(item: DownloadItem, grouped: boolean, failedInGroup = 0): DownloadOkAction {
  if (grouped) return failedInGroup > 0 ? 'chooseGroup' : 'toggle';
  return item.state === 'failed' ? 'choose' : 'open';
}

/** The failed items of a group row: what "Try again" sends in one call. */
export function failedItems(items: readonly DownloadItem[]): DownloadItem[] {
  return items.filter((item) => item.state === 'failed');
}

/** "Try again (12 episodes)" for a group's failed items. */
export function tryAgainAllLabel(failed: readonly DownloadItem[]): string {
  const n = failed.length;
  const what = failed.every((item) => item.kind === 'episode') ? downloadsCopy.episodes(n)
    : failed.every((item) => item.kind === 'season') ? downloadsCopy.seasons(n)
      : downloadsCopy.downloads(n);
  return downloadsCopy.tryAgainAll(what);
}

/** The row's status while a Try again call runs. */
export const retryingStatus: DownloadStatus = {
  label: downloadsCopy.tryingAgain, extra: null, tone: 'wait', progress: null,
};

/** Toast after a Try again call. [count] is how many the relay started, for a whole show. */
export function retryToast(outcome: RetryOutcome, count: number | null = null): string {
  switch (outcome) {
    case 'started':
      return count != null && count > 1 ? downloadsCopy.retryStartedMany(count) : downloadsCopy.retryStarted;
    case 'busy':
      return downloadsCopy.retryBusy;
    case 'failed':
      return downloadsCopy.retryFailed;
  }
}
