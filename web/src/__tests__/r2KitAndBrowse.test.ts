import { createElement } from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import { describe, expect, it } from 'vitest';
import { TopTabs } from '../ui/components/TopTabs';
import { Chip, KitButton } from '../ui/kit/Controls';
import { ChevronDownIcon, PlayIcon } from '../ui/kit/Icons';
import { LandscapeCard, PosterCard } from '../ui/kit/MediaCard';
import {
  clearBrowseSession,
  readBrowseSession,
  writeBrowseSession,
} from '../ui/browse/browseSessionCache';
import {
  appendBrowsePage,
  applyFirstBrowsePage,
  failBrowseLoadMore,
  INITIAL_BROWSE_BAR_STATE,
} from '../ui/browse/browseState';
import { inLibrary, type MediaItem } from '../data/plexModels';

function movie(key: string): MediaItem {
  return {
    ratingKey: key,
    type: 'movie',
    title: `Movie ${key}`,
    showTitle: null,
    summary: '',
    year: 2024,
    contentRating: null,
    seasonNumber: null,
    episodeNumber: null,
    durationMs: 7_200_000,
    viewOffsetMs: 0,
    artPath: null,
    landscapePath: null,
    posterPath: null,
    grandparentRatingKey: null,
    guid: null,
    availability: inLibrary(key),
    onWatchlist: false,
    grandparentGuid: null,
    genres: [],
    libraryAddedAt: null,
    originallyAvailableAt: null,
  };
}

describe('Round 2 kit defaults and regressions (R2-C)', () => {
  it('defaults PosterCard and LandscapeCard to two-line captions and hides duplicate fallback title when captioned', () => {
    const posterHtml = renderToStaticMarkup(
      createElement(PosterCard, {
        title: 'The Whispering Pines of Yesterday',
        subtitle: '2024',
        imageUrl: 'https://plex.example.test/poster.jpg',
        onClick: () => {},
      }),
    );
    expect(posterHtml).toContain('media-card-caption has-two-lines has-subtitle');
    expect(posterHtml).toContain('media-card-title clamp-2');
    expect(posterHtml).not.toContain('media-card-title has-two-lines');
    expect(posterHtml).toContain('kit-fallback-tile is-mark-only');
    expect(posterHtml).toContain('https://plex.example.test/poster.jpg');
    expect(posterHtml).not.toContain('kit-fallback-title');

    const uncaptionedHtml = renderToStaticMarkup(
      createElement(PosterCard, {
        title: 'Uncaptioned Poster',
        imageUrl: null,
        showCaption: false,
        onClick: () => {},
      }),
    );
    expect(uncaptionedHtml).toContain('kit-fallback-title');
    expect(uncaptionedHtml).toContain('Uncaptioned Poster');

    const landscapeHtml = renderToStaticMarkup(
      createElement(LandscapeCard, {
        title: 'Below Deck Mediterranean',
        subtitle: 'S1 E4 · Lovesick Danny',
        imageUrl: null,
        onClick: () => {},
      }),
    );
    expect(landscapeHtml).toContain('media-card-title clamp-2');
    expect(landscapeHtml).toContain('kit-fallback-tile is-mark-only');
    expect(landscapeHtml).not.toContain('kit-fallback-title');
  });

  it('renders Chip trailingIcon after the label text (Opus D15)', () => {
    const html = renderToStaticMarkup(
      createElement(Chip, {
        label: 'Sort: Title',
        selected: false,
        trailingIcon: createElement(ChevronDownIcon),
        onClick: () => {},
      }),
    );
    const labelIndex = html.indexOf('Sort: Title');
    const svgIndex = html.indexOf('<svg');
    expect(labelIndex).toBeGreaterThan(-1);
    expect(svgIndex).toBeGreaterThan(labelIndex);
  });

  it('never flashes serverName or server initial in TopTabs before accountName loads (Opus D7)', () => {
    const loadingHtml = renderToStaticMarkup(
      createElement(TopTabs, {
        selected: 'home',
        serverName: 'Living Room Server',
        accountName: null,
        onSelect: () => {},
        onAccount: () => {},
      }),
    );
    expect(loadingHtml).not.toContain('Living Room Server');
    expect(loadingHtml).not.toContain('>L<');
    expect(loadingHtml).toContain('aria-label="Account"');
    expect(loadingHtml).toContain('account-pill-icon');
    expect(loadingHtml).toContain('<span class="account-pill-name">Account</span>');

    const loadedHtml = renderToStaticMarkup(
      createElement(TopTabs, {
        selected: 'home',
        serverName: 'Living Room Server',
        accountName: 'testviewer',
        onSelect: () => {},
        onAccount: () => {},
      }),
    );
    expect(loadedHtml).toContain('testviewer');
    expect(loadedHtml).toContain('>T<');
    expect(loadedHtml).not.toContain('Living Room Server');
  });

  it('renders KitButton primary with inline sublabel and meter (Opus D4 & D13)', () => {
    const html = renderToStaticMarkup(
      createElement(KitButton, {
        label: 'Resume',
        sublabel: '2h 32m left',
        icon: createElement(PlayIcon),
        variant: 'primary',
        progressFraction: 0.4,
        onClick: () => {},
      }),
    );
    expect(html).toContain('kit-btn is-primary');
    expect(html).toContain('kit-btn-copy');
    expect(html).toContain('kit-btn-sub');
    expect(html).toContain('2h 32m left');
    expect(html).toContain('kit-btn-meter');
  });

  it('preserves Browse cards across repeated page-two failures and restores session snapshot', () => {
    clearBrowseSession();
    const page0 = applyFirstBrowsePage(
      { items: [movie('1'), movie('2')], totalSize: 120, nextOffset: 60 },
      0,
      null,
    );
    const fail1 = failBrowseLoadMore({ ...page0, loadingMore: true }, "Couldn't load more");
    const fail2 = failBrowseLoadMore({ ...fail1, loadingMore: true }, "Couldn't load more");
    expect(fail2.items.map((i) => i.ratingKey)).toEqual(['1', '2']);
    expect(fail2.nextOffset).toBe(60);
    expect(fail2.loadMoreError).toBe("Couldn't load more");

    const recovered = appendBrowsePage(fail2, {
      items: [movie('2'), movie('3'), movie('4')],
      totalSize: 120,
      nextOffset: 120,
    });
    expect(recovered.items.map((i) => i.ratingKey)).toEqual(['1', '2', '3', '4']);
    expect(recovered.loadMoreError).toBeNull();
    expect(recovered.nextOffset).toBeNull();

    writeBrowseSession({
      scopeKey: 'srv-1::tok-1',
      bar: { ...INITIAL_BROWSE_BAR_STATE, sectionId: '1', view: 'all' },
      queryKey: '1|all|titleSort||0||',
      page: recovered,
      firstCharacters: [],
      scrollTop: 1240,
      scrollByGridKey: { 'lib:1:all:titleSort:0': 1240 },
      anchorKey: '3',
      lastGenreBySection: { '1': 'sci-fi' },
      lastCollectionBySection: {},
      rememberedSectionByType: { movie: '1' },
      criticSupportBySection: { '1': true },
      sections: null,
      genresBySection: {},
      collectionsBySection: {},
    });
    const restored = readBrowseSession('srv-1::tok-1');
    expect(restored?.scrollTop).toBe(1240);
    expect(restored?.anchorKey).toBe('3');
    expect(restored?.page.items.map((i) => i.ratingKey)).toEqual(['1', '2', '3', '4']);
    expect(readBrowseSession('srv-2::tok-1')).toBeNull();
    clearBrowseSession();
  });
});
