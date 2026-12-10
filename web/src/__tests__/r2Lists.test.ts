import { describe, expect, it } from 'vitest';
import type { DownloadItem, DownloadSection, DownloadState } from '../data/downloads';
import { inLibrary, NOT_IN_LIBRARY, UNKNOWN_AVAILABILITY, type MediaAvailability, type MediaItem } from '../data/plexModels';
import {
  dayLabel,
  downloadRowDetail,
  downloadRowMeta,
  downloadRows,
  downloadStatus,
  downloadsEntries,
  downloadsRowOrder,
  downloadsSummary,
  episodeList,
  focusAfterCollapse,
  keepRowOrder,
  rowGrouped,
  rowLead,
} from '../ui/downloads/downloadsRows';
import { arrivedFromWatchlist, downloadFor, shelvesTotal, watchlistShelves, watchlistStatus } from '../ui/watchlist/watchlistShelves';

/** Round 2 LISTS (W12): mirrors app/src/test/.../R2ListsTest.kt. */
const nowMs = 1_765_195_200_000; // Mon 8 Dec 2025 12:00 UTC
const nowSec = nowMs / 1000;
const day = 86_400;
const dayMs = day * 1000;

function dl(id: string, title: string, state: DownloadState, extra: Partial<DownloadItem> = {}): DownloadItem {
  return {
    id, kind: 'movie', title, state, year: null, season: null, episode: null, episodeTitle: null, tmdb: null,
    tvdb: null, imdb: null, progress: null, sizeBytes: null, sizeLeftBytes: null, etaSeconds: null, message: null,
    requestedBy: null, requestedAtMs: null, updatedAtMs: null, ...extra,
  };
}

function media(title: string, availability: MediaAvailability, extra: Partial<MediaItem> = {}): MediaItem {
  return {
    ratingKey: `k-${title}`, type: 'movie', title, showTitle: null, summary: '', year: null, contentRating: null,
    seasonNumber: null, episodeNumber: null, durationMs: 0, viewOffsetMs: 0, artPath: null, landscapePath: null,
    posterPath: null, grandparentRatingKey: null, guid: null, availability, onWatchlist: true, grandparentGuid: null,
    genres: [], libraryAddedAt: null, originallyAvailableAt: null, ...extra,
  };
}

const section = (yours: boolean, ...groups: Array<[DownloadSection['groups'][number]['group'], DownloadItem[]]>): DownloadSection =>
  ({ yours, groups: groups.map(([group, items]) => ({ group, items })) });

describe('W12 watchlist shelves', () => {
  it('puts titles that arrived after saving on Ready, newest first', () => {
    const lib = inLibrary('1');
    const arrivedOld = media('Severance', lib, { libraryAddedAt: nowSec - 5 * day, watchlistedAt: nowSec - 30 * day });
    const arrivedNew = media('Sinners', lib, { libraryAddedAt: nowSec - day, watchlistedAt: nowSec - 20 * day });
    const alreadyThere = media('Goodfellas', lib, { libraryAddedAt: nowSec - 2 * day, watchlistedAt: nowSec - day });
    const longAgo = media('Top Gun', lib, { libraryAddedAt: nowSec - 40 * day, watchlistedAt: nowSec - 60 * day });
    const waiting = media('Marty Supreme', NOT_IN_LIBRARY);
    const unknown = media('Weapons', UNKNOWN_AVAILABILITY);
    expect(arrivedFromWatchlist(arrivedNew, nowSec)).toBe(true);
    expect(arrivedFromWatchlist(alreadyThere, nowSec)).toBe(false);
    expect(arrivedFromWatchlist(longAgo, nowSec)).toBe(false);
    expect(arrivedFromWatchlist(waiting, nowSec)).toBe(false);

    const shelves = watchlistShelves(
      { ready: [arrivedOld, alreadyThere, arrivedNew, longAgo], waiting: [waiting], unknown: [unknown], hasTimestamps: true },
      nowSec,
    );
    expect(shelves.ready.map((i) => i.title)).toEqual(['Sinners', 'Severance']);
    expect(shelves.onItsWay.map((i) => i.title)).toEqual(['Marty Supreme', 'Weapons']);
    expect(shelves.onServer.map((i) => i.title)).toEqual(['Goodfellas', 'Top Gun']);
    expect(shelvesTotal(shelves)).toBe(6);
  });

  it('says the live state of a title on its way in words', () => {
    const missing = media('Marty Supreme', NOT_IN_LIBRARY);
    const best = downloadFor(missing, [
      dl('a', 'Marty Supreme', 'searching'),
      dl('b', 'Marty Supreme', 'downloading', { progress: 42, etaSeconds: 750 }),
      dl('c', 'Other', 'downloading', { progress: 10 }),
    ]);
    expect(best?.id).toBe('b');
    expect(watchlistStatus(missing, best, nowMs, true)).toEqual({ label: '42%', detail: '12 min left', tone: 'progress', progress: 0.42 });
    const asked = watchlistStatus(missing, dl('d', 'Marty Supreme', 'requested', { requestedAtMs: nowMs - dayMs }), nowMs, true);
    expect([asked.label, asked.detail]).toEqual(['Approval', 'asked yesterday']);
    expect(watchlistStatus(missing, null, nowMs, true).label).toBe('Waiting');
    const notOut = watchlistStatus(media('Dune 3', NOT_IN_LIBRARY, { originallyAvailableAt: '2025-12-18' }), null, nowMs, true);
    expect([notOut.label, notOut.detail]).toEqual(['Not out yet', 'out 18 Dec']);
    expect(watchlistStatus(media('X', UNKNOWN_AVAILABILITY), null, nowMs, true).label).toBe('Checking');
    expect(watchlistStatus(missing, dl('e', 'Marty Supreme', 'failed'), nowMs, true).tone).toBe('fail');
  });

  it('labels days naturally', () => {
    expect(dayLabel(nowMs, nowMs, true)).toBe('today');
    expect(dayLabel(nowMs - dayMs, nowMs, true)).toBe('yesterday');
    expect(dayLabel(nowMs - 2 * dayMs, nowMs, true)).toBe('Saturday');
    expect(dayLabel(nowMs - 7 * dayMs, nowMs, true)).toBe('1 Dec');
  });
});

const episode = (n: number, season = 1, state: DownloadState = 'ready') =>
  dl(`ep${season}-${n}`, 'Sakamoto Days', state, { kind: 'episode', season, episode: n, tmdb: 77 });

describe('W12 downloads rows', () => {
  it('groups a show into one row with its episodes listed', () => {
    const eps = [3, 4, 9, 10, 11, 12].map((n) => episode(n));
    const rows = downloadRows(section(false, ['ready', [...eps, dl('m', 'Marty Supreme', 'ready', { tmdb: 5 })]]));
    expect(rows).toHaveLength(2);
    expect(rowGrouped(rows[0]!)).toBe(true);
    expect(downloadRowMeta(rows[0]!)).toBe('6 episodes');
    expect(downloadRowDetail(rows[0]!, nowMs, true)).toBe('S1 E3, E4, E9, E10, E11, E12');
    expect(rowGrouped(rows[1]!)).toBe(false);
    expect(downloadRowMeta(rows[1]!)).toBe('Movie');
    const many = [episode(1, 5), episode(8, 3), episode(10, 3), ...[1, 2, 3, 4, 5, 6].map((n) => episode(n, 2))];
    expect(episodeList(many)).toBe('S5 E1, S3 E8, E10 and 6 more');
  });

  it('keeps rows in place while the screen is open', () => {
    const a = dl('a', 'Alpha', 'downloading', { tmdb: 1 });
    const b = dl('b', 'Bravo', 'downloading', { tmdb: 2 });
    const c = dl('c', 'Charlie', 'ready', { tmdb: 3 });
    const order = downloadRows(section(false, ['active', [a, b]], ['ready', [c]])).map((r) => r.key);
    const later = downloadRows(section(false, ['active', [b]], ['ready', [{ ...a, state: 'ready' }, c]]));
    expect(keepRowOrder(order, later).map((r) => rowLead(r).title)).toEqual(['Alpha', 'Bravo', 'Charlie']);
    expect(keepRowOrder([], later).map((r) => r.key)).toEqual(later.map((r) => r.key));
  });

  it('heads the failed group and collapses everyone else still looking', () => {
    const failed = [1, 2, 3].map((n) => dl(`f${n}`, 'Breaking Bad', 'failed',
      { kind: 'episode', season: 5, episode: n, message: 'Could not move to Plex', tmdb: 9 }));
    const sections = [
      section(true, ['looking', [dl('y', 'Marty Supreme', 'requested', { tmdb: 6 })]]),
      section(false, ['failed', failed], ['looking', [dl('l', 'Weapons', 'searching', { tmdb: 4 })]]),
    ];
    const closed = downloadsEntries(sections, [], new Set(), false);
    expect(closed.map((e) => e.key)).toEqual([
      'section:yours', 'yours:movie:tmdb:6:looking', 'section:others', 'failed:others', 'others:show:tmdb:9:failed', 'others:looking',
    ]);
    const header = closed.find((e) => e.kind === 'failed');
    expect(header && header.kind === 'failed' ? [header.count, header.titles] : null).toEqual([3, 1]);

    const groupKey = 'others:show:tmdb:9:failed';
    const open = downloadsEntries(sections, downloadsRowOrder(closed), new Set([groupKey]), true);
    const children = open.filter((e) => e.kind === 'child');
    expect(children).toHaveLength(3);
    expect(open.some((e) => e.kind === 'row' && rowLead(e.row).id === 'l')).toBe(true);
    expect(focusAfterCollapse(children[1]!.key, open)).toBe(groupKey);

    expect(downloadStatus(failed[0]!)).toEqual({ label: 'Could not move to Plex', extra: null, tone: 'fail', progress: null });
  });

  it('counts the summary by download and skips zeros', () => {
    const sections = [
      section(true, ['active', [dl('a', 'A', 'downloading')]]),
      section(false, ['active', [dl('b', 'B', 'paused')]], ['failed', [dl('c', 'C', 'failed'), dl('d', 'D', 'failed')]]),
    ];
    expect(downloadsSummary(sections).map((c) => [c.count, c.label])).toEqual([[2, 'downloading'], [2, 'failed']]);
    const downloading = downloadStatus(dl('x', 'X', 'downloading', { progress: 42, etaSeconds: 750 }));
    expect([downloading.label, downloading.extra]).toEqual(['Downloading 42%', 'about 12 min left']);
  });
});
