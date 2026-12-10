import { createElement } from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import { afterEach, describe, expect, it, vi } from 'vitest';
import {
  TITLE_LOGO_TIMEOUT_MS, TitleArt, initialTitleArt, nextTitleArt, warmTitleLogos, type TitleArtEvent,
} from '../ui/kit/TitleArt';
import { LOGO_NEIGHBOURS, neighbourFocusIds } from '../ui/home/HomeHero';

const EVENTS: TitleArtEvent[] = ['no-logo', 'logo-decoded', 'logo-failed', 'timed-out'];
const LOGO = 'https://plex.example.test/photo/clearLogo.png';

describe('R4-LOGO title art', () => {
  afterEach(() => { vi.unstubAllGlobals(); });

  it('shows text at once without a logo, and nothing while a logo or the metadata is pending', () => {
    expect(TITLE_LOGO_TIMEOUT_MS).toBe(700);
    expect(initialTitleArt(null, true)).toBe('text');
    expect(initialTitleArt('', true)).toBe('text');
    expect(initialTitleArt(LOGO, true)).toBe('nothing');
    expect(initialTitleArt(null, false)).toBe('nothing');
  });

  it('keeps the first answer for the whole mount, so a title never flickers between logo and text', () => {
    const logo = nextTitleArt('nothing', 'logo-decoded');
    expect(logo).toBe('logo');
    for (const event of EVENTS) expect(nextTitleArt(logo, event)).toBe('logo');

    for (const first of ['no-logo', 'logo-failed', 'timed-out'] as const) {
      const text = nextTitleArt('nothing', first);
      expect(text).toBe('text');
      for (const event of EVENTS) expect(nextTitleArt(text, event)).toBe('text');
    }
    // A logo that decodes after the timeout stays text.
    expect((['timed-out', 'logo-decoded'] as const).reduce(nextTitleArt, 'nothing')).toBe('text');
  });

  it('renders an empty slot with a hidden logo while it waits, labelled for screen readers', () => {
    const pending = renderToStaticMarkup(createElement(TitleArt, { title: 'Dune: Part Two', logoUrl: LOGO }));
    expect(pending).toContain('data-shown="nothing"');
    expect(pending).toContain('kit-title-art-label');
    expect(pending).not.toContain('t-display-medium');
    expect(pending).toContain('class="kit-title-art-logo is-instant"');
    expect(pending).toContain('alt=""');

    const loading = renderToStaticMarkup(createElement(TitleArt, { title: 'Dune', logoUrl: null, logoKnown: false }));
    expect(loading).toContain('data-shown="nothing"');
    expect(loading).not.toContain('<img');
    expect(loading).not.toContain('t-display-medium');
  });

  it('shows a warmed logo on the first frame, with the title as its alt text', async () => {
    const decode = vi.fn(() => Promise.resolve());
    vi.stubGlobal('Image', class { decoding = ''; src = ''; decode = decode; });
    const url = `${LOGO}?warm=1`;
    warmTitleLogos([url, url, null]);
    expect(decode).toHaveBeenCalledTimes(1);
    await Promise.resolve();
    await Promise.resolve();
    expect(initialTitleArt(url, true)).toBe('logo');
    const html = renderToStaticMarkup(createElement(TitleArt, { title: 'Dune: Part Two', logoUrl: url }));
    expect(html).toContain('data-shown="logo"');
    expect(html).toContain('alt="Dune: Part Two"');
    expect(html).toContain('kit-title-art-logo is-shown is-instant');
  });

  it('warms the focused card and its row neighbours', () => {
    const ids = Array.from({ length: 12 }, (_, i) => `row_${i}`);
    expect(neighbourFocusIds(ids, 'row_6')).toEqual(ids.slice(6 - LOGO_NEIGHBOURS, 6 + LOGO_NEIGHBOURS + 1));
    expect(neighbourFocusIds(ids, 'row_0')).toEqual(ids.slice(0, LOGO_NEIGHBOURS + 1));
    expect(neighbourFocusIds(ids, 'missing')).toEqual([]);
  });
});
