import { describe, expect, it } from 'vitest';
import {
  inLibrary,
  NOT_IN_LIBRARY,
  parseMetadataContainer,
  UNKNOWN_AVAILABILITY,
  type MediaAvailability,
  type MediaItem,
} from '../data/plexModels';
import { ARROW_HOLD_WINDOW_MS, isArrowHeld, noteArrowKey } from '../ui/kit/keyHold';
import { Vocabulary } from '../ui/kit/vocabulary';
import { REELHOUSE_VERSION } from '../ui/settings/settingsHelpers';
import {
  suggestionMaybeOnServer,
  suggestionSavedToast,
  watchlistNeedsEpisode,
  watchlistShowPlayTarget,
} from '../ui/watchlist/watchlistGrouping';

function item(type: string, availability: MediaAvailability): MediaItem {
  return {
    ratingKey: 'd1',
    type,
    title: 'Title',
    showTitle: null,
    summary: '',
    year: 2024,
    contentRating: null,
    seasonNumber: null,
    episodeNumber: null,
    durationMs: 0,
    viewOffsetMs: 0,
    artPath: null,
    landscapePath: null,
    posterPath: null,
    grandparentRatingKey: null,
    guid: `plex://${type}/d1`,
    availability,
    onWatchlist: false,
    grandparentGuid: null,
    genres: [],
    libraryAddedAt: null,
    originallyAvailableAt: null,
  };
}

describe('R6 Neon fixes', () => {
  it('resolves Play on a watchlist show to its next episode', () => {
    const [season] = parseMetadataContainer(
      '{"MediaContainer":{"Metadata":[{"ratingKey":"s1","key":"","type":"season","index":1}]}}',
    );
    const episodes = parseMetadataContainer(
      `{"MediaContainer":{"Metadata":[
        {"ratingKey":"e1","key":"","type":"episode","parentIndex":1,"index":1,"viewCount":1},
        {"ratingKey":"e2","key":"","type":"episode","parentIndex":1,"index":2}
      ]}}`,
    );
    expect(watchlistShowPlayTarget([{ metadata: season!, episodes }])).toEqual({
      ratingKey: 'e2',
      fromStart: false,
    });
    expect(watchlistShowPlayTarget([])).toBeNull();
    expect(watchlistNeedsEpisode(item('show', inLibrary('9')))).toBe(true);
    expect(watchlistNeedsEpisode(item('movie', inLibrary('9')))).toBe(false);
  });

  it('only says Download for suggestions confirmed off the server', () => {
    expect(suggestionMaybeOnServer(item('movie', NOT_IN_LIBRARY))).toBe(false);
    expect(suggestionMaybeOnServer(item('movie', UNKNOWN_AVAILABILITY))).toBe(true);
    expect(suggestionSavedToast(item('movie', NOT_IN_LIBRARY))).toBe(Vocabulary.TOAST_DOWNLOAD_SAVED);
    expect(suggestionSavedToast(item('movie', UNKNOWN_AVAILABILITY))).toBe(
      Vocabulary.TOAST_WATCHLIST_SAVED,
    );
  });

  it('treats only recent arrow repeats as a held key', () => {
    noteArrowKey({ key: 'Enter', repeat: true }, 1_000);
    expect(isArrowHeld(1_000)).toBe(false);
    noteArrowKey({ key: 'ArrowRight', repeat: false }, 1_000);
    expect(isArrowHeld(1_000)).toBe(false);
    noteArrowKey({ key: 'ArrowRight', repeat: true }, 1_000);
    expect(isArrowHeld(1_000 + ARROW_HOLD_WINDOW_MS - 1)).toBe(true);
    expect(isArrowHeld(1_000 + ARROW_HOLD_WINDOW_MS)).toBe(false);
  });

  it('shows the release version from the build', () => {
    expect(REELHOUSE_VERSION).toMatch(/^\d+\.\d+\.\d+$/);
    expect(REELHOUSE_VERSION).not.toBe('1.0.0');
  });
});
