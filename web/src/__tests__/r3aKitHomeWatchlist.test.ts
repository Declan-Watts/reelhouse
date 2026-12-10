import { createElement } from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import { describe, expect, it } from 'vitest';
import { TitleArt } from '../ui/kit/TitleArt';
import { Chip, KitButton } from '../ui/kit/Controls';
import { ChevronDownIcon, PlayIcon } from '../ui/kit/Icons';
import {
  watchlistSortChipLabel,
  watchlistSortOptionLabel,
} from '../ui/watchlist/watchlistGrouping';

describe('Round 3 kit, TitleArt, and Watchlist polish (R3-A)', () => {
  it('renders a title with no logo in the app font at once (R4 logo rules)', () => {
    const html = renderToStaticMarkup(createElement(TitleArt, { title: 'Dune: Part Two', logoUrl: null }));
    expect(html).toContain('Dune: Part Two');
    expect(html).toContain('kit-title-art');
    expect(html).not.toContain('<img');
  });

  it('formats the Watchlist sort chip with explicit Sort prefix and trailing chevron (Opus D9)', () => {
    expect(watchlistSortChipLabel('saved', false)).toBe('Sort: Saved order');
    expect(watchlistSortChipLabel('title', false)).toBe('Sort: Title');
    expect(watchlistSortChipLabel('saved', true)).toBe('Sort: Newest saved');
    expect(watchlistSortOptionLabel('saved', false)).toBe('Saved order');
    expect(watchlistSortOptionLabel('title', false)).toBe('Title');

    const html = renderToStaticMarkup(
      createElement(Chip, {
        label: watchlistSortChipLabel('saved', false),
        selected: false,
        trailingIcon: createElement(ChevronDownIcon),
        onClick: () => {},
      }),
    );
    const labelIndex = html.indexOf('Sort: Saved order');
    const svgIndex = html.indexOf('<svg');
    expect(labelIndex).toBeGreaterThan(-1);
    expect(svgIndex).toBeGreaterThan(labelIndex);
  });

  it('keeps KitButton progress meter out of layout flow alongside sibling buttons (Opus D8)', () => {
    const resumeHtml = renderToStaticMarkup(
      createElement(KitButton, {
        label: 'Resume',
        sublabel: '2h 4m left',
        icon: createElement(PlayIcon),
        variant: 'primary',
        progressFraction: 0.35,
        onClick: () => {},
      }),
    );
    expect(resumeHtml).toContain('kit-btn is-primary');
    expect(resumeHtml).toContain('kit-btn-copy');
    expect(resumeHtml).toContain('kit-btn-sub');
    expect(resumeHtml).toContain('kit-btn-meter');
  });
});
