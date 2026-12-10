import { DOWNLOADS_ENABLED } from '../data/downloadsClient';
import type { MainTab } from '../ui/components/TopTabs';

export function tabFromPathname(pathname: string): MainTab {
  if (pathname.startsWith('/browse')) return 'browse';
  if (pathname.startsWith('/search')) return 'search';
  if (pathname.startsWith('/watchlist')) return 'watchlist';
  if (DOWNLOADS_ENABLED && pathname.startsWith('/downloads')) return 'downloads';
  return 'home';
}

export function isMainTabPathname(pathname: string): boolean {
  return (
    pathname === '/' ||
    pathname.startsWith('/browse') ||
    pathname.startsWith('/search') ||
    pathname.startsWith('/watchlist') ||
    pathname.startsWith('/downloads')
  );
}

export interface BackContext {
  pathname: string;
  search: string;
  hasModal: boolean;
  topTabsFocused: boolean;
}

export type BackAction =
  | { kind: 'close-modal' }
  | { kind: 'navigate-back' }
  | { kind: 'cancel-server-switch' }
  | { kind: 'exit-browse-genre'; to: string }
  | { kind: 'focus-selected-tab' }
  | { kind: 'go-home-tab' }
  | { kind: 'none' };

export function resolveBackAction(ctx: BackContext): BackAction {
  if (ctx.hasModal) {
    return { kind: 'close-modal' };
  }
  if (ctx.pathname === '/servers' && new URLSearchParams(ctx.search).get('mode') === 'switch') {
    return { kind: 'cancel-server-switch' };
  }
  if (ctx.pathname.startsWith('/detail/') || ctx.pathname.startsWith('/title/') ||
      ctx.pathname === '/settings' || ctx.pathname === '/kit') {
    return { kind: 'navigate-back' };
  }
  if (isMainTabPathname(ctx.pathname)) {
    if (!ctx.topTabsFocused) {
      if (ctx.pathname.startsWith('/browse')) {
        const params = new URLSearchParams(ctx.search);
        if (params.has('genre') && params.has('list')) {
          // Leave a TMDB See all grid for its genre page.
          params.delete('list');
          params.delete('listSort');
          return { kind: 'exit-browse-genre', to: `/browse?${params.toString()}` };
        }
        if (params.has('genre')) {
          params.delete('genre');
          const nextSearch = params.toString();
          return {
            kind: 'exit-browse-genre',
            to: nextSearch ? `/browse?${nextSearch}` : '/browse',
          };
        }
      }
      return { kind: 'focus-selected-tab' };
    }
    if (tabFromPathname(ctx.pathname) !== 'home') {
      return { kind: 'go-home-tab' };
    }
    return { kind: 'none' };
  }
  return { kind: 'none' };
}

/**
 * Returns candidate routeFocusMemory keys in priority order for Browse.
 * Bridges the mismatch between bare `/browse` (default section) and
 * `/browse?section=<defaultId>` produced when backing out of a genre grid.
 */
export function browseRouteFocusKeys(
  pathname: string,
  search: string,
  selectedSectionId: string | null,
  defaultSectionId: string | null,
): string[] {
  const exact = pathname + search;
  const keys: string[] = [exact];

  if (pathname === '/browse') {
    const params = new URLSearchParams(search);
    if (!params.has('genre') && selectedSectionId) {
      const withSection = `/browse?section=${encodeURIComponent(selectedSectionId)}`;
      if (!keys.includes(withSection)) {
        keys.push(withSection);
      }
      if (defaultSectionId && selectedSectionId === defaultSectionId && !keys.includes('/browse')) {
        keys.push('/browse');
      }
    }
  }

  return keys;
}
