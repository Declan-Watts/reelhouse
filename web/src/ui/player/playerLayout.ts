/** Pure P12 layout rules shared with TV (PlayerInteraction.kt). */

/** Chapter starts drawn as gaps in the bar: only those within `windowMs` of the playhead. */
export function nearChapterBreaks(starts: readonly number[], head: number, duration: number, windowMs = 15 * 60_000): number[] {
  if (duration <= 0) return [];
  return [...new Set(starts.filter((start) => start > 0 && start < duration && Math.abs(start - head) <= windowMs))]
    .sort((a, b) => a - b);
}

export type PlayerMoreItem = 'chapters' | 'episodes' | 'quality' | 'info' | 'volume' | 'start-over';

/** What sits behind More: everything except Audio and subtitles and Next episode. Volume is web only. */
export function playerMoreItems(hasChapters: boolean, hasEpisodes: boolean): PlayerMoreItem[] {
  return (['chapters', 'episodes', 'quality', 'info', 'volume', 'start-over'] as const)
    .filter((item) => (item !== 'chapters' || hasChapters) && (item !== 'episodes' || hasEpisodes));
}

/** Bar segments [from, to] in ms, split at the nearby chapter breaks. */
export function trackSegments(breaks: readonly number[], duration: number): [number, number][] {
  const edges = [0, ...breaks, duration];
  return edges.slice(1).map((to, index) => [edges[index]!, to]);
}

/** Left edge of a preview frame that follows the playhead and never leaves the bar. */
export function previewStart(fraction: number, width: number, frame: number): number {
  return Math.max(0, Math.min(width - frame, Math.round(width * fraction - frame / 2)));
}
