import { createElement } from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import { describe, expect, it } from 'vitest';
import { browseGenreArtKey } from '../ui/browse/BrowseScreen';
import { TopTabs } from '../ui/components/TopTabs';
import { PosterCard } from '../ui/kit/MediaCard';
import { OptionRow } from '../ui/kit/OptionsSheet';
import { ToastController, ToastHost } from '../ui/kit/Toast';
import { Vocabulary } from '../ui/kit/vocabulary';

describe('Round 5 Neon fixes (R5-N)', () => {
  it('N3: ToastHost renders toast inside centered kit-toast-host with action button', () => {
    const controller = new ToastController();
    controller.show(Vocabulary.TOAST_WATCHLIST_REMOVED, {
      actionLabel: Vocabulary.UNDO,
      onAction: () => {},
    });
    const html = renderToStaticMarkup(createElement(ToastHost, { controller }));
    expect(html).toContain('class="kit-toast-host"');
    expect(html).toContain('class="kit-toast"');
    expect(html).toContain(Vocabulary.TOAST_WATCHLIST_REMOVED);
    expect(html).toContain('class="kit-toast-action"');
  });

  it('N5: OptionRow always reserves the leading check/icon slot so text columns align', () => {
    const appliedHtml = renderToStaticMarkup(
      createElement(OptionRow, {
        item: { id: 'orig', label: 'Original', applied: true, onClick: () => {} },
      }),
    );
    const plainHtml = renderToStaticMarkup(
      createElement(OptionRow, {
        item: { id: '720p', label: 'Limit to 720p', applied: false, onClick: () => {} },
      }),
    );
    expect(appliedHtml).toContain('kit-option-icon is-applied');
    expect(appliedHtml).toContain('<svg');
    expect(plainHtml).toContain('<span class="kit-option-icon" aria-hidden="true"></span>');
    expect(plainHtml).not.toContain('<svg');
  });

  it('N6: PosterCard reserves two-line height on the caption container, keeping year snug under 1-line title', () => {
    const withYear = renderToStaticMarkup(
      createElement(PosterCard, {
        title: 'Elvis',
        subtitle: '2022',
        imageUrl: null,
        onClick: () => {},
      }),
    );
    expect(withYear).toContain('media-card-caption has-two-lines has-subtitle');
    expect(withYear).toContain('media-card-title clamp-2');
    expect(withYear).not.toContain('media-card-title has-two-lines');

    const withoutYear = renderToStaticMarkup(
      createElement(PosterCard, {
        title: 'Elvis',
        subtitle: null,
        imageUrl: null,
        onClick: () => {},
      }),
    );
    expect(withoutYear).toContain('class="media-card-caption has-two-lines"');
  });

  it('N7: TopTabs renders neutral Account icon and label until displayName loads', () => {
    const pendingHtml = renderToStaticMarkup(
      createElement(TopTabs, {
        selected: 'home',
        serverName: 'Media Server',
        accountName: null,
        avatarUrl: null,
        onSelect: () => {},
        onAccount: () => {},
      }),
    );
    expect(pendingHtml).toContain('account-pill-icon');
    expect(pendingHtml).toContain('<span class="account-pill-name">Account</span>');
    expect(pendingHtml).not.toContain('Media Server');

    const readyHtml = renderToStaticMarkup(
      createElement(TopTabs, {
        selected: 'home',
        serverName: 'Media Server',
        accountName: 'testviewer',
        avatarUrl: null,
        onSelect: () => {},
        onAccount: () => {},
      }),
    );
    expect(readyHtml).not.toContain('account-pill-icon');
    expect(readyHtml).toContain('<span>T</span>');
    expect(readyHtml).toContain('<span class="account-pill-name">testviewer</span>');
  });

  it('N9: Download outcome toast uses clear copy without em dashes', () => {
    expect(Vocabulary.TOAST_DOWNLOAD_SAVED).toBe(
      "Added to your watchlist. It plays here once it's on your server.",
    );
    expect(Vocabulary.TOAST_DOWNLOAD_SAVED).not.toContain('—');
  });

  it('Genre tiles: uses stable Discover art key even without server tagIds, and falls back to server tag or null', () => {
    // Discover-only genres (no server tagIds) still resolve a Discover art key
    expect(browseGenreArtKey({ slug: 'anime', label: 'Anime', tagIds: [] })).toBe('discover:anime');
    expect(browseGenreArtKey({ slug: 'news', label: 'News', tagIds: [] })).toBe('discover:news');
    expect(browseGenreArtKey({ slug: 'comedy', label: 'Comedy', tagIds: [] })).toBe('discover:comedy');
    expect(browseGenreArtKey({ slug: 'drama', label: 'Drama', tagIds: [] })).toBe('discover:drama');

    // Merged genres keep the exact same stable Discover key once server tagIds arrive
    expect(browseGenreArtKey({ slug: 'comedy', label: 'Comedy', tagIds: ['384'] })).toBe('discover:comedy');
    expect(browseGenreArtKey({ slug: 'adventure', label: 'Adventure', tagIds: ['383'] })).toBe(
      'discover:adventure',
    );
    expect(browseGenreArtKey({ slug: 'sci-fi-and-fantasy', label: 'Sci-Fi & Fantasy', tagIds: [] })).toBe(
      'discover:sci-fi-and-fantasy',
    );

    // Server-only genres use their server tag ID
    expect(browseGenreArtKey({ slug: 'biography', label: 'Biography', tagIds: ['9929'] })).toBe('9929');
    expect(browseGenreArtKey({ slug: 'film-noir', label: 'Film-Noir', tagIds: ['78848'] })).toBe('78848');

    // Unmapped genre with no server tag ID returns null (keeps coloured fallback)
    expect(browseGenreArtKey({ slug: 'film-noir', label: 'Film-Noir', tagIds: [] })).toBeNull();
  });
});
