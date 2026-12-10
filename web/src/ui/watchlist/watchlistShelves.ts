/** W12 Watchlist shelves and live status. Mirrors app/.../ui/watchlist/WatchlistShelves.kt. */
import { downloadMatches, type DownloadItem, type DownloadState } from '../../data/downloads';
import type { MediaItem } from '../../data/plexModels';
import { formatTimeLeft } from '../kit/vocabulary';
import { dayLabel, type ListTone } from '../downloads/downloadsRows';
import { watchlistCardKey, type WatchlistGroups } from './watchlistGrouping';
import { watchlistCopy } from './watchlistCopy';

/** A title counts as "arrived from your watchlist" for two weeks after it lands on the server. */
export const ARRIVED_WINDOW_SECONDS = 14 * 24 * 60 * 60;

/** W12 empty state: Trending fills the whole row (7 posters, the shared grid count). */
export const SUGGESTION_COUNT = 7;

/**
 * W12 shelves, in order of usefulness: titles that arrived since you saved them (Ready to watch),
 * titles still coming (On its way, including ones the server could not be checked for), and
 * titles that were already on your server (On your server).
 */
export interface WatchlistShelves {
  ready: MediaItem[];
  onItsWay: MediaItem[];
  onServer: MediaItem[];
}

export function shelvesTotal(shelves: WatchlistShelves): number {
  return shelves.ready.length + shelves.onItsWay.length + shelves.onServer.length;
}

/** Every card key in shelf order (for focus after a removal). */
export function shelvesOrderedKeys(shelves: WatchlistShelves): string[] {
  return [...shelves.ready, ...shelves.onItsWay, ...shelves.onServer].map(watchlistCardKey);
}

/** True when this on-server title was added after it was saved, within ARRIVED_WINDOW_SECONDS. */
export function arrivedFromWatchlist(item: MediaItem, nowEpochSec: number): boolean {
  if (item.availability.kind !== 'inLibrary') return false;
  const added = item.libraryAddedAt;
  if (added == null || added <= 0) return false;
  if (added > nowEpochSec + 60 || nowEpochSec - added > ARRIVED_WINDOW_SECONDS) return false;
  return item.watchlistedAt == null || added >= item.watchlistedAt;
}

/** Splits the sorted groups into W12 shelves. Ready is newest arrival first; the others keep the sort. */
export function watchlistShelves(groups: WatchlistGroups, nowEpochSec: number): WatchlistShelves {
  const ready: MediaItem[] = [];
  const onServer: MediaItem[] = [];
  for (const item of groups.ready) (arrivedFromWatchlist(item, nowEpochSec) ? ready : onServer).push(item);
  ready.sort((a, b) => (b.libraryAddedAt ?? 0) - (a.libraryAddedAt ?? 0));
  return { ready, onItsWay: [...groups.waiting, ...groups.unknown], onServer };
}

/** "Arrived today", "Arrived Tuesday", "Arrived 3 Dec" on a Ready card. */
export function arrivedLine(item: MediaItem, nowEpochSec: number, utc = false): string | null {
  const added = item.libraryAddedAt;
  if (added == null || added <= 0) return null;
  return watchlistCopy.arrived(dayLabel(added * 1000, nowEpochSec * 1000, utc));
}

/** The two short lines under an On its way poster: a status in its tone, and a quiet detail. */
export interface WatchlistStatus {
  label: string;
  detail: string | null;
  tone: ListTone;
  progress: number | null;
}

/** Most useful state first, for a show with several downloads. */
const STATUS_ORDER: readonly DownloadState[] = [
  'downloading', 'importing', 'paused', 'queued', 'ready', 'requested', 'searching', 'failed',
];

/** The download that speaks for this title, if the relay has one. */
export function downloadFor(item: MediaItem, downloads: readonly DownloadItem[]): DownloadItem | null {
  let best: DownloadItem | null = null;
  for (const download of downloads) {
    if (!downloadMatches(download, item)) continue;
    if (!best || STATUS_ORDER.indexOf(download.state) < STATUS_ORDER.indexOf(best.state)) best = download;
  }
  return best;
}

const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];

/** Release day as yyyy-mm-dd, if known. */
function releaseDay(item: MediaItem): string | null {
  const raw = item.originallyAvailableAt?.slice(0, 10);
  return raw && /^\d{4}-\d{2}-\d{2}$/.test(raw) ? raw : null;
}

function todayIso(nowMs: number, utc: boolean): string {
  const date = new Date(nowMs);
  const y = utc ? date.getUTCFullYear() : date.getFullYear();
  const m = (utc ? date.getUTCMonth() : date.getMonth()) + 1;
  const d = utc ? date.getUTCDate() : date.getDate();
  return `${y}-${String(m).padStart(2, '0')}-${String(d).padStart(2, '0')}`;
}

const result = (label: string, tone: ListTone, detail: string | null = null, progress: number | null = null): WatchlistStatus =>
  ({ label, detail, tone, progress });

/**
 * Live state of a title still coming, in words: "42%" with "12 min left", "Approval", "Searching",
 * "Not out yet" with its date, "In queue". Without relay data it says it is waiting.
 */
export function watchlistStatus(item: MediaItem, download: DownloadItem | null, nowMs: number, utc = false): WatchlistStatus {
  if (!download) {
    if (item.availability.kind === 'unknown') return result(watchlistCopy.checking, 'wait', watchlistCopy.yourServer);
    const released = releaseDay(item);
    if (released && released > todayIso(nowMs, utc)) {
      const [, m, d] = released.split('-').map(Number);
      return result(watchlistCopy.notOutYet, 'wait', watchlistCopy.out(`${d} ${MONTHS[(m ?? 1) - 1] ?? ''}`));
    }
    return result(watchlistCopy.waiting, 'wait', watchlistCopy.notFoundYet);
  }
  const percent = Math.min(100, Math.max(0, Math.round(download.progress ?? 0)));
  switch (download.state) {
    case 'downloading':
      return download.message
        ? result(watchlistCopy.stalled, 'wait', watchlistCopy.at(percent), percent / 100)
        : result(`${percent}%`, 'progress', eta(download.etaSeconds), percent / 100);
    case 'paused':
      return result(watchlistCopy.paused, 'wait', watchlistCopy.at(percent), percent / 100);
    case 'queued':
      return result(watchlistCopy.inQueue, 'wait');
    case 'importing':
      return result(watchlistCopy.moving, 'progress', watchlistCopy.toPlex);
    case 'ready':
      return result(watchlistCopy.arriving, 'ready', watchlistCopy.almostHere);
    case 'requested':
      return result(watchlistCopy.approval, 'wait',
        download.requestedAtMs != null ? watchlistCopy.asked(dayLabel(download.requestedAtMs, nowMs, utc)) : null);
    case 'searching':
      return result(watchlistCopy.searching, 'wait', watchlistCopy.noCopyYet);
    case 'failed':
      return result(watchlistCopy.failed, 'fail', download.message);
  }
}

function eta(etaSeconds: number | null): string | null {
  if (etaSeconds == null || etaSeconds <= 0) return null;
  if (etaSeconds < 60) return watchlistCopy.underAMinute;
  return formatTimeLeft(etaSeconds * 1000);
}
