import type { SearchScope } from './searchResults';

/** User-facing Search copy (S1). Mirrors TV SearchCopy.kt. */
export const SearchCopy = {
  FIELD_HINT: 'Movies and shows',
  RECENT: 'Recent searches',
  CLEAR: 'Clear',
  TRENDING: 'Trending',
  UPDATING: 'Updating',
  SPACE: 'Space',
  DELETE: 'Delete',
  BEST_ON_SERVER: 'Best match · On your server',
  BEST_NOT_ON_SERVER: 'Best match · Not on your server',
  EPISODES: 'Episodes',
  DETAILS: 'Details',
  START_OVER: 'Start over',
  SERVER_FAILED: "Couldn't search your server",
  CATALOG_FAILED: "Couldn't search the catalog",
  TRENDING_FAILED: "Couldn't load trending",
  NO_MATCHES_LINE: 'Not on your server and not in the catalog.',
  DID_YOU_MEAN: 'Did you mean',
  BROWSE_GENRES: 'Browse genres',
  SHOW_ALL: 'Show all',
  EDIT_SEARCH: 'Edit search',
  noMatches(query: string, scope: SearchScope, scopeLabel: string): string {
    return scope === 'all'
      ? `No matches for "${query}"`
      : `No ${scopeLabel.toLowerCase()} matches for "${query}"`;
  },
  capNote(limit: number): string {
    return `Showing ${limit}. Add a word to narrow it.`;
  },
} as const;
