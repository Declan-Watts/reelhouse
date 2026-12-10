import { describe, expect, it } from 'vitest';
import type { PlexMetadataDto } from '../data/plexModels';
import type { PlexSeason } from '../data/plexShow';
import { TitleCopy } from '../ui/detail/titleCopy';
import {
  crewLine,
  episodeRowInfo,
  seasonChipLabel,
  seasonChipLabelFor,
  splitDetailColumns,
  TITLE_TAB_LABELS,
  titleDetailRows,
} from '../ui/detail/titleLogic';

function md(opts: Partial<PlexMetadataDto>): PlexMetadataDto {
  return { ratingKey: 'k', key: '/library/metadata/k', type: 'movie', title: 'T', genres: [], media: [], ...opts };
}

function episode(key: string, index: number, opts: Partial<PlexMetadataDto> = {}): PlexMetadataDto {
  return md({ ratingKey: key, type: 'episode', title: `Episode ${index}`, parentIndex: 1, index, duration: 43 * 60_000, ...opts });
}

describe('Round 2 Title: T2 switching pane and T3 episode list', () => {
  it('season chips show the short name and watched count', () => {
    expect(seasonChipLabelFor(1, 'Season 1', 3, 13)).toBe('S1 · 3/13');
    expect(seasonChipLabelFor(0, 'Specials', 0, 3)).toBe('Specials · 0/3');
    expect(seasonChipLabelFor(2, 'Season 2', 0, 0)).toBe('S2');
    expect(seasonChipLabelFor(4, 'Season 4', 9, 5)).toBe('S4 · 5/5');
    const season: PlexSeason = {
      metadata: md({ ratingKey: 's1', type: 'season', index: 1, leafCount: 13, viewedLeafCount: 3 }),
      episodes: [],
    };
    expect(seasonChipLabel(season)).toBe('S1 · 3/13');
  });

  it('episode rows say time left, Watched and Up next', () => {
    const watched = episodeRowInfo(episode('e3', 3, { viewCount: 1 }), 'e4');
    expect(watched).toMatchObject({ title: '3. Episode 3', meta: '43 min', status: 'watched', progress: 0 });

    const upNext = episodeRowInfo(episode('e4', 4, { viewOffset: 6 * 60_000, duration: 54 * 60_000 }), 'e4');
    expect(upNext.meta).toBe('48 min left');
    expect(upNext.status).toBe('upNext');
    expect(upNext.progress).toBeGreaterThan(0.1);
    expect(upNext.progress).toBeLessThan(0.12);

    expect(episodeRowInfo(episode('e5', 5), 'e4').status).toBe('none');
  });

  it('details split into two columns, the left one taking the odd row', () => {
    const movie = md({
      originallyAvailableAt: '2026-03-20',
      duration: 157 * 60_000,
      contentRating: 'PG-13',
      genres: [{ tag: 'Science fiction' }, { tag: 'Adventure' }],
      directors: [{ tag: 'Phil Lord' }, { tag: 'Christopher Miller' }],
    });
    const rows = titleDetailRows(movie, TitleCopy.NOT_ON_SERVER_WHERE);
    expect(rows.map((r) => r.label)).toEqual([
      TitleCopy.RELEASED,
      TitleCopy.RUNTIME,
      TitleCopy.RATING,
      TitleCopy.GENRES,
      TitleCopy.DIRECTORS,
      TitleCopy.WHERE,
    ]);
    const [left, right] = splitDetailColumns([...rows, { label: 'x', value: 'y' }]);
    expect(left).toHaveLength(4);
    expect(right).toHaveLength(3);
  });

  it('shows have no runtime row; the crew line stays short', () => {
    const show = md({
      type: 'show',
      duration: 40 * 60_000,
      studio: 'Bravo',
      writers: [{ tag: 'A' }, { tag: 'B' }, { tag: 'C' }],
    });
    expect(titleDetailRows(show).some((r) => r.label === TitleCopy.RUNTIME)).toBe(false);
    expect(crewLine(show)).toEqual([
      { label: TitleCopy.WRITERS, value: 'A, B' },
      { label: TitleCopy.STUDIO, value: 'Bravo' },
    ]);
  });

  it('uses the same tab words as TV', () => {
    expect(TITLE_TAB_LABELS.cast).toBe('Cast and crew');
  });
});
