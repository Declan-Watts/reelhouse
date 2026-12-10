import { isItemInLibrary, type MediaItem } from '../../data/plexModels';
import { formatTimeLeftMinutes } from '../kit/vocabulary';

export type CardBadgeKind = 'not_downloaded' | 'requested' | 'coming_soon' | 'new';

export interface CardBadge {
  readonly kind: CardBadgeKind;
  readonly label: string;
}

export const CARD_BADGES: Record<CardBadgeKind, CardBadge> = {
  not_downloaded: { kind: 'not_downloaded', label: 'Not downloaded' },
  requested: { kind: 'requested', label: 'Requested' },
  coming_soon: { kind: 'coming_soon', label: 'Coming soon' },
  new: { kind: 'new', label: 'New' },
};

/** Parse YYYY-MM-DD into a comparable UTC day number, or null if invalid. */
function parseIsoDateDay(dateStr: string): number | null {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(dateStr);
  if (!match) return null;
  const year = Number(match[1]);
  const month = Number(match[2]);
  const day = Number(match[3]);
  const utc = Date.UTC(year, month - 1, day);
  const check = new Date(utc);
  if (
    check.getUTCFullYear() !== year ||
    check.getUTCMonth() !== month - 1 ||
    check.getUTCDate() !== day
  ) {
    return null;
  }
  return Math.floor(utc / 86_400_000);
}

export function todayIsoDate(now: Date = new Date()): string {
  const year = now.getFullYear();
  const month = String(now.getMonth() + 1).padStart(2, '0');
  const day = String(now.getDate()).padStart(2, '0');
  return `${year}-${month}-${day}`;
}

/** Plex release dates look like "2026-03-18"; anything unparseable counts as released. */
export function isUnreleased(item: MediaItem, today: string = todayIsoDate()): boolean {
  const raw = item.originallyAvailableAt?.slice(0, 10);
  if (!raw) return false;
  const releaseDay = parseIsoDateDay(raw);
  const todayDay = parseIsoDateDay(today.slice(0, 10));
  if (releaseDay === null || todayDay === null) return false;
  return releaseDay > todayDay;
}

/** Badge for a card: nothing for library titles, otherwise requested, not released yet, or not downloaded. */
export function cardBadge(item: MediaItem, today: string = todayIsoDate()): CardBadge | null {
  if (isItemInLibrary(item)) return null;
  if (item.onWatchlist) return CARD_BADGES.requested;
  if (isUnreleased(item, today)) return CARD_BADGES.coming_soon;
  return CARD_BADGES.not_downloaded;
}

export function formatTimeLeftChip(minutesLeft: number): string {
  return formatTimeLeftMinutes(minutesLeft);
}
