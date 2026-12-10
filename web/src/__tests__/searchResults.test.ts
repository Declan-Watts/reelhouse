import { describe, expect, it } from 'vitest';
import {
  inLibrary,
  metadataToMediaItem,
  NOT_IN_LIBRARY,
  type MediaItem,
  type PlexMetadataDto,
} from '../data/plexModels';
import { deriveStagedSearchView, isSearchResultsEmpty, splitSearchResults } from '../ui/search/searchResults';

function item(key: string, title: string, isLib = true): MediaItem {
  const dto: PlexMetadataDto = {
    ratingKey: key,
    key: `/library/metadata/${key}`,
    type: 'movie',
    title,
    genres: [],
    media: [],
  };
  return metadataToMediaItem(dto, isLib ? inLibrary(key) : NOT_IN_LIBRARY);
}

describe('SearchResultsTest', () => {
  it('splits on availability and prioritizes exact matches within each row', () => {
    const libraryPartial = item('1', 'Dune: Part Two');
    const libraryExact = item('2', 'DUNE');
    const anotherLibraryPartial = item('3', 'Children of Dune');
    const missingPartial = item('a', 'Dune: Prophecy', false);
    const missingExact: MediaItem = { ...item('b', 'Dune', false), onWatchlist: true };
    const anotherMissingPartial = item('c', "Jodorowsky's Dune", false);

    const result = splitSearchResults(
      [
        libraryPartial,
        missingPartial,
        anotherLibraryPartial,
        missingExact,
        anotherMissingPartial,
        libraryExact,
      ],
      ' dune ',
    );

    expect(result.onServer).toEqual([libraryExact, libraryPartial, anotherLibraryPartial]);
    expect(result.notDownloaded).toEqual([missingExact, missingPartial, anotherMissingPartial]);
  });

  it('drops a retained catalog result when the server returns the matching Plex GUID', () => {
    const server = { ...item('18', 'Avatar: The Last Airbender'), type: 'show', guid: 'plex://show/avatar' };
    const catalog = { ...item('opaque-id', server.title, false), type: 'show', guid: server.guid };
    const different = { ...catalog, ratingKey: 'another', guid: 'plex://show/another-avatar' };
    const indexed = item('29', 'Known through the index');
    const view = deriveStagedSearchView({
      generation: 2, server: { kind: 'loaded', items: [server] }, catalog: { kind: 'pending' },
    }, [], [catalog, indexed, different], 'all');

    expect(view.server).toEqual({ kind: 'loaded', items: [server] });
    expect(view.catalog).toEqual({ kind: 'loaded', items: [different] });
  });

  it('empty search has neither row', () => {
    const result = splitSearchResults([], 'Dune');
    expect(isSearchResultsEmpty(result)).toBe(true);
  });
});
