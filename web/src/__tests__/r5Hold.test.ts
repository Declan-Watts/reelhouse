import { createElement } from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import { describe, expect, it, vi } from 'vitest';
import { applyMutationOverlay, MutationQueue } from '../data/mutationQueue';
import { inLibrary, itemWatchState, NOT_IN_LIBRARY, type MediaItem, type SelectedServer } from '../data/plexModels';
import type { LibraryMutation } from '../data/reelhouseContracts';
import { PosterCard } from '../ui/kit/MediaCard';
import { titleActionOptions } from '../ui/kit/TitleActionsSheet';
import {
  titleActionDone,
  titleActionEffect,
  titleActionLabel,
  titleActions,
  TitleActionsCopy,
} from '../ui/kit/titleActions';

const item = (patch: Partial<MediaItem> = {}): MediaItem => ({
  ratingKey: 'lib1',
  type: 'movie',
  title: 'Title',
  showTitle: null,
  summary: '',
  year: 2024,
  contentRating: null,
  seasonNumber: null,
  episodeNumber: null,
  durationMs: 100_000,
  viewOffsetMs: 0,
  artPath: null,
  landscapePath: null,
  posterPath: null,
  grandparentRatingKey: null,
  guid: 'plex://movie/d1',
  availability: inLibrary('lib1'),
  onWatchlist: false,
  grandparentGuid: null,
  genres: [],
  libraryAddedAt: null,
  originallyAvailableAt: null,
  ...patch,
});

describe('R5-HOLD title actions (same list as TV TitleActions.kt)', () => {
  it('movie on the server: play, open, mark watched, add to watchlist', () => {
    const movie = item();
    expect(titleActions(movie, 'notMember')).toEqual(['play', 'open', 'markWatched', 'addToWatchlist']);
    expect(titleActionEffect('play', movie)).toEqual({ kind: 'play', key: 'lib1' });
    expect(titleActionEffect('markWatched', movie)).toEqual({
      kind: 'mutate', mutation: { kind: 'watched', key: 'lib1', watched: true },
    });
    expect(titleActionEffect('addToWatchlist', movie)).toEqual({ kind: 'addToWatchlist' });
  });

  it('in progress resumes; watched offers unwatched', () => {
    expect(titleActions(item({ viewOffsetMs: 5_000 }), 'notMember')[0]).toBe('resume');
    const watched = item({ viewCount: 1 });
    expect(titleActions(watched, 'notMember')).toContain('markUnwatched');
    expect(titleActionEffect('markUnwatched', watched)).toEqual({
      kind: 'mutate', mutation: { kind: 'watched', key: 'lib1', watched: false },
    });
  });

  it('movie not on the server only opens and saves', () => {
    const missing = item({ availability: NOT_IN_LIBRARY });
    expect(titleActions(missing, 'notMember')).toEqual(['open', 'addToWatchlist']);
    expect(titleActions(missing, 'member')).toEqual(['open', 'removeFromWatchlist']);
    expect(titleActionEffect('removeFromWatchlist', missing)).toEqual({
      kind: 'mutate', mutation: { kind: 'removeWatchlist', item: missing },
    });
  });

  it('episode plays and marks but is never watchlisted', () => {
    expect(titleActions(item({ type: 'episode', guid: null }), 'unknown')).toEqual(['play', 'open', 'markWatched']);
  });

  it('show marks the whole show and has no play row', () => {
    const show = item({ type: 'show', guid: 'plex://show/d1', leafCount: 10, viewedLeafCount: 10 });
    expect(titleActions(show, 'member')).toEqual(['open', 'markUnwatched', 'removeFromWatchlist']);
  });

  it('Continue Watching item can be removed', () => {
    const episode = item({ type: 'episode', guid: null, viewOffsetMs: 1_000 });
    expect(titleActions(episode, 'unknown', { continueWatching: true }))
      .toEqual(['resume', 'open', 'markWatched', 'removeContinueWatching']);
    expect(titleActionEffect('removeContinueWatching', episode)).toEqual({
      kind: 'mutate', mutation: { kind: 'removeContinueWatching', key: 'lib1' },
    });
  });

  it('watchlisted item uses store membership, then its own flag', () => {
    expect(titleActions(item({ onWatchlist: true }), 'unknown')).toContain('removeFromWatchlist');
    expect(titleActions(item({ onWatchlist: true }), 'notMember')).toContain('addToWatchlist');
    expect(titleActions(item(), 'notMember', { canPlay: false })).not.toContain('play');
  });

  it('rows use the owner words, keep screen extras after play and open, no em dashes', () => {
    const extra = { id: 'start-over', label: 'Start over', onClick: () => {} };
    const ran: string[] = [];
    const rows = titleActionOptions(
      titleActions(item({ viewOffsetMs: 5 }), 'member', { continueWatching: true }),
      (action) => ran.push(action),
      [extra],
    );
    expect(rows.map((row) => row.label)).toEqual([
      'Resume', 'Open', 'Start over', 'Mark as watched', 'Remove from Continue Watching', 'Remove from watchlist',
    ]);
    rows[3]?.onClick();
    expect(ran).toEqual(['markWatched']);
    expect(rows[5]?.destructive).toBe(true);
    for (const label of Object.values(titleActionLabel)) expect(label).not.toContain('—');
    expect(titleActionDone('removeFromWatchlist')).toBe(TitleActionsCopy.REMOVED_WATCHLIST);
  });

  it('sends the exact mutation and shows the change at once (shows too)', async () => {
    vi.useFakeTimers();
    try {
      const server = { id: 's1' } as SelectedServer;
      const writes: LibraryMutation[] = [];
      const queue = new MutationQueue(
        async () => ({ authToken: 't', clientId: 'c', server } as never),
        async (_session, action) => { writes.push(action); },
        () => {},
        5_000,
      );
      const show = item({ type: 'show', guid: 'plex://show/d1', leafCount: 4, viewedLeafCount: 1 });
      const effect = titleActionEffect('markWatched', show);
      if (effect?.kind !== 'mutate') throw new Error('expected a mutation');
      await queue.enqueue(effect.mutation);
      const shown = applyMutationOverlay([show], queue.getState())[0];
      expect(shown && itemWatchState(shown).kind).toBe('watched');
      await vi.advanceTimersByTimeAsync(5_000);
      expect(writes).toEqual([{ kind: 'watched', key: 'lib1', watched: true }]);
    } finally {
      vi.useRealTimers();
    }
  });

  it('the options path is on the card (options key, context menu, M)', () => {
    const html = renderToStaticMarkup(createElement(PosterCard, {
      title: 'Title', imageUrl: null, onClick: () => {}, onOptions: () => {},
    }));
    expect(html).toContain('data-has-options="true"');
  });
});
