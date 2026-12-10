import { isItemEpisode, isItemSeason, itemDetailRatingKey, itemLibraryRatingKey, type MediaItem } from '../../data/plexModels';
import { ROW_CONTINUE_WATCHING, ROW_ON_DECK, ROW_RECENTLY_ADDED } from '../../data/plexServerApi';
import type { TitleEntry } from '../../nav/routes';
import { formatEpisodeCode, formatRating, formatRuntime, formatTimeLeft } from '../kit/vocabulary';
import { homeCopy } from './homeCopy';
import { isAddedWithinLast7Days, ROW_TRENDING, ROW_YOUR_WATCHLIST, type HomeRow } from './homeRows';

/** One card in the H1 Tonight band: the resume card (first, large) or a pick with a reason line. */
export interface BandCard {
  id: string;
  item: MediaItem;
  playKey: string | null;
  detailEntry: TitleEntry;
  reason: string;
  resume: boolean;
}

export interface TonightBand {
  cards: BandCard[];
}

export const BAND_SIZE = 5;
export const BAND_RESUME_FOCUS_KEY = 'resume';
export const emptyBand: TonightBand = { cards: [] };

export function bandResume(band: TonightBand): BandCard | null {
  const first = band.cards[0];
  return first?.resume ? first : null;
}

export function playableKey(item: MediaItem): string | null {
  return item.type === 'episode' || item.type === 'movie' ? itemLibraryRatingKey(item) : null;
}

export function homeEpisodeCode(item: MediaItem): string | null {
  return item.type === 'episode' ? formatEpisodeCode(item.seasonNumber, item.episodeNumber) : null;
}

export function homeTimeLeft(item: MediaItem): string | null {
  return item.viewOffsetMs > 0 ? formatTimeLeft(item.durationMs - item.viewOffsetMs) : null;
}

function bandCard(item: MediaItem, reason: string, resume: boolean): BandCard {
  const key = itemDetailRatingKey(item);
  const localKey = itemLibraryRatingKey(item) ?? item.ratingKey;
  const detailEntry: TitleEntry = {
    key,
    episodeKey: isItemEpisode(item) ? localKey : undefined,
    seasonKey: isItemSeason(item) && key !== localKey ? localKey : undefined,
  };
  return { id: key, item, playKey: playableKey(item), detailEntry, reason, resume };
}

/**
 * Builds the Tonight band from the assembled Home rows (same rule as TV `tonightBand`).
 * The resume card is the first Continue Watching title (else the first On Deck one); the row then
 * leaves it out (`withoutBandResume`). Picks, each with a reason: a watchlist title that arrived
 * this week, new on your server, then trending and on your server. Only titles on your server with
 * artwork; never the resume title.
 */
export function tonightBand(rows: readonly HomeRow[], nowEpochSec: number): TonightBand {
  const items = (id: string) => {
    const row = rows.find((candidate) => candidate.id === id);
    return row?.type === 'media' ? row.row.items : [];
  };
  const pickable = (item: MediaItem) => Boolean(item.artPath && itemLibraryRatingKey(item));
  const resumeItem = [...items(ROW_CONTINUE_WATCHING), ...items(ROW_ON_DECK)]
    .find((item) => itemLibraryRatingKey(item));
  const arrived = items(ROW_YOUR_WATCHLIST)
    .filter((item) => pickable(item) && isAddedWithinLast7Days(item.libraryAddedAt, nowEpochSec)
      && (item.libraryAddedAt ?? 0) <= nowEpochSec)
    .sort((a, b) => (b.libraryAddedAt ?? 0) - (a.libraryAddedAt ?? 0))
    .slice(0, 1);
  const recent = items(ROW_RECENTLY_ADDED).filter(pickable).slice(0, 3);
  const trending = items(ROW_TRENDING)
    .filter((item) => item.guid?.startsWith('plex://') && pickable(item)).slice(0, 2);
  const candidates = [
    ...(resumeItem ? [bandCard(resumeItem, homeCopy.bandContinue, true)] : []),
    ...arrived.map((item) => bandCard(item, homeCopy.reasonArrived, false)),
    ...recent.map((item) => bandCard(item, homeCopy.reasonNew, false)),
    ...trending.map((item) => bandCard(item, homeCopy.reasonTrending, false)),
  ];
  const seen = new Set<string>();
  const cards = candidates.filter((card) => !seen.has(card.id) && Boolean(seen.add(card.id)));
  return { cards: cards.slice(0, BAND_SIZE) };
}

/** Drops the band's resume title from its source row, and the row when that empties it. */
export function withoutBandResume(rows: readonly HomeRow[], band: TonightBand): HomeRow[] {
  const resume = bandResume(band)?.item;
  if (!resume) return [...rows];
  const sourceId = [ROW_CONTINUE_WATCHING, ROW_ON_DECK].find((id) => {
    const row = rows.find((candidate) => candidate.id === id);
    return row?.type === 'media' && row.row.items[0]?.ratingKey === resume.ratingKey;
  });
  if (!sourceId) return [...rows];
  return rows.flatMap((row) => {
    if (row.id !== sourceId || row.type !== 'media') return [row];
    const rest = row.row.items.slice(1);
    return rest.length === 0 ? [] : [{ ...row, row: { ...row.row, items: rest } }];
  });
}

/** Band focus keys: every band card is one focus stop (Enter plays, the options key opens more). */
export function bandFocusKey(card: BandCard): string {
  return card.resume ? BAND_RESUME_FOCUS_KEY : `pick-${card.id}`;
}

const ART_STEP_PX = 80;
const ART_MAX = { width: 1920, height: 1080 };
/** The resume card is this many picks wide; 1.25 + 4 picks fill the safe width (5 to 6 per screen). */
export const BAND_RESUME_SHARE = 1.25;
const BAND_SLOTS = BAND_RESUME_SHARE + 4;

/**
 * Pixel size to request for a band card's art, mirroring home.css: at TV layout (641 css px and up)
 * five small 16:9 cards (the resume card 1.25 wide) fill the safe width; phones show about 2.4 cards.
 * Rounded up to 80 px steps so a resize rarely refetches.
 */
export function bandArtSize(viewportWidth: number, resume: boolean, dpr = 1): { width: number; height: number } {
  let pick: number;
  if (viewportWidth <= 640) {
    pick = viewportWidth * 0.4;
  } else {
    const unit = viewportWidth >= 960 ? Math.min(1.25, Math.max(1, viewportWidth / 960)) : 1;
    const safe = viewportWidth >= 960 ? 48 * unit : 28;
    pick = (viewportWidth - safe * 2 - 16 * unit * 4) / BAND_SLOTS;
  }
  const width = resume ? pick * BAND_RESUME_SHARE : pick;
  const step = (value: number, max: number) =>
    Math.min(max, Math.max(ART_STEP_PX, Math.ceil((value * dpr) / ART_STEP_PX) * ART_STEP_PX));
  return { width: step(width, ART_MAX.width), height: step((width * 9) / 16, ART_MAX.height) };
}

/** What the Home hero shows for the focused card (Google TV style header, owner feedback on 1.0.12). */
export interface HomeHero {
  item: MediaItem;
  /** Why it is here (the band reason or the row title), drawn in coral before `line`. */
  reason: string | null;
  line: string;
  synopsis: string | null;
  /** Non-focusable OK / hold hints, only for band cards. */
  hint: 'pick' | 'resume' | null;
}

export function heroArtPath(hero: HomeHero): string | null {
  return hero.item.artPath || hero.item.landscapePath || null;
}

/** Hero line: the resume line for a started title, else episode code, year, runtime and rating. */
export function heroLine(item: MediaItem): string {
  if (item.viewOffsetMs > 0) return bandResumeLine(item);
  const rating = formatRating(item.audienceRatingImage, item.audienceRating) ?? formatRating(item.ratingImage, item.rating);
  return [
    homeEpisodeCode(item),
    item.year && item.year > 0 ? String(item.year) : null,
    item.type === 'movie' ? formatRuntime(item.durationMs) : null,
    rating?.valueText ?? null,
  ].filter(Boolean).join(' · ');
}

export function homeHero(item: MediaItem, reason: string | null, hint: HomeHero['hint'] = null): HomeHero {
  const synopsis = item.summary.trim() || item.tagline?.trim() || null;
  return { item, reason, line: heroLine(item), synopsis, hint };
}

export function bandHero(card: BandCard): HomeHero {
  return homeHero(card.item, card.resume ? null : card.reason, card.resume ? 'resume' : 'pick');
}

/**
 * Heroes for every focusable Home card, by focus id: band cards and media row cards. Genre tiles
 * have none (the hero keeps what it showed); the Downloading row resolves its match at focus time.
 */
export function homeHeroes(
  band: TonightBand,
  rows: readonly HomeRow[],
  focusId: (rowId: string, key: string) => string,
): Map<string, HomeHero> {
  const map = new Map<string, HomeHero>();
  for (const card of band.cards) map.set(focusId('band', bandFocusKey(card)), bandHero(card));
  for (const row of rows) {
    if (row.type !== 'media') continue;
    for (const item of row.row.items) {
      const id = focusId(row.id, item.ratingKey);
      if (!map.has(id)) map.set(id, homeHero(item, row.title));
    }
  }
  return map;
}

/** Meta line on a pick: "2025 · 2h 7m · 88%". */
export function bandMetaLine(year: number | null | undefined, runtime: string | null, rating: string | null): string {
  return [year && year > 0 ? String(year) : null, runtime, rating].filter(Boolean).join(' · ');
}

/** Resume line on the resume card: "Resume · 2h 43m left", "Resume S1 E4 · 20m left". */
export function bandResumeLine(item: MediaItem): string {
  const verb = item.viewOffsetMs > 0 ? homeCopy.resume : homeCopy.play;
  const code = homeEpisodeCode(item);
  const action = code ? `${verb} ${code}` : verb;
  const left = homeTimeLeft(item);
  return left ? `${action} · ${left}` : action;
}
