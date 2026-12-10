import { describe, expect, it } from 'vitest';
import { nearChapterBreaks, playerMoreItems, previewStart, trackSegments } from '../ui/player/playerLayout';
import { PlayerCopy } from '../ui/player/playerCopy';

const minute = 60_000;

describe('R2 player P12', () => {
  it('draws chapter gaps only near the playhead', () => {
    const starts = [0, 5, 20, 34, 36, 90, 120].map((m) => m * minute);
    expect(nearChapterBreaks(starts, 21 * minute, 120 * minute)).toEqual([20 * minute, 34 * minute, 36 * minute]);
    expect(nearChapterBreaks(starts, 21 * minute, 0)).toEqual([]);
    expect(nearChapterBreaks(starts, 0, 120 * minute)).toEqual([5 * minute]);
    expect(trackSegments([20, 34], 120)).toEqual([[0, 20], [20, 34], [34, 120]]);
  });

  it('puts what the title lacks out of More, Volume stays on web', () => {
    expect(playerMoreItems(false, false)).toEqual(['quality', 'info', 'volume', 'start-over']);
    expect(playerMoreItems(true, true)).toEqual(['chapters', 'episodes', 'quality', 'info', 'volume', 'start-over']);
  });

  it('keeps the preview frame inside the bar', () => {
    expect(previewStart(0.05, 864, 400)).toBe(0);
    expect(previewStart(0.5, 864, 400)).toBe(232);
    expect(previewStart(0.98, 864, 400)).toBe(464);
  });

  it('uses the same copy as TV', () => {
    expect(PlayerCopy.holding(1, 2)).toBe('Holding Right · 2x');
    expect(PlayerCopy.upNextLine('S1 E5')).toBe('Up next · S1 E5');
    expect(PlayerCopy.stillWatchingBody(4, 'Below Deck')).toBe("You've watched 4 episodes of Below Deck in a row.");
  });
});
