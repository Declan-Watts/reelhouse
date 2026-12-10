import { describe, expect, it } from 'vitest';
import {
  POSTER_GRID_COLUMNS,
  TV_LAYOUT_MIN_WIDTH,
  gridColumn,
  isLastColumn,
} from '../ui/kit/density';
// @ts-expect-error node types are not in the web tsconfig; vitest runs these tests in node.
import { readFileSync } from 'node:fs';

const read = (p: string): string => readFileSync(new URL(`../styles/${p}`, import.meta.url), 'utf8');

describe('R2 kit density', () => {
  it('shares 7 poster columns with TV and with the CSS token', () => {
    expect(POSTER_GRID_COLUMNS).toBe(7);
    expect(read('tokens.css')).toMatch(/--grid-cols:\s*7;/);
  });

  it('finds the column and the last column of a grid index', () => {
    expect(gridColumn(0)).toBe(0);
    expect(gridColumn(6)).toBe(6);
    expect(gridColumn(7)).toBe(0);
    expect(isLastColumn(6, 20)).toBe(true);
    expect(isLastColumn(13, 20)).toBe(true);
    expect(isLastColumn(5, 20)).toBe(false);
    // The last item of a short final row counts as the last column.
    expect(isLastColumn(16, 17)).toBe(true);
    expect(isLastColumn(2, 9, 4)).toBe(false);
    expect(isLastColumn(3, 9, 4)).toBe(true);
  });

  it('keeps the TV layout from 960 css px: no 1024px breakpoints remain', () => {
    expect(TV_LAYOUT_MIN_WIDTH).toBe(960);
    const files = ['tokens.css', 'screens/kit.css', 'screens/shell.css'];
    for (const f of files) {
      expect(read(f)).not.toMatch(/max-width:\s*1024px/);
    }
    expect(read('tokens.css')).toMatch(/@media \(max-width: 959px\)/);
  });
});

describe('R2 kit focus language tokens', () => {
  const tokens = read('tokens.css');
  it('uses DS-A motion and scale values', () => {
    expect(tokens).toMatch(/--mo-focus:\s*120ms/);
    expect(tokens).toMatch(/--mo-scale-card:\s*1\.04/);
    expect(tokens).toMatch(/--mo-scale-key:\s*1\.06/);
    expect(tokens).toMatch(/--mo-ease-out:\s*cubic-bezier\(0\.2, 0\.8, 0\.2, 1\)/);
  });

  it('has status colours and an opaque header', () => {
    expect(tokens).toMatch(/--st-wait:\s*#f2b84b/);
    expect(tokens).toMatch(/--st-fail:\s*#ff8a7a/);
    expect(tokens).toMatch(/--hdr-solid:\s*#0f1117/);
  });

  it('keeps the coral primary coral under focus with a cream ring', () => {
    const kit = read('screens/kit.css');
    expect(kit).toMatch(/\.kit-btn\.is-primary:focus-visible[\s\S]*?background: var\(--accent\);[\s\S]*?box-shadow: var\(--focus-ring-gap\);/);
  });
});
