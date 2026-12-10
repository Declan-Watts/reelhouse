import { describe, expect, it } from 'vitest';
import { inLibrary, type MediaItem } from '../data/plexModels';
import { ROW_CONTINUE_WATCHING, ROW_RECENTLY_ADDED } from '../data/plexServerApi';
import { assembleHomeRows, groupRecentlyAdded } from '../ui/home/homeRows';
import {
  bandArtSize, bandFocusKey, bandMetaLine, bandResumeLine, heroArtPath, homeEpisodeCode, homeHero, homeHeroes,
  homeTimeLeft, tonightBand, withoutBandResume,
} from '../ui/home/tonightBand';
import { continueBadgeLabel } from '../ui/home/TonightBand';
import { homeRequestBudget } from '../ui/home/useHomeData';
import { homeArtDescriptor, HOME_CONTINUE_SIZE, HomeSnapshotStore, type HomeSnapshot } from '../data/homeSnapshotStore';

function sampleItem(opts: {
  ratingKey: string;
  title: string;
  type?: string;
  seasonNumber?: number;
  episodeNumber?: number;
  durationMs?: number;
  viewOffsetMs?: number;
  libraryRatingKey?: string;
  libraryAddedAt?: number;
}): MediaItem {
  const type = opts.type ?? 'movie';
  return {
    ...opts,
    type,
    showTitle: null,
    summary: '',
    year: 2024,
    contentRating: null,
    seasonNumber: opts.seasonNumber ?? null,
    episodeNumber: opts.episodeNumber ?? null,
    durationMs: opts.durationMs ?? 0,
    viewOffsetMs: opts.viewOffsetMs ?? 0,
    artPath: null,
    landscapePath: null,
    posterPath: null,
    grandparentRatingKey: null,
    guid: `plex://${type}/${opts.ratingKey}`,
    availability: inLibrary(opts.libraryRatingKey ?? opts.ratingKey),
    onWatchlist: false,
    grandparentGuid: null,
    genres: [],
    libraryAddedAt: opts.libraryAddedAt ?? null,
    originallyAvailableAt: null,
  };
}

describe('S4 Home (H1 Tonight band)', () => {
  it('H1 band: resume card first, picks with reasons, resume left out of Continue Watching', () => {
    const episode = { ...sampleItem({ ratingKey: 'e4', title: 'Lovesick Danny', type: 'episode',
      seasonNumber: 1, episodeNumber: 4, durationMs: 60_000, viewOffsetMs: 40_000 }),
      artPath: '/art/e4', grandparentRatingKey: 'show' };
    const recent = { ...sampleItem({ ratingKey: 'new', title: 'New movie' }), artPath: '/art/new' };
    const sameShow = { ...episode, ratingKey: 'e5', availability: inLibrary('e5'), libraryAddedAt: 20 };
    const trending = { ...sampleItem({ ratingKey: 'discover', title: 'Trending', libraryRatingKey: 'library' }),
      artPath: '/art/library' };
    const rows = (watching: MediaItem[], discoverRows: HomeSnapshot['discoverRows'] = []) => assembleHomeRows({
      libraryRows: [
        { id: ROW_CONTINUE_WATCHING, title: 'Continue Watching', cardStyle: 'LANDSCAPE_16_9', items: watching },
        { id: ROW_RECENTLY_ADDED, title: 'Recently Added', cardStyle: 'POSTER_2_3', items: [recent, sameShow] },
      ], discoverRows,
    });

    const band = tonightBand(rows([episode]), 100);
    expect(band.cards.map((card) => card.id)).toEqual(['show', 'new']);
    expect(band.cards[0]?.resume).toBe(true);
    expect(band.cards[0]?.playKey).toBe('e4');
    expect(band.cards[0]?.detailEntry).toEqual({ key: 'show', episodeKey: 'e4' });
    expect(band.cards[1]?.reason).toBe('New on your server');
    expect(homeEpisodeCode(episode)).toBe('S1 E4');
    expect(homeTimeLeft(episode)).toBe('Less than 1 min left');
    expect(bandResumeLine(episode)).toBe('Resume S1 E4 · Less than 1 min left');
    expect(bandFocusKey(band.cards[0]!)).toBe('resume');
    // One focus stop per pick: no separate Play/Details keys (owner feedback on 1.0.11).
    expect(bandFocusKey(band.cards[1]!)).toBe('pick-new');
    expect(bandMetaLine(2025, '2h 7m', '88%')).toBe('2025 · 2h 7m · 88%');
    expect(continueBadgeLabel(episode)).toBe('Resume S1 E4');
    expect(continueBadgeLabel(recent)).toBe('Resume');

    const withTrending = tonightBand(rows([episode], [{
      id: 'home.trending-plex', title: 'Trending', cardStyle: 'POSTER_2_3', items: [trending],
    }]), 100);
    expect(withTrending.cards.map((card) => card.reason)).toEqual(
      ['Continue', 'New on your server', 'Trending, and on your server']);

    // Continue Watching drops the resume card (and the row when nothing is left).
    expect(withoutBandResume(rows([episode]), band).some((row) => row.id === ROW_CONTINUE_WATCHING)).toBe(false);
    const second = { ...episode, ratingKey: 'e9', availability: inLibrary('e9') };
    const twoRows = rows([episode, second]);
    const shown = withoutBandResume(twoRows, tonightBand(twoRows, 100))
      .find((row) => row.id === ROW_CONTINUE_WATCHING);
    expect(shown?.type === 'media' ? shown.row.items.map((item) => item.ratingKey) : []).toEqual(['e9']);

    // Without anything to resume, three picks fill the band.
    const noResume = tonightBand(rows([]), 100);
    expect(noResume.cards.every((card) => !card.resume)).toBe(true);
  });

  it('sizes band art to the small Google TV style cards (5 to 6 per screen width)', () => {
    // 960 css px (TV size): picks are (960 - 96 - 64) / 5.25 = 152 px, the resume card 1.25x, 16:9.
    expect(bandArtSize(960, false)).toEqual({ width: 160, height: 160 });
    expect(bandArtSize(960, true)).toEqual({ width: 240, height: 160 });
    // Same window at 2x: crisp art.
    expect(bandArtSize(960, false, 2)).toEqual({ width: 320, height: 240 });
    expect(bandArtSize(3840, true, 4)).toEqual({ width: 1920, height: 1080 });
    // Phone: about 2.4 cards across, the row scrolls.
    expect(bandArtSize(390, false).width).toBe(160);
    expect(bandArtSize(390, true).width).toBe(240);
  });

  it('hero follows band and row cards (reason, meta line, synopsis, hints)', () => {
    const resume = { ...sampleItem({ ratingKey: 'dune', title: 'Dune', durationMs: 9_000_000, viewOffsetMs: 1_000 }),
      artPath: '/art/dune' };
    const film = { ...sampleItem({ ratingKey: 'film', title: 'Film', durationMs: 6_480_000 }),
      artPath: '/art/film', summary: '  A lone gunfighter.  ' };
    const rows = assembleHomeRows({
      libraryRows: [
        { id: ROW_CONTINUE_WATCHING, title: 'Continue Watching', cardStyle: 'LANDSCAPE_16_9', items: [resume] },
        { id: ROW_RECENTLY_ADDED, title: 'Recently Added', cardStyle: 'POSTER_2_3', items: [film] },
      ],
    });
    const band = tonightBand(rows, 100);
    const shown = withoutBandResume(rows, band);
    const heroes = homeHeroes(band, shown, (row, key) => `${row}:${key}`);
    const pick = heroes.get('band:pick-film');
    expect(pick?.reason).toBe('New on your server');
    expect(pick?.hint).toBe('pick');
    expect(pick?.line).toBe('2024 · 1h 48m');
    expect(pick?.synopsis).toBe('A lone gunfighter.');
    const resumeHero = heroes.get('band:resume');
    expect(resumeHero?.reason).toBeNull();
    expect(resumeHero?.hint).toBe('resume');
    expect(resumeHero?.line).toBe(bandResumeLine(resume));
    const row = heroes.get(`${ROW_RECENTLY_ADDED}:film`);
    expect(row?.reason).toBe(shown.find((candidate) => candidate.id === ROW_RECENTLY_ADDED)?.title);
    expect(row?.hint).toBeNull();
    expect(heroArtPath(homeHero({ ...film, artPath: null, landscapePath: '/l/film' }, null))).toBe('/l/film');
  });

  it('groups new seasons and episodes by the show and sorts by newest addition', () => {
    const related = (key: string, type: string, show: string, added: number, number: number) => ({
      ...sampleItem({ ratingKey: key, title: key, type, episodeNumber: number, libraryAddedAt: added }),
      parentRatingKey: type === 'season' ? show : undefined,
      grandparentRatingKey: show,
    });
    const groups = groupRecentlyAdded([
      related('s1', 'season', 'one', 1, 1), related('s2', 'season', 'one', 4, 2),
      related('e1', 'episode', 'one', 12, 1), related('e2', 'episode', 'two', 7, 2),
      related('e3', 'episode', 'two', 8, 3), related('s3', 'season', 'three', 5, 1),
      related('e4', 'episode', 'four', 4, 4),
    ]);
    expect(groups.map(({ item, addedAt, label }) => [item.ratingKey, addedAt, label])).toEqual([
      ['s2', 12, '2 new seasons'], ['e3', 8, '2 new episodes'],
      ['s3', 5, 'Season 1 added'], ['e4', 4, 'New episode'],
    ]);
  });

  it('reuses fresh secondary data and rejects a credentialed artwork descriptor', () => {
    const saved: HomeSnapshot = {
      serverId: 'server', savedAtMs: 1_100_000, secondarySavedAtMs: 1_000_000, relatedSeedKey: 'seed',
      libraryRows: [], watchlist: [], discoverRows: [], becauseYouWatchedTitle: null,
      relatedItems: [], genres: [],
    };
    expect(homeRequestBudget(saved, 1_001_000)).toEqual({ reloadSecondaries: false, reloadRecommendations: true, relatedSeedKey: 'seed' });
    expect(homeRequestBudget(saved, 2_000_000).reloadSecondaries).toBe(true);
    expect(homeRequestBudget(saved, 1_001_000, true).reloadSecondaries).toBe(true);
    expect(homeRequestBudget(null, 2_000_000).reloadSecondaries).toBe(true);
    expect(homeArtDescriptor('/art/1', HOME_CONTINUE_SIZE)).toEqual({ path: '/art/1', ...HOME_CONTINUE_SIZE });
    expect(homeArtDescriptor('/art/1?signature=example', HOME_CONTINUE_SIZE)).toBeUndefined();
  });

  it('keeps every card for a same-scope Back and clears it on server reset', () => {
    const items = Array.from({ length: 30 }, (_, index) => sampleItem({
      ratingKey: String(index), title: `Title ${index}`,
    }));
    const snapshot: HomeSnapshot = {
      serverId: 'server', savedAtMs: 1, libraryRows: [
        { id: ROW_RECENTLY_ADDED, title: 'Recently Added', cardStyle: 'POSTER_2_3', items },
      ],
      watchlist: [], discoverRows: [], relatedItems: [], genres: [], becauseYouWatchedTitle: null,
    };
    const store = new HomeSnapshotStore(() => null);
    store.remember(snapshot, 'first-account');
    expect(store.load('server', 'first-account')?.libraryRows[0]?.items[29]).toBe(items[29]);
    expect(store.load('server', 'other-account')).toBeNull();
    expect(store.load('other-server', 'first-account')).toBeNull();
    store.clear('server');
    expect(store.load('server', 'first-account')).toBeNull();
  });

});
