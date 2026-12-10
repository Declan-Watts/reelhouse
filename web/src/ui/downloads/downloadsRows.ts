/** W12 Downloads rows and status words. Mirrors app/.../ui/downloads/DownloadsRows.kt. */
import { downloadTitleKey, type DownloadGroup, type DownloadItem, type DownloadSection } from '../../data/downloads';
import { Vocabulary, formatEpisodeCode, formatSeasonName, formatTimeLeft } from '../kit/vocabulary';
import { downloadsCopy } from './downloadsCopy';

/** Status meaning in W12 lists: coral while bytes move, amber waiting, cream ready, soft red failed. */
export type ListTone = 'progress' | 'wait' | 'ready' | 'fail';

export interface DownloadStatus {
  label: string;
  extra: string | null;
  tone: ListTone;
  /** 0..1 while bytes move (or paused part way); null hides the bar. */
  progress: number | null;
}

const status = (label: string, tone: ListTone, extra: string | null = null, progress: number | null = null): DownloadStatus =>
  ({ label, extra, tone, progress });

function etaLine(etaSeconds: number | null): string | null {
  if (etaSeconds == null || etaSeconds <= 0) return null;
  if (etaSeconds < 60) return downloadsCopy.lessThanAMinute;
  const left = formatTimeLeft(etaSeconds * 1000);
  return left ? `about ${left}` : null;
}

export function downloadStatus(item: DownloadItem): DownloadStatus {
  const percent = Math.min(100, Math.max(0, Math.round(item.progress ?? 0)));
  const fraction = percent / 100;
  switch (item.state) {
    case 'downloading':
      return item.message
        ? status(`Stalled at ${percent}%`, 'wait', null, fraction)
        : status(`Downloading ${percent}%`, 'progress', etaLine(item.etaSeconds), fraction);
    case 'paused':
      return status(`Paused at ${percent}%`, 'wait', null, fraction);
    case 'queued':
      return status(Vocabulary.DOWNLOAD_QUEUED, 'wait');
    case 'importing':
      return status(Vocabulary.DOWNLOAD_MOVING, 'progress',
        item.progress != null ? `${percent}%` : null, item.progress != null ? fraction : null);
    case 'requested':
      return status(Vocabulary.DOWNLOAD_WAITING_APPROVAL, 'wait');
    case 'searching':
      return status(Vocabulary.DOWNLOAD_SEARCHING, 'wait');
    case 'ready':
      return status(Vocabulary.DOWNLOAD_READY, 'ready');
    case 'failed':
      return status(item.message ?? downloadsCopy.downloadFailed, 'fail');
  }
}

const WEEKDAYS = ['Sunday', 'Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday'];
const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];

/** Calendar day of [ms] in local time, or UTC when [utc] (tests). */
function dayParts(ms: number, utc: boolean): { y: number; m: number; d: number; wd: number } {
  const date = new Date(ms);
  return utc
    ? { y: date.getUTCFullYear(), m: date.getUTCMonth(), d: date.getUTCDate(), wd: date.getUTCDay() }
    : { y: date.getFullYear(), m: date.getMonth(), d: date.getDate(), wd: date.getDay() };
}

/** "today", "yesterday", a weekday within the week, else "3 Dec". */
export function dayLabel(atMs: number, nowMs: number, utc = false): string {
  const at = dayParts(atMs, utc);
  const now = dayParts(nowMs, utc);
  const days = Math.round((Date.UTC(now.y, now.m, now.d) - Date.UTC(at.y, at.m, at.d)) / 86_400_000);
  if (days === 0) return 'today';
  if (days === 1) return 'yesterday';
  if (days >= 2 && days <= 6) return WEEKDAYS[at.wd] ?? '';
  return `${at.d} ${MONTHS[at.m] ?? ''}`;
}

/**
 * One W12 row: a film, or one show's downloads in the same state group ("6 episodes"). [items] keep
 * the screen order; the first one leads (its status and artwork stand for the row).
 */
export interface DownloadRow {
  key: string;
  yours: boolean;
  group: DownloadGroup;
  titleKey: string;
  items: DownloadItem[];
}

export const rowLead = (row: DownloadRow): DownloadItem => row.items[0]!;
export const rowGrouped = (row: DownloadRow): boolean => row.items.length > 1;

const sectionPrefix = (yours: boolean) => (yours ? 'yours' : 'others');

/** Rows for a section's groups: one per title and state group, in the section's order. */
export function downloadRows(section: DownloadSection): DownloadRow[] {
  const prefix = sectionPrefix(section.yours);
  const rows: DownloadRow[] = [];
  for (const group of section.groups) {
    const byTitle = new Map<string, DownloadItem[]>();
    for (const item of group.items) {
      const key = downloadTitleKey(item);
      const list = byTitle.get(key);
      if (list) list.push(item);
      else byTitle.set(key, [item]);
    }
    for (const [titleKey, items] of byTitle) {
      rows.push({ key: `${prefix}:${titleKey}:${group.group}`, yours: section.yours, group: group.group, titleKey, items });
    }
  }
  return rows;
}

/**
 * Keeps rows where they were while the screen is open (W12: rows never move under the remote).
 * A row keeps its old place by key, or the place of the same title's old row (its state changed);
 * new rows follow in their own order. [previousKeys] empty means first load: the given order wins.
 */
export function keepRowOrder(previousKeys: readonly string[], rows: readonly DownloadRow[]): DownloadRow[] {
  if (previousKeys.length === 0) return [...rows];
  const place = (row: DownloadRow): number => {
    const exact = previousKeys.indexOf(row.key);
    if (exact >= 0) return exact;
    const sameTitle = `${sectionPrefix(row.yours)}:${row.titleKey}:`;
    const moved = previousKeys.findIndex((key) => key.startsWith(sameTitle));
    return moved >= 0 ? moved : Number.MAX_SAFE_INTEGER;
  };
  // Array.prototype.sort is stable, so new rows keep their relative order at the end.
  return rows.map((row) => ({ row, at: place(row) })).sort((a, b) => a.at - b.at).map(({ row }) => row);
}

/** Counts for the summary chips (W12 f3): downloads, not rows. Zero counts are left out. */
export interface DownloadsSummaryChip { count: number; label: string; tone: ListTone }

export function downloadsSummary(sections: readonly DownloadSection[]): DownloadsSummaryChip[] {
  const counts: Record<DownloadGroup, number> = { active: 0, moving: 0, ready: 0, failed: 0, looking: 0 };
  for (const section of sections) for (const group of section.groups) counts[group.group] += group.items.length;
  return ([
    { count: counts.active, label: downloadsCopy.summaryDownloading, tone: 'progress' },
    { count: counts.moving, label: downloadsCopy.summaryMoving, tone: 'progress' },
    { count: counts.ready, label: downloadsCopy.summaryReady, tone: 'ready' },
    { count: counts.failed, label: downloadsCopy.summaryFailed, tone: 'fail' },
    { count: counts.looking, label: downloadsCopy.summaryLooking, tone: 'wait' },
  ] satisfies DownloadsSummaryChip[]).filter((chip) => chip.count > 0);
}

/** Grey text after the title: "2025 · Movie", "S2 E7", "Season 1", or "6 episodes" for a group. */
export function downloadRowMeta(row: DownloadRow): string | null {
  if (rowGrouped(row)) {
    const n = row.items.length;
    if (row.items.every((item) => item.kind === 'episode')) return downloadsCopy.episodes(n);
    if (row.items.every((item) => item.kind === 'season')) return downloadsCopy.seasons(n);
    return downloadsCopy.downloads(n);
  }
  const item = rowLead(row);
  if (item.kind === 'movie') return [item.year != null ? String(item.year) : null, downloadsCopy.movie].filter(Boolean).join(' · ');
  if (item.kind === 'episode') return formatEpisodeCode(item.season, item.episode);
  return item.season != null ? formatSeasonName(item.season) : null;
}

/**
 * The quieter second line. A group lists its episodes ("S1 E3, E4, E9 and 6 more"); one episode
 * shows its name; your own single title says when you asked for it.
 */
export function downloadRowDetail(row: DownloadRow, nowMs: number, utc = false): string | null {
  if (rowGrouped(row)) return episodeList(row.items);
  const item = rowLead(row);
  if (item.episodeTitle) return item.episodeTitle;
  if (row.yours && item.requestedAtMs != null) return downloadsCopy.requested(dayLabel(item.requestedAtMs, nowMs, utc));
  return null;
}

const LIST_ALL_UP_TO = 6;
const LIST_FIRST = 3;

/** "S1 E3, E4, E9" (the season is said once per run), else "S5 E1, S3 E8, S3 E10 and 6 more". */
export function episodeList(items: readonly DownloadItem[]): string {
  const shown = items.length <= LIST_ALL_UP_TO ? items : items.slice(0, LIST_FIRST);
  let lastSeason: number | null = null;
  const codes: string[] = [];
  for (const item of shown) {
    let code: string | null;
    if (item.kind === 'season') code = item.season != null ? formatSeasonName(item.season) : null;
    else if (item.season != null && item.season === lastSeason && item.episode != null) code = `E${item.episode}`;
    else code = formatEpisodeCode(item.season, item.episode);
    lastSeason = item.kind === 'episode' ? item.season : null;
    if (code) codes.push(code);
  }
  const more = items.length - shown.length;
  const joined = codes.join(', ');
  return more > 0 ? `${joined} ${downloadsCopy.andMore(more)}` : joined;
}

/** A child line under an opened group: "S5 E1 · Live Free or Die". */
export function downloadChildTitle(item: DownloadItem): string {
  const code = item.kind === 'movie'
    ? (item.year != null ? String(item.year) : null)
    : item.kind === 'episode'
      ? formatEpisodeCode(item.season, item.episode)
      : item.season != null ? formatSeasonName(item.season) : null;
  return [code, item.episodeTitle].filter(Boolean).join(' · ') || item.title;
}

/** One line of the Downloads list. Only 'row', 'child' and 'looking' take focus. */
export type DownloadsEntry =
  | { kind: 'section'; key: string; title: string; count: number }
  | { kind: 'failed'; key: string; count: number; titles: number }
  | { kind: 'row'; key: string; row: DownloadRow; expanded: boolean }
  | { kind: 'child'; key: string; item: DownloadItem; parentKey: string }
  | { kind: 'looking'; key: string; count: number; expanded: boolean };

export const LOOKING_KEY = 'others:looking';

/**
 * Flattens the sections into list lines. Yours shows every row (your own requests are few and all
 * matter). Everyone else's searching and requested titles sit under one "Still looking" line. The
 * Failed group gets a header with its count. [order] is the remembered row order (see keepRowOrder).
 */
export function downloadsEntries(
  sections: readonly DownloadSection[],
  order: readonly string[],
  expandedRows: ReadonlySet<string>,
  lookingExpanded: boolean,
): DownloadsEntry[] {
  const entries: DownloadsEntry[] = [];
  const addRow = (row: DownloadRow) => {
    const open = expandedRows.has(row.key) && rowGrouped(row);
    entries.push({ kind: 'row', key: row.key, row, expanded: open });
    if (open) for (const item of row.items) entries.push({ kind: 'child', key: `${row.key}|${item.id}`, item, parentKey: row.key });
  };
  for (const section of sections) {
    const rows = keepRowOrder(order, downloadRows(section));
    const prefix = sectionPrefix(section.yours);
    entries.push({
      kind: 'section',
      key: `section:${prefix}`,
      title: section.yours ? Vocabulary.DOWNLOADS_YOURS : Vocabulary.DOWNLOADS_EVERYONE_ELSE,
      count: section.groups.reduce((sum, group) => sum + group.items.length, 0),
    });
    const looking = section.yours ? [] : rows.filter((row) => row.group === 'looking');
    const listed = section.yours ? rows : rows.filter((row) => row.group !== 'looking');
    const failed = listed.filter((row) => row.group === 'failed');
    let failedHeader = false;
    for (const row of listed) {
      if (row.group === 'failed' && !failedHeader) {
        entries.push({ kind: 'failed', key: `failed:${prefix}`, count: failed.reduce((n, r) => n + r.items.length, 0), titles: failed.length });
        failedHeader = true;
      }
      addRow(row);
    }
    if (looking.length > 0) {
      entries.push({ kind: 'looking', key: LOOKING_KEY, count: looking.reduce((n, r) => n + r.items.length, 0), expanded: lookingExpanded });
      if (lookingExpanded) looking.forEach(addRow);
    }
  }
  return entries;
}

/** Keys of every row in list order, to remember for keepRowOrder. */
export function downloadsRowOrder(entries: readonly DownloadsEntry[]): string[] {
  return entries.filter((entry) => entry.kind === 'row').map((entry) => entry.key);
}

export function isFocusableEntry(entry: DownloadsEntry): boolean {
  return entry.kind === 'row' || entry.kind === 'child' || entry.kind === 'looking';
}

/** Where focus goes when Back closes the open groups: the parent row of a focused child, else itself. */
export function focusAfterCollapse(focusedKey: string | null, entries: readonly DownloadsEntry[]): string | null {
  const focused = entries.find((entry) => entry.key === focusedKey);
  if (!focused) return entries.find(isFocusableEntry)?.key ?? null;
  return focused.kind === 'child' ? focused.parentKey : focused.key;
}
