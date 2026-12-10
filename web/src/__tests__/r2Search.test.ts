import { describe, expect, it } from 'vitest';
import {
  inLibrary,
  metadataToMediaItem,
  NOT_IN_LIBRARY,
  type MediaItem,
  type PlexMetadataDto,
} from '../data/plexModels';
import {
  applySearchKey,
  bestMatchAction,
  didYouMean,
  isLastSearchKeyColumn,
  layoutSearchResults,
  SEARCH_KEY_COLUMNS,
  SEARCH_KEY_ROWS,
  SEARCH_QUERY_MAX,
  searchResultsDimmed,
} from '../ui/search/searchResults';

function item(key: string, title: string, opts: { type?: string; lib?: boolean; offset?: number } = {}): MediaItem {
  const { type = 'movie', lib = true, offset = 0 } = opts;
  const dto: PlexMetadataDto = {
    ratingKey: key,
    key: `/library/metadata/${key}`,
    type,
    title,
    duration: 166 * 60_000,
    viewOffset: offset,
    genres: [],
    media: [],
  };
  return metadataToMediaItem(dto, lib ? inLibrary(key) : NOT_IN_LIBRARY);
}

const keys = Object.fromEntries(SEARCH_KEY_ROWS.flat().map((k) => [k.id, k]));

describe('R2 SEARCH (S1 keyboard beside results, S2 best match first)', () => {
  it('lays the letter grid out in 6 columns with a wide action row', () => {
    for (const row of SEARCH_KEY_ROWS) {
      expect(row.reduce((sum, k) => sum + k.span, 0)).toBe(SEARCH_KEY_COLUMNS);
    }
    expect(SEARCH_KEY_ROWS[0]!.map((k) => k.id).join('')).toBe('abcdef');
    expect(SEARCH_KEY_ROWS[SEARCH_KEY_ROWS.length - 1]!.map((k) => k.kind)).toEqual(['space', 'delete', 'clear']);
    expect(isLastSearchKeyColumn('f')).toBe(true);
    expect(isLastSearchKeyColumn('a')).toBe(false);
    expect(isLastSearchKeyColumn('clear')).toBe(true);
  });

  it('edits the query with keys', () => {
    expect(applySearchKey('du', keys.n!)).toBe('dun');
    expect(applySearchKey('dun', keys.delete!)).toBe('du');
    expect(applySearchKey('', keys.delete!)).toBe('');
    expect(applySearchKey('dune', keys.clear!)).toBe('');
    expect(applySearchKey('', keys.space!)).toBe('');
    expect(applySearchKey('top', keys.space!)).toBe('top ');
    expect(applySearchKey('top ', keys.space!)).toBe('top ');
    const full = 'x'.repeat(SEARCH_QUERY_MAX);
    expect(applySearchKey(full, keys.a!)).toBe(full);
  });

  it('picks the best match on your server first: in progress, then exact, then top', () => {
    const dune = item('1', 'Dune');
    const partTwo = item('2', 'Dune: Part Two', { offset: 300_000 });
    const catalogDune = item('9', 'Dune', { lib: false });

    const withProgress = layoutSearchResults('dune', [dune, partTwo], [catalogDune]);
    expect(withProgress.best?.ratingKey).toBe('2');
    expect(withProgress.server.map((i) => i.ratingKey)).toEqual(['1']);
    expect(withProgress.catalog.map((i) => i.ratingKey)).toEqual(['9']);

    expect(layoutSearchResults('dune', [item('3', 'Dune Drifter'), dune], []).best?.ratingKey).toBe('1');

    const catalogOnly = layoutSearchResults('dune', [], [item('8', 'Dune Messiah', { lib: false }), catalogDune]);
    expect(catalogOnly.best?.ratingKey).toBe('9');
    expect(catalogOnly.catalog.map((i) => i.ratingKey)).toEqual(['8']);

    expect(layoutSearchResults('x', [], []).best).toBeNull();
  });

  it('resumes, plays or opens from the best match', () => {
    const resume = bestMatchAction(item('2', 'Dune: Part Two', { offset: 300_000 }));
    expect(resume.kind).toBe('resume');
    expect(resume.playKey).toBe('2');
    expect(resume.sublabel).toMatch(/left$/);

    const play = bestMatchAction(item('1', 'Dune'));
    expect(play.kind).toBe('play');
    expect(play.sublabel).toBe('2h 46m');

    expect(bestMatchAction(item('5', 'Severance', { type: 'show' })).kind).toBe('episodes');
    const catalog = bestMatchAction(item('9', 'Dune', { lib: false }));
    expect(catalog.kind).toBe('details');
    expect(catalog.playKey).toBeNull();
  });

  it('dims results while they belong to an older query', () => {
    expect(searchResultsDimmed('dun', 'du', false)).toBe(true);
    expect(searchResultsDimmed('dune', 'dune', true)).toBe(true);
    expect(searchResultsDimmed('dune', 'Dune', false)).toBe(false);
    expect(searchResultsDimmed('', 'dune', true)).toBe(false);
  });

  it('suggests a close search for a typo', () => {
    expect(didYouMean('dnue', ['below deck', 'Dune', 'severance'])).toBe('dune');
    expect(didYouMean('dune', ['dune'])).toBeNull();
    expect(didYouMean('zz', ['zzz'])).toBeNull();
    expect(didYouMean('qwerty', ['dune', 'heathers'])).toBeNull();
  });
});
