import { createElement } from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import { describe, expect, it } from 'vitest';
import { KitButton, KitIconButton } from '../ui/kit/Controls';
import { ChevronLeftIcon } from '../ui/kit/Icons';

/**
 * Glass controls (R4-F). Token values live in styles/tokens.css and are asserted for TV in
 * R4FGlassTokensTest.kt; vitest does not load CSS, so this file covers the markup the styles hang on.
 */
describe('Glass controls (R4-F)', () => {
  it('renders the round icon button with a label for assistive tech', () => {
    const html = renderToStaticMarkup(
      createElement(KitIconButton, {
        icon: createElement(ChevronLeftIcon),
        label: 'Previous',
        onClick: () => {},
        focusId: 'pager-previous',
      }),
    );
    expect(html).toContain('class="kit-icon-btn"');
    expect(html).toContain('aria-label="Previous"');
    expect(html).toContain('data-focus-id="pager-previous"');
    expect(html).toContain('data-focusable="true"');
  });

  it('keeps the variant classes the stylesheet styles', () => {
    const html = (variant: 'primary' | 'secondary' | 'ghost' | 'destructive') =>
      renderToStaticMarkup(createElement(KitButton, { label: 'Go', variant, onClick: () => {} }));
    expect(html('primary')).toContain('kit-btn is-primary');
    expect(html('secondary')).toContain('kit-btn is-secondary');
    expect(html('ghost')).toContain('kit-btn is-ghost');
    expect(html('destructive')).toContain('kit-btn is-destructive');
  });
});
