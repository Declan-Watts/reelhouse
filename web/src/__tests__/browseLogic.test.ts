import { describe, expect, it } from 'vitest';
import { inLibrary, type LibrarySection, type MediaItem } from '../data/plexModels';
import type { GenreGroup, SavedBrowseState } from '../data/reelhouseContracts';
import { buildBrowseGridScrollKey } from '../ui/browse/browseSessionCache';
import {
  appendBrowsePage,
  applyFirstBrowsePage,
  availableSortOptions,
  barStateFromSaved,
  barStateFromSearchParams,
  barStateToSearchParams,
  coerceSortForCapabilities,
  effectiveUnwatched,
  failBrowseLoadMore,
  formatBrowseCount,
  formatBrowsePosterDisplay,
  formatGenresCount,
  INITIAL_BROWSE_BAR_STATE,
  isInCollectionDetail,
  isInGenreResults,
  normalizeFirstCharacters,
  reduceBrowseBar,
  resolveGenreGroup,
  resolveLetterJump,
  sortChipLabel,
  sortLabel,
  supportsAz,
  supportsSort,
  toLibraryQuery,
  toSavedBrowseState,
  type BrowseBarState,
} from '../ui/browse/browseState';

const sections: LibrarySection[] = [
  { id: '1', title: 'Movies', type: 'movie' },
  { id: '3', title: '4K Movies', type: 'movie' },
  { id: '2', title: 'TV Shows', type: 'show' },
];

function movie(
  key: string,
  overrides: Partial<MediaItem> = {},
): MediaItem {
  return {
    ratingKey: key,
    type: 'movie',
    title: `Movie ${key}`,
    showTitle: null,
    summary: '',
    year: 2024,
    contentRating: null,
    seasonNumber: null,
    episodeNumber: null,
    durationMs: 7_200_000,
    viewOffsetMs: 0,
    artPath: null,
    landscapePath: null,
    posterPath: `/poster/${key}`,
    grandparentRatingKey: null,
    guid: null,
    availability: inLibrary(key),
    onWatchlist: false,
    grandparentGuid: null,
    genres: [],
    libraryAddedAt: null,
    originallyAvailableAt: null,
    ...overrides,
  };
}

function show(key: string, overrides: Partial<MediaItem> = {}): MediaItem {
  return movie(key, {
    type: 'show',
    title: `Show ${key}`,
    year: 2016,
    durationMs: 0,
    viewedLeafCount: 0,
    leafCount: 192,
    childCount: 3,
    ...overrides,
  });
}

describe('Browse bar reducer & state', () => {
  it('opens on Genres by default and gates controls per view', () => {
    let state: BrowseBarState = { ...INITIAL_BROWSE_BAR_STATE, sectionId: '1' };
    expect(state.view).toBe('genres');
    expect(supportsSort(state)).toBe(false);
    expect(supportsAz(state)).toBe(false);

    state = reduceBrowseBar(state, { kind: 'selectView', view: 'all' });
    expect(state.view).toBe('all');
    expect(supportsSort(state)).toBe(true);
    expect(supportsAz(state)).toBe(true);
    expect(effectiveUnwatched(state)).toBe(false);

    state = reduceBrowseBar(state, { kind: 'selectView', view: 'unwatched' });
    expect(state.view).toBe('unwatched');
    expect(effectiveUnwatched(state)).toBe(true);
    expect(supportsSort(state)).toBe(true);
    expect(supportsAz(state)).toBe(true);

    state = reduceBrowseBar(state, { kind: 'selectView', view: 'collections' });
    expect(state.view).toBe('collections');
    expect(supportsSort(state)).toBe(false);
    expect(supportsAz(state)).toBe(false);
    expect(effectiveUnwatched(state)).toBe(false);
  });

  it('combines genre + sort + unwatched toggle and clears filters cleanly', () => {
    let state: BrowseBarState = { ...INITIAL_BROWSE_BAR_STATE, sectionId: '1' };
    state = reduceBrowseBar(state, { kind: 'openGenre', genreSlug: 'action-adventure', sectionId: '1' });
    expect(isInGenreResults(state)).toBe(true);
    expect(supportsSort(state)).toBe(true);
    expect(supportsAz(state)).toBe(true);
    expect(effectiveUnwatched(state)).toBe(false);

    state = reduceBrowseBar(state, { kind: 'toggleGenreUnwatched' });
    expect(effectiveUnwatched(state)).toBe(true);

    state = reduceBrowseBar(state, {
      kind: 'selectSort',
      sort: 'addedAt:desc',
      supportsCriticRating: true,
    });
    expect(state.sort).toBe('addedAt:desc');
    expect(supportsAz(state)).toBe(false);
    expect(toLibraryQuery(state, ['10', '11'])).toEqual({
      sort: 'addedAt:desc',
      unwatched: true,
      genreIds: ['10', '11'],
    });

    state = reduceBrowseBar(state, { kind: 'clearFilters' });
    expect(isInGenreResults(state)).toBe(true);
    expect(state.genreUnwatched).toBe(false);

    state = reduceBrowseBar(state, { kind: 'clearFilters' });
    expect(isInGenreResults(state)).toBe(false);
    expect(state.view).toBe('all');
  });

  it('keeps Collections free of Sort, Unwatched and A to Z', () => {
    let state: BrowseBarState = { ...INITIAL_BROWSE_BAR_STATE, sectionId: '1', view: 'collections' };
    state = reduceBrowseBar(state, {
      kind: 'openCollection',
      collectionKey: '11695',
      collectionTitle: 'Remove old movies',
    });
    expect(isInCollectionDetail(state)).toBe(true);
    expect(supportsSort(state)).toBe(false);
    expect(supportsAz(state)).toBe(false);
    expect(effectiveUnwatched(state)).toBe(false);

    const unchanged = reduceBrowseBar(state, {
      kind: 'selectSort',
      sort: 'addedAt:desc',
      supportsCriticRating: true,
    });
    expect(unchanged).toEqual(state);

    state = reduceBrowseBar(state, { kind: 'exitCollection' });
    expect(isInCollectionDetail(state)).toBe(false);
    expect(state.view).toBe('collections');
  });

  it('restores SavedBrowseState and URL params cleanly', () => {
    const saved: SavedBrowseState = {
      sectionId: '2',
      view: 'genres',
      sort: 'addedAt:desc',
      unwatched: true,
      genreSlug: 'drama',
      offset: 120,
      focusedKey: '999',
    };
    const restored = barStateFromSaved(saved, sections);
    expect(restored.sectionId).toBe('2');
    expect(restored.sort).toBe('addedAt:desc');
    expect(restored.genreSlug).toBe('drama');
    expect(restored.genreUnwatched).toBe(true);

    const reSaved = toSavedBrowseState(restored);
    expect(reSaved?.offset).toBe(0);
    expect(reSaved?.focusedKey).toBeUndefined();

    const params = barStateToSearchParams(restored, '1');
    const fromParams = barStateFromSearchParams(params, sections);
    expect(fromParams).toEqual({
      ...restored,
      collectionTitle: null,
    });
  });

  it('resolves merged GenreGroup by slug or any original tagId', () => {
    const groups: GenreGroup[] = [
      { label: 'Action & Adventure', slug: 'action-adventure', tagIds: ['401', '402'] },
      { label: 'Drama', slug: 'drama', tagIds: ['403'] },
    ];
    expect(resolveGenreGroup(groups, 'action-adventure')?.slug).toBe('action-adventure');
    expect(resolveGenreGroup(groups, '402')?.slug).toBe('action-adventure');
    expect(resolveGenreGroup(groups, 'unknown')).toBeNull();
  });
});

describe('Browse page append stop rules & mid-page failure', () => {
  it('deduplicates keys and stops on duplicate-only or final page', () => {
    const page0 = applyFirstBrowsePage({
      items: [movie('1'), movie('2'), movie('2')],
      totalSize: 5,
      nextOffset: 2,
    });
    expect(page0.items.map((i) => i.ratingKey)).toEqual(['1', '2']);
    expect(page0.totalSize).toBe(5);
    expect(page0.nextOffset).toBe(2);

    const page1 = appendBrowsePage(page0, {
      items: [movie('2'), movie('3'), movie('4')],
      totalSize: 5,
      nextOffset: 4,
    });
    expect(page1.items.map((i) => i.ratingKey)).toEqual(['1', '2', '3', '4']);
    expect(page1.nextOffset).toBe(4);

    // Duplicate-only page stops immediately (never loops).
    const dupPage = appendBrowsePage(page1, {
      items: [movie('3'), movie('4')],
      totalSize: 5,
      nextOffset: 6,
    });
    expect(dupPage.items.map((i) => i.ratingKey)).toEqual(['1', '2', '3', '4']);
    expect(dupPage.nextOffset).toBeNull();

    // Final page stops cleanly.
    const finalPage = appendBrowsePage(page1, {
      items: [movie('5')],
      totalSize: 5,
      nextOffset: null,
    });
    expect(finalPage.items.map((i) => i.ratingKey)).toEqual(['1', '2', '3', '4', '5']);
    expect(finalPage.nextOffset).toBeNull();
  });

  it('retains loaded cards on mid-page error and recovers cleanly on Retry append', () => {
    const page0 = applyFirstBrowsePage({
      items: [movie('1'), movie('2')],
      totalSize: 150,
      nextOffset: 60,
    });
    const failed = failBrowseLoadMore({ ...page0, loadingMore: true }, "Couldn't load more");
    expect(failed.items.map((i) => i.ratingKey)).toEqual(['1', '2']);
    expect(failed.nextOffset).toBe(60);
    expect(failed.loadingMore).toBe(false);
    expect(failed.loadMoreError).toBe("Couldn't load more");

    const recovered = appendBrowsePage(failed, {
      items: [movie('3'), movie('4')],
      totalSize: 150,
      nextOffset: 120,
    });
    expect(recovered.items.map((i) => i.ratingKey)).toEqual(['1', '2', '3', '4']);
    expect(recovered.items[failed.items.length]?.ratingKey).toBe('3');
    expect(recovered.loadMoreError).toBeNull();
    expect(recovered.nextOffset).toBe(120);
  });

  it('partitions grid scroll keys by view, genre, collection and window offset for Back restoration', () => {
    const genresState: BrowseBarState = { ...INITIAL_BROWSE_BAR_STATE, sectionId: '1', view: 'genres' };
    const genreResult = reduceBrowseBar(genresState, { kind: 'openGenre', genreSlug: 'action', sectionId: '1' });
    const allStart: BrowseBarState = { ...INITIAL_BROWSE_BAR_STATE, sectionId: '1', view: 'all' };
    const colDetail = reduceBrowseBar(genresState, {
      kind: 'openCollection',
      collectionKey: '11695',
      collectionTitle: 'Remove old movies',
    });

    expect(buildBrowseGridScrollKey(genresState, 0)).toBe('genres:1');
    expect(buildBrowseGridScrollKey(genreResult, 0)).toBe('genre:1:action:titleSort:0:0');
    expect(buildBrowseGridScrollKey(allStart, 87)).toBe('lib:1:all:titleSort:87');
    expect(buildBrowseGridScrollKey(colDetail, 0)).toBe('col:11695:0');
  });
});

describe('Browse A to Z offsets & capability gating', () => {
  it('resolves letter jumps inside window and across page boundaries', () => {
    expect(resolveLetterJump(0, 60, 23)).toEqual({ kind: 'alreadyLoaded', localIndex: 23 });
    expect(resolveLetterJump(0, 60, 87)).toEqual({
      kind: 'fetchFrom',
      fetchOffset: 87,
      targetLocalIndex: 0,
    });
    expect(resolveLetterJump(87, 60, 124)).toEqual({ kind: 'alreadyLoaded', localIndex: 37 });
    expect(resolveLetterJump(87, 60, 2)).toEqual({
      kind: 'fetchFrom',
      fetchOffset: 0,
      targetLocalIndex: 2,
    });
  });

  it('normalizes firstCharacter buckets with # first and drops empty buckets', () => {
    const normalized = normalizeFirstCharacters([
      { label: 'A', count: 21, offset: 2 },
      { label: 'Q', count: 0, offset: 23 },
      { label: '#', count: 2, offset: 0 },
      { label: 'D', count: 37, offset: 87 },
    ]);
    expect(normalized.map((b) => b.label)).toEqual(['#', 'A', 'D']);
  });

  it('hides and coerces critic rating sort on sections without critic scores', () => {
    expect(availableSortOptions(true).map((o) => o.sort)).toContain('rating:desc');
    expect(availableSortOptions(false).map((o) => o.sort)).not.toContain('rating:desc');
    expect(coerceSortForCapabilities('rating:desc', false)).toBe('titleSort');

    const moviesCritic = {
      ...INITIAL_BROWSE_BAR_STATE,
      sectionId: '1',
      view: 'all' as const,
      sort: 'rating:desc' as const,
    };
    const switchedToShows = reduceBrowseBar(moviesCritic, {
      kind: 'selectType',
      type: 'show',
      sections,
      supportsCriticRating: false,
    });
    expect(switchedToShows.sectionId).toBe('2');
    expect(switchedToShows.sort).toBe('titleSort');
  });

  it('formats counts and poster states using shared vocabulary', () => {
    expect(formatBrowseCount(null, 'movie', false)).toBeNull();
    expect(formatBrowseCount(487, 'movie', false)).toBe('487 movies');
    expect(formatBrowseCount(178, 'show', true)).toBe('178 unwatched shows · Not started');
    expect(sortLabel('titleSort')).toBe('Title');
    expect(sortChipLabel('titleSort')).toBe('Sort: Title');
    expect(sortChipLabel('addedAt:desc')).toBe('Sort: Recently added');
    expect(formatGenresCount(31, 32)).toBe('31 genres');
    expect(formatGenresCount(35, 36)).toBe('35 genres');
    expect(formatGenresCount(32, 32)).toBe('32 genres');

    const inProgress = formatBrowsePosterDisplay(
      movie('3791', { year: 2024, viewOffsetMs: 180_000, durationMs: 9_960_000 }),
    );
    expect(inProgress.subtitle).toBe('2024 · 2h 43m left');
    expect(inProgress.watched).toBe(false);
    expect(inProgress.progressFraction).toBeGreaterThan(0);

    const watched = formatBrowsePosterDisplay(movie('9494', { year: 2021, viewCount: 1 }));
    expect(watched.subtitle).toBe('2021 · Watched');
    expect(watched.watched).toBe(true);

    const partialShow = formatBrowsePosterDisplay(
      show('19517', { year: 2016, viewedLeafCount: 3, leafCount: 192, childCount: 9 }),
    );
    expect(partialShow.subtitle).toBe('2016 · 3 of 192 watched');
    expect(partialShow.watched).toBe(false);
    expect(partialShow.progressFraction).toBeGreaterThan(0);

    const freshShow = formatBrowsePosterDisplay(
      show('23363', { year: 2005, viewedLeafCount: 0, leafCount: 61, childCount: 3 }),
    );
    expect(freshShow.subtitle).toBe('2005 · 3 seasons');
    expect(freshShow.watched).toBe(false);
    expect(freshShow.progressFraction).toBe(0);
  });
});
