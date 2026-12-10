import { describe, expect, it } from 'vitest';
import {
  browseRouteFocusKeys,
  resolveBackAction,
  tabFromPathname,
} from '../nav/backNavigation';

describe('tabFromPathname', () => {
  it('maps main shell routes to tabs', () => {
    expect(tabFromPathname('/')).toBe('home');
    expect(tabFromPathname('/browse')).toBe('browse');
    expect(tabFromPathname('/browse/extra')).toBe('browse');
    expect(tabFromPathname('/search')).toBe('search');
    expect(tabFromPathname('/watchlist')).toBe('watchlist');
  });
});

describe('resolveBackAction', () => {
  const base = {
    pathname: '/',
    search: '',
    hasModal: false,
    topTabsFocused: false,
  };

  it('prioritizes modals over navigation', () => {
    expect(resolveBackAction({ ...base, pathname: '/browse', hasModal: true })).toEqual({
      kind: 'close-modal',
    });
    expect(resolveBackAction({ ...base, pathname: '/title/abc', hasModal: true })).toEqual({
      kind: 'close-modal',
    });
    expect(resolveBackAction({ ...base, pathname: '/servers', search: '?mode=switch', hasModal: true })).toEqual({
      kind: 'close-modal',
    });
  });

  it('navigates back from detail and title sub-screens', () => {
    expect(resolveBackAction({ ...base, pathname: '/detail/123' })).toEqual({
      kind: 'navigate-back',
    });
    expect(resolveBackAction({ ...base, pathname: '/title/abc' })).toEqual({
      kind: 'navigate-back',
    });
  });

  it('cancels Switch server and leaves onboarding in place', () => {
    expect(resolveBackAction({ ...base, pathname: '/servers', search: '?mode=switch' })).toEqual({
      kind: 'cancel-server-switch',
    });
    expect(resolveBackAction({ ...base, pathname: '/servers' })).toEqual({ kind: 'none' });
  });

  it('navigates back from Settings and the kit', () => {
    for (const pathname of ['/settings', '/kit']) {
      expect(resolveBackAction({ ...base, pathname })).toEqual({ kind: 'navigate-back' });
    }
  });

  it('exits browse genre poster grid back to genre grid when content is focused', () => {
    expect(
      resolveBackAction({
        ...base,
        pathname: '/browse',
        search: '?section=1&genre=5',
        topTabsFocused: false,
      }),
    ).toEqual({
      kind: 'exit-browse-genre',
      to: '/browse?section=1',
    });

    expect(
      resolveBackAction({
        ...base,
        pathname: '/browse',
        search: '?genre=5',
        topTabsFocused: false,
      }),
    ).toEqual({
      kind: 'exit-browse-genre',
      to: '/browse',
    });
  });

  it('focuses selected tab on Back from tab content', () => {
    for (const pathname of ['/', '/browse', '/search', '/watchlist']) {
      expect(resolveBackAction({ ...base, pathname, topTabsFocused: false })).toEqual({
        kind: 'focus-selected-tab',
      });
    }
  });

  it('goes to Home tab on Back from any non-Home tab when tabs are focused', () => {
    expect(
      resolveBackAction({ ...base, pathname: '/browse', search: '?section=1', topTabsFocused: true }),
    ).toEqual({ kind: 'go-home-tab' });
    expect(
      resolveBackAction({
        ...base,
        pathname: '/browse',
        search: '?section=1&genre=5',
        topTabsFocused: true,
      }),
    ).toEqual({ kind: 'go-home-tab' });
    expect(resolveBackAction({ ...base, pathname: '/search', topTabsFocused: true })).toEqual({
      kind: 'go-home-tab',
    });
    expect(resolveBackAction({ ...base, pathname: '/watchlist', topTabsFocused: true })).toEqual({
      kind: 'go-home-tab',
    });
  });

  it('returns none (bump sound) on Back when Home tab is focused', () => {
    expect(resolveBackAction({ ...base, pathname: '/', topTabsFocused: true })).toEqual({
      kind: 'none',
    });
  });
});

describe('browseRouteFocusKeys', () => {
  it('bridges bare /browse and /browse?section=<defaultId>', () => {
    expect(browseRouteFocusKeys('/browse', '', '1', '1')).toEqual([
      '/browse',
      '/browse?section=1',
    ]);
    expect(browseRouteFocusKeys('/browse', '?section=1', '1', '1')).toEqual([
      '/browse?section=1',
      '/browse',
    ]);
  });

  it('does not alias non-default sections to bare /browse', () => {
    expect(browseRouteFocusKeys('/browse', '?section=2', '2', '1')).toEqual([
      '/browse?section=2',
    ]);
  });

  it('keeps genre poster grid route key exact', () => {
    expect(browseRouteFocusKeys('/browse', '?section=1&genre=5', '1', '1')).toEqual([
      '/browse?section=1&genre=5',
    ]);
  });
});
