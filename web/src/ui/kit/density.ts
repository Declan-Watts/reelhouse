/**
 * Density shared with TV (PlexDensity in ui/theme/Theme.kt). Every poster grid and its skeleton
 * use POSTER_GRID_COLUMNS at TV size (960px and wider); CSS reads the same number as --grid-cols.
 */
export const POSTER_GRID_COLUMNS = 7;
export const LANDSCAPE_GRID_COLUMNS = 4;
export const GENRE_GRID_COLUMNS = 4;

/** Below this width the tablet and phone layouts take over. 960 to 1920 css px is the TV layout. */
export const TV_LAYOUT_MIN_WIDTH = 960;

/** Column of a grid index and whether it sits in the last column (Right leaves the grid there). */
export function gridColumn(index: number, columns: number = POSTER_GRID_COLUMNS): number {
  return ((index % columns) + columns) % columns;
}

export function isLastColumn(index: number, total: number, columns: number = POSTER_GRID_COLUMNS): boolean {
  return gridColumn(index, columns) === columns - 1 || index === total - 1;
}
