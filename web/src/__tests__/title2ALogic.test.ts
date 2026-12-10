import { describe, expect, it, vi } from 'vitest';
import type { PlexMetadataDto, SelectedServer } from '../data/plexModels';
import type { PlexSeason } from '../data/plexShow';
import type { WatchlistSnapshot } from '../data/reelhouseContracts';
import type { TitleEntry } from '../nav/routes';
import {
  availableTitleTabs,
  buildScopedMarkPlan,
  castInitials,
  deriveShowActionContext,
  extractTitleMediaBadges,
  extractTitleRatings,
  formatAudioSubtitleSummary,
  formatDirectorStudioLine,
  formatEpisodeHeading,
  orderSeasonsSpecialsLast,
  pickSeasonAnchorEpisode,
  reduceTitleFocus,
  resolveBackdropPath,
  resolveEffectiveActiveTab,
  resolveShowLanding,
  usesSeasonDropdown,
  type TitleFocusState,
  type TitleTab,
} from '../ui/detail/titleLogic';
import { MutationQueue } from '../data/mutationQueue';

const hookRuntime = vi.hoisted(() => {
  type Slot =
    | { kind: 'state'; value: unknown }
    | { kind: 'ref'; ref: { current: unknown } }
    | { kind: 'callback'; fn: unknown; deps: readonly unknown[] | undefined }
    | { kind: 'effect'; deps: readonly unknown[] | undefined; cleanup?: () => void };

  let slots: Slot[] = [];
  let cursor = 0;
  let pendingEffects: Array<{ index: number; effect: () => void | (() => void) }> = [];
  let onStateChange: (() => void) | null = null;
  let rendering = false;
  let queuedRerender = false;

  const depsChanged = (
    prev: readonly unknown[] | undefined,
    next: readonly unknown[] | undefined,
  ) => {
    if (!prev || !next || prev.length !== next.length) return true;
    for (let i = 0; i < prev.length; i += 1) {
      if (!Object.is(prev[i], next[i])) return true;
    }
    return false;
  };

  return {
    reset() {
      for (const slot of slots) {
        if (slot.kind === 'effect') slot.cleanup?.();
      }
      slots = [];
      cursor = 0;
      pendingEffects = [];
      onStateChange = null;
      rendering = false;
      queuedRerender = false;
    },
    mount<T>(renderFn: () => T) {
      this.reset();
      let latest!: T;
      let renderCount = 0;
      const runRender = () => {
        if (rendering) {
          queuedRerender = true;
          return;
        }
        do {
          queuedRerender = false;
          renderCount += 1;
          if (renderCount > 40) {
            throw new Error(`Exceeded max renders (${renderCount}); possible refetch loop`);
          }
          rendering = true;
          cursor = 0;
          pendingEffects = [];
          try {
            latest = renderFn();
          } finally {
            rendering = false;
          }
          const effects = pendingEffects;
          pendingEffects = [];
          for (const item of effects) {
            const slot = slots[item.index] as Extract<Slot, { kind: 'effect' }>;
            slot.cleanup?.();
            const cleanup = item.effect();
            slot.cleanup = typeof cleanup === 'function' ? cleanup : undefined;
          }
        } while (queuedRerender);
      };
      onStateChange = runRender;
      runRender();
      return {
        get current() {
          return latest;
        },
        get renderCount() {
          return renderCount;
        },
        rerender: runRender,
        unmount: () => this.reset(),
      };
    },
    useState<T>(initial: T | (() => T)): [T, (next: T | ((prev: T) => T)) => void] {
      const idx = cursor++;
      if (!slots[idx]) {
        const value = typeof initial === 'function' ? (initial as () => T)() : initial;
        slots[idx] = { kind: 'state', value };
      }
      const slot = slots[idx] as Extract<Slot, { kind: 'state' }>;
      const setState = (next: T | ((prev: T) => T)) => {
        const nextVal =
          typeof next === 'function' ? (next as (prev: T) => T)(slot.value as T) : next;
        if (!Object.is(slot.value, nextVal)) {
          slot.value = nextVal;
          onStateChange?.();
        }
      };
      return [slot.value as T, setState];
    },
    useRef<T>(initial: T): { current: T } {
      const idx = cursor++;
      if (!slots[idx]) {
        slots[idx] = { kind: 'ref', ref: { current: initial } };
      }
      return (slots[idx] as Extract<Slot, { kind: 'ref' }>).ref as { current: T };
    },
    useCallback<T>(fn: T, deps?: readonly unknown[]): T {
      const idx = cursor++;
      const existing = slots[idx] as Extract<Slot, { kind: 'callback' }> | undefined;
      if (!existing || depsChanged(existing.deps, deps)) {
        slots[idx] = { kind: 'callback', fn, deps };
      }
      return (slots[idx] as Extract<Slot, { kind: 'callback' }>).fn as T;
    },
    useEffect(effect: () => void | (() => void), deps?: readonly unknown[]) {
      const idx = cursor++;
      const existing = slots[idx] as Extract<Slot, { kind: 'effect' }> | undefined;
      if (!existing) {
        slots[idx] = { kind: 'effect', deps };
        pendingEffects.push({ index: idx, effect });
      } else if (depsChanged(existing.deps, deps)) {
        existing.deps = deps;
        pendingEffects.push({ index: idx, effect });
      }
    },
  };
});

vi.mock('react', () => ({
  useState: hookRuntime.useState,
  useRef: hookRuntime.useRef,
  useCallback: hookRuntime.useCallback,
  useEffect: hookRuntime.useEffect,
}));

import { useDetailLoader, type DetailLoaderServerApi } from '../ui/detail/useDetailLoader';

function makeEpisode(
  key: string,
  season: number,
  index: number,
  opts: Partial<PlexMetadataDto> = {},
): PlexMetadataDto {
  return {
    ratingKey: key,
    key: `/library/metadata/${key}`,
    type: 'episode',
    title: opts.title ?? `Episode ${index}`,
    parentIndex: season,
    index,
    viewCount: opts.viewCount ?? 0,
    viewOffset: opts.viewOffset ?? 0,
    duration: opts.duration ?? 54 * 60_000,
    genres: [],
    media: [],
    ...opts,
  };
}

function makeSeason(key: string, index: number, episodes: PlexMetadataDto[]): PlexSeason {
  return {
    metadata: {
      ratingKey: key,
      key: `/library/metadata/${key}`,
      type: 'season',
      title: index === 0 ? 'Specials' : `Season ${index}`,
      index,
      leafCount: episodes.length,
      viewedLeafCount: episodes.filter((e) => (e.viewCount ?? 0) > 0).length,
      genres: [],
      media: [],
    },
    episodes,
  };
}

describe('Title2ALogicTest', () => {
  it('follows the CONCEPT 4.8 title focus map', () => {
    const tabs: TitleTab[] = ['episodes', 'more', 'cast', 'details'];
    const initial: TitleFocusState = {
      zone: 'actions',
      activeTab: 'episodes',
      availableTabs: tabs,
      hasSecondContentRow: true,
    };

    const downToAnchor = reduceTitleFocus(initial, 'down');
    expect(downToAnchor.state.zone).toBe('contentRow0');
    expect(downToAnchor.effect).toEqual({ kind: 'focusTabAnchor', tab: 'episodes' });

    const downToSecond = reduceTitleFocus(downToAnchor.state, 'down');
    expect(downToSecond.state.zone).toBe('contentRow1');
    expect(downToSecond.effect).toEqual({ kind: 'focusSecondContentRow' });

    const backFromContent = reduceTitleFocus(downToSecond.state, 'back');
    expect(backFromContent.state.zone).toBe('actions');
    expect(backFromContent.effect).toEqual({ kind: 'scrollTopAndFocusPrimary' });

    const backFromActions = reduceTitleFocus(backFromContent.state, 'back');
    expect(backFromActions.effect).toEqual({ kind: 'popScreen' });

    const upToTabs = reduceTitleFocus(downToAnchor.state, 'up');
    expect(upToTabs.state.zone).toBe('tabs');
    expect(upToTabs.effect).toEqual({ kind: 'focusTab', tab: 'episodes' });

    const nextTab = reduceTitleFocus(upToTabs.state, 'right');
    expect(nextTab.state.activeTab).toBe('more');
    expect(nextTab.effect).toEqual({ kind: 'focusTab', tab: 'more' });

    const upToActions = reduceTitleFocus(nextTab.state, 'up');
    expect(upToActions.state.zone).toBe('actions');
    expect(upToActions.effect).toEqual({ kind: 'focusPrimaryAction' });

    const downOnDetails = reduceTitleFocus(
      { zone: 'tabs', activeTab: 'details', availableTabs: tabs, hasSecondContentRow: false },
      'down',
    );
    expect(downOnDetails.state.zone).toBe('tabs');
    expect(downOnDetails.effect).toEqual({ kind: 'stay' });
  });

  it('resolves plain, season, and episode entries with Specials ordered last', () => {
    const s0 = makeSeason('s0', 0, [makeEpisode('e01', 0, 1, { title: 'Special One' })]);
    const s1 = makeSeason('s1', 1, [
      makeEpisode('e11', 1, 1, { viewCount: 1 }),
      makeEpisode('e12', 1, 2, { title: 'Lovesick Danny', viewOffset: 5 * 60_000 }),
      makeEpisode('e13', 1, 3),
    ]);
    const s2 = makeSeason('s2', 2, [makeEpisode('e21', 2, 1), makeEpisode('e22', 2, 2)]);

    const ordered = orderSeasonsSpecialsLast([s0, s2, s1]);
    expect(ordered.map((s) => s.metadata.ratingKey)).toEqual(['s1', 's2', 's0']);

    expect(resolveShowLanding({ key: 'show1' }, ordered, s1.episodes[1])).toEqual({
      seasonKey: 's1',
      episodeKey: 'e12',
      openDetails: false,
    });

    expect(resolveShowLanding({ key: 'show1', seasonKey: 's2' }, ordered, s1.episodes[1])).toEqual({
      seasonKey: 's2',
      episodeKey: 'e21',
      openDetails: false,
    });

    expect(
      resolveShowLanding({ key: 'show1', episodeKey: 'e22', openDetails: true }, ordered, s1.episodes[1]),
    ).toEqual({
      seasonKey: 's2',
      episodeKey: 'e22',
      openDetails: true,
    });

    expect(
      resolveShowLanding({ key: 'show1', episodeKey: 'e22' }, ordered, s1.episodes[1]),
    ).toEqual({
      seasonKey: 's2',
      episodeKey: 'e22',
      openDetails: true,
    });

    expect(pickSeasonAnchorEpisode(s1, 'e13')?.ratingKey).toBe('e13');
    expect(pickSeasonAnchorEpisode(s1, null)?.ratingKey).toBe('e12');
  });

  it('switches season picker from chips to dropdown above 6 seasons', () => {
    const six = Array.from({ length: 6 }, (_, i) => makeSeason(`s${i + 1}`, i + 1, [makeEpisode(`e${i + 1}`, i + 1, 1)]));
    const eleven = Array.from({ length: 11 }, (_, i) => makeSeason(`s${i + 1}`, i + 1, [makeEpisode(`e${i + 1}`, i + 1, 1)]));
    expect(usesSeasonDropdown(six)).toBe(false);
    expect(usesSeasonDropdown(eleven)).toBe(true);
  });

  it('matches scoped mark confirm count 1:1 with exact episode write list', () => {
    const episodes = Array.from({ length: 13 }, (_, idx) => {
      const n = idx + 1;
      if (n <= 3) return makeEpisode(`e${n}`, 1, n, { viewCount: 1 });
      if (n === 4) return makeEpisode('e4', 1, 4, { title: 'Lovesick Danny', viewOffset: 5 * 60_000 });
      return makeEpisode(`e${n}`, 1, n);
    });

    const plan = buildScopedMarkPlan('season', 'Season 1', 'Below Deck Mediterranean', episodes, true);
    expect(plan).not.toBeNull();
    expect(plan!.episodesToWrite.length).toBe(10);
    expect(plan!.confirmTitle).toBe('Mark Season 1 watched?');
    expect(plan!.confirmActionLabel).toBe('Mark 10 watched');
    expect(plan!.confirmBody).toContain('10 episodes');
    expect(plan!.confirmBody).toContain('S1 E4 loses its resume point.');
    expect(plan!.episodesToWrite.map((e) => e.ratingKey)).toEqual([
      'e4', 'e5', 'e6', 'e7', 'e8', 'e9', 'e10', 'e11', 'e12', 'e13',
    ]);

    const unwatched = buildScopedMarkPlan('season', 'Season 1', 'Below Deck Mediterranean', episodes, false);
    expect(unwatched!.episodesToWrite.length).toBe(4);
    expect(unwatched!.confirmActionLabel).toBe('Mark 4 unwatched');
  });

  it('derives show actions with optimistic overlay and extracts ratings/badges/summary', () => {
    const s1 = makeSeason('s1', 1, [
      makeEpisode('e1', 1, 1, { title: 'Pilot', viewCount: 1 }),
      makeEpisode('e2', 1, 2, { title: 'Lovesick Danny', viewOffset: 5 * 60_000, duration: 54 * 60_000 }),
      makeEpisode('e3', 1, 3, { title: 'Next One' }),
    ]);
    const show: PlexMetadataDto = {
      ratingKey: 'show1',
      key: '/library/metadata/show1',
      type: 'show',
      title: 'Below Deck Mediterranean',
      leafCount: 3,
      viewedLeafCount: 1,
      ratingImage: 'rottentomatoes://image.rating.ripe',
      rating: 9.2,
      audienceRatingImage: 'rottentomatoes://image.rating.upright',
      audienceRating: 9.5,
      directors: [{ tag: 'Denis Villeneuve' }],
      studio: 'Legendary Pictures',
      genres: [],
      media: [
        {
          videoResolution: '1080',
          audioChannels: 6,
          audioProfile: 'eac3 atmos',
          parts: [
            {
              key: '/part/1',
              streams: [
                { streamType: 2, selected: true, default: true, language: 'English', channels: 6, profile: 'eac3 atmos' },
                { streamType: 3, selected: true, default: false, language: 'English', forced: true },
                { streamType: 3, selected: false, default: false, language: 'English', hearingImpaired: true },
              ],
            },
          ],
        },
      ],
    };

    const before = deriveShowActionContext(show, [s1], s1.episodes[1]);
    expect(before.state).toBe('in_progress');
    expect(before.buttonLabel).toBe('Resume S1 E2');
    expect(before.buttonSublabel).toBe('49 min left');
    expect(before.headingLine).toBe('Continue S1 E2 · Lovesick Danny');

    const after = deriveShowActionContext(show, [s1], s1.episodes[1], {
      pending: { kind: 'watched', key: 'e2', watched: true },
      inFlight: [],
      failure: null,
    });
    expect(after.state).toBe('next_unwatched');
    expect(after.buttonLabel).toBe('Play S1 E3');
    expect(after.watchedCount).toBe(2);

    expect(extractTitleRatings(show).map((r) => r.valueText)).toEqual(['92%', '95%']);
    expect(extractTitleMediaBadges(show)).toEqual(['1080p', 'Dolby Atmos', '5.1', 'CC']);
    expect(formatAudioSubtitleSummary(show)).toBe(
      'English · Dolby Atmos 5.1 · Subtitles English (Forced), 1 more',
    );
    expect(formatDirectorStudioLine(show)).toBe('Directed by Denis Villeneuve · Legendary Pictures');
    expect(castInitials('Timothée Chalamet')).toBe('TC');
    expect(castInitials('Zendaya')).toBe('Z');
    expect(
      availableTitleTabs({
        isShow: false,
        episodesLoading: false,
        hasSeasons: false,
        hasRelated: false,
        hasCastOrCrew: false,
        hasDetails: true,
      }),
    ).toEqual(['details']);
    expect(buildScopedMarkPlan('show', 'Show', 'X', [], true)).toBeNull();
  });

  it('keeps the Episodes tab when a show fails to load its seasons', () => {
    const input = {
      isShow: true,
      episodesLoading: false,
      hasSeasons: false,
      episodesError: "Couldn't load episodes.",
      hasRelated: false,
      hasCastOrCrew: true,
      hasDetails: false,
    };
    expect(availableTitleTabs(input)).toEqual(['episodes', 'cast']);
    expect(availableTitleTabs({ ...input, isShow: false })).toEqual(['cast']);
    expect(availableTitleTabs({ ...input, episodesError: null })).toEqual(['cast']);
  });

  it('loads show header and episodes once without refetching on episodesLoaded or fresh entry references', async () => {
    const server: SelectedServer = {
      id: 'srv-1',
      name: 'Media',
      baseUrl: 'https://plex.example.test',
      accessToken: 'tok-1',
      connectionKind: 'local',
    };
    const ep4 = makeEpisode('26044', 1, 4, {
      title: 'Lovesick Danny',
      viewOffset: 325_530,
      duration: 54 * 60_000,
    });
    const show: PlexMetadataDto = {
      ratingKey: '19517',
      key: '/library/metadata/19517',
      type: 'show',
      title: 'Below Deck Mediterranean',
      childCount: 11,
      genres: [],
      media: [],
    };
    const loadedSeasons = [
      makeSeason('s1', 1, [makeEpisode('26041', 1, 1, { viewCount: 1 }), ep4]),
      makeSeason('s2', 2, [makeEpisode('26051', 2, 1)]),
    ];

    const fetchShowHeader = vi.fn<DetailLoaderServerApi['fetchShowHeader']>(async () => ({
      metadata: show,
      onDeckEpisode: ep4,
    }));
    const fetchShowEpisodes = vi.fn<DetailLoaderServerApi['fetchShowEpisodes']>(
      async () => loadedSeasons,
    );
    const resolveEntry = vi.fn<DetailLoaderServerApi['resolveEntry']>(async () => ({
      key: '19517',
      seasonKey: 's1',
      episodeKey: '26044',
    }));

    const snapshot: WatchlistSnapshot = {
      version: 1,
      items: [],
      loaded: true,
      absentKeys: new Set(),
    };
    const catalog = {
      watchlistStore: { getState: () => snapshot },
      related: vi.fn(async () => []),
      membership: vi.fn(async () => 'notMember' as const),
    };
    const sessionStore = { getOrCreateClientId: () => 'client-1' };

    const serverApi: DetailLoaderServerApi = {
      fetchShowHeader,
      fetchShowEpisodes,
      resolveEntry,
    };

    // Simulate AppRoutes constructing a fresh TitleEntry object literal on every render.
    let currentEntry: TitleEntry = { key: '19517', episodeKey: '26044', openDetails: false };
    const mounted = hookRuntime.mount(() =>
      useDetailLoader({
        server,
        entry: { ...currentEntry },
        serverApi,
        catalog,
        sessionStore,
        onEmptyKey: () => {},
      }),
    );

    const flush = async () => {
      for (let i = 0; i < 6; i += 1) {
        await Promise.resolve();
      }
    };

    await flush();

    // Header and episodes must each be fetched exactly once (regression guard for refetch loop).
    expect(fetchShowHeader).toHaveBeenCalledTimes(1);
    expect(fetchShowEpisodes).toHaveBeenCalledTimes(1);
    expect(mounted.current.episodesLoaded).toBe(true);
    expect(mounted.current.isLoadingEpisodes).toBe(false);
    expect(mounted.current.seasons.map((s) => s.metadata.ratingKey)).toEqual(['s1', 's2']);

    // Requested episode landing opens EpisodePanel for S1 E4 (26044).
    const landing = resolveShowLanding(
      mounted.current.resolvedEntry,
      mounted.current.seasons,
      mounted.current.onDeckEpisode,
    );
    expect(landing).toEqual({
      seasonKey: 's1',
      episodeKey: '26044',
      openDetails: true,
    });

    // Re-rendering with a brand-new entry object carrying the same primitives must not refetch.
    mounted.rerender();
    mounted.rerender();
    await flush();
    expect(fetchShowHeader).toHaveBeenCalledTimes(1);
    expect(fetchShowEpisodes).toHaveBeenCalledTimes(1);

    // Navigating to a different show triggers exactly one fresh load.
    currentEntry = { key: '99999' };
    mounted.rerender();
    await flush();
    expect(fetchShowHeader).toHaveBeenCalledTimes(2);
    expect(fetchShowEpisodes).toHaveBeenCalledTimes(2);

    mounted.unmount();
  });

  it('formats episode headings with S1 E4 vocabulary, normalizes active tab, and falls back backdrop to poster', () => {
    expect(formatEpisodeHeading(makeEpisode('26044', 1, 4, { title: 'Lovesick Danny' }))).toBe(
      'S1 E4 · Lovesick Danny',
    );
    expect(formatEpisodeHeading(makeEpisode('26001', 0, 1, { title: 'Pilot' }))).toBe(
      'Special 1 · Pilot',
    );
    expect(resolveEffectiveActiveTab('more', ['cast', 'details'])).toBe('cast');
    expect(resolveEffectiveActiveTab('details', ['cast', 'details'])).toBe('details');
    expect(resolveBackdropPath('/art.jpg', '/seed.jpg', '/poster.jpg', '/seed-poster.jpg')).toBe('/art.jpg');
    expect(resolveBackdropPath(null, ' ', '/poster.jpg', '/seed-poster.jpg')).toBe('/poster.jpg');
    expect(resolveBackdropPath(null, null, null, '/seed-poster.jpg')).toBe('/seed-poster.jpg');
    expect(resolveBackdropPath(null, null, null, null)).toBeNull();
  });

  it('stages un-normalized episode entry immediately and sends exact watched keys with Undo and cancel guards', async () => {
    const server: SelectedServer = {
      id: 'srv-1',
      name: 'Media',
      baseUrl: 'https://plex.example.test',
      accessToken: 'tok-1',
      connectionKind: 'local',
    };
    const ep4 = makeEpisode('26044', 1, 4, { title: 'Lovesick Danny', viewOffset: 325_530 });
    const ep5 = makeEpisode('26045', 1, 5, { title: 'My Big Fat Greek Threesome' });
    const show: PlexMetadataDto = {
      ratingKey: '19517',
      key: '/library/metadata/19517',
      type: 'show',
      title: 'Below Deck Mediterranean',
      childCount: 11,
      genres: [],
      media: [],
    };
    let resolveEpisodes!: (seasons: PlexSeason[]) => void;
    const episodesPromise = new Promise<PlexSeason[]>((res) => {
      resolveEpisodes = res;
    });

    const serverApi: DetailLoaderServerApi = {
      fetchShowHeader: vi.fn(async (_s, _c, key) =>
        key === '26045' ? { metadata: ep5, onDeckEpisode: null } : { metadata: show, onDeckEpisode: ep4 },
      ),
      resolveEntry: vi.fn(async (_s, _c, anyKey) => ({
        key: '19517',
        seasonKey: 's1',
        episodeKey: anyKey,
        openDetails: false,
      })),
      fetchShowEpisodes: vi.fn(() => episodesPromise),
    };
    const snapshot: WatchlistSnapshot = {
      version: 1,
      items: [],
      loaded: true,
      absentKeys: new Set(),
    };
    const catalog = {
      watchlistStore: { getState: () => snapshot },
      related: vi.fn(async () => []),
      membership: vi.fn(async () => 'notMember' as const),
    };

    const sessionStore = { getOrCreateClientId: () => 'client-1' };

    const mounted = hookRuntime.mount(() =>
      useDetailLoader({
        server,
        entry: { key: '26045' },
        serverApi,
        catalog,
        sessionStore,
        onEmptyKey: () => {},
      }),
    );

    for (let i = 0; i < 8; i += 1) await Promise.resolve();

    // Header + entryEpisode publish BEFORE fetchShowEpisodes resolves.
    expect(mounted.current.metadata?.ratingKey).toBe('19517');
    expect(mounted.current.entryEpisode?.ratingKey).toBe('26045');
    expect(mounted.current.isLoadingEpisodes).toBe(true);
    expect(mounted.current.episodesLoaded).toBe(false);

    resolveEpisodes([makeSeason('s1', 1, [ep4, ep5])]);
    for (let i = 0; i < 8; i += 1) await Promise.resolve();
    expect(mounted.current.episodesLoaded).toBe(true);
    mounted.unmount();

    // Exact watched-action keys via MutationQueue: Undo sends 0 writes, cancelWatched sends 0 writes,
    // and committing sends ONLY that exact episode key (never show/season).
    vi.useFakeTimers();
    try {
      const writes: Array<{ kind: string; key: string; watched?: boolean }> = [];
      const queue = new MutationQueue(
        async () => ({ authToken: 'tok-1', clientId: 'c1', server }),
        async (_session, action) => {
          if (action.kind === 'watched') {
            writes.push({ kind: action.kind, key: action.key, watched: action.watched });
          }
        },
        () => {},
        5000,
      );

      // Undo cancels with zero writes
      await queue.enqueue({ kind: 'watched', key: '3791', watched: true });
      expect(queue.undo()).toBe(true);
      await vi.advanceTimersByTimeAsync(6000);
      expect(writes).toEqual([]);

      // Playback start cancels pending watched write for that key with zero writes
      await queue.enqueue({ kind: 'watched', key: '26044', watched: true });
      expect(queue.cancelWatched('26044')).toBe(true);
      await vi.advanceTimersByTimeAsync(6000);
      expect(writes).toEqual([]);

      // Expiry commits ONLY that exact episode key
      await queue.enqueue({ kind: 'watched', key: '26044', watched: true });
      await vi.advanceTimersByTimeAsync(5100);
      expect(writes).toEqual([{ kind: 'watched', key: '26044', watched: true }]);
    } finally {
      vi.useRealTimers();
    }
  });

  it('loads a normalized non-On-Deck episode independently even when the season rail fails', async () => {
    const server: SelectedServer = {
      id: 'srv-1',
      name: 'Media',
      baseUrl: 'https://plex.example.test',
      accessToken: 'tok-1',
      connectionKind: 'local',
    };
    const epOnDeck = makeEpisode('26044', 1, 4, { title: 'Lovesick Danny', viewOffset: 325_530 });
    const epRecent = makeEpisode('26099', 2, 7, { title: 'Anchor Down', summary: 'Rough seas ahead.' });
    const show: PlexMetadataDto = {
      ratingKey: '19517',
      key: '/library/metadata/19517',
      type: 'show',
      title: 'Below Deck Mediterranean',
      childCount: 11,
      genres: [],
      media: [],
    };
    const fetchMetadata = vi.fn(async () => epRecent).mockRejectedValueOnce(new Error('targeted metadata failed'));
    const serverApi: DetailLoaderServerApi = {
      fetchShowHeader: vi.fn(async () => ({ metadata: show, onDeckEpisode: epOnDeck })),
      resolveEntry: vi.fn(async () => ({ key: '19517', seasonKey: 's2', episodeKey: '26099', openDetails: true })),
      fetchShowEpisodes: vi.fn(async () => {
        throw new Error('season rail failed');
      }),
      fetchMetadata,
    };
    const snapshot: WatchlistSnapshot = {
      version: 1,
      items: [],
      loaded: true,
      absentKeys: new Set(),
    };
    const catalog = {
      watchlistStore: { getState: () => snapshot },
      related: vi.fn(async () => []),
      membership: vi.fn(async () => 'notMember' as const),
    };
    const sessionStore = { getOrCreateClientId: () => 'client-1' };

    const mounted = hookRuntime.mount(() =>
      useDetailLoader({
        server,
        entry: { key: '19517', seasonKey: 's2', episodeKey: '26099', openDetails: true },
        serverApi,
        catalog,
        sessionStore,
        onEmptyKey: () => {},
      }),
    );

    for (let i = 0; i < 8; i += 1) await Promise.resolve();

    expect(fetchMetadata).toHaveBeenCalledTimes(1);
    expect(mounted.current.entryEpisode).toBeNull();
    expect(mounted.current.entryEpisodeError).toBe("Couldn't load this episode.");
    mounted.current.retryEntryEpisode();
    for (let i = 0; i < 8; i += 1) await Promise.resolve();

    expect(fetchMetadata).toHaveBeenCalledTimes(2);
    expect(serverApi.fetchShowEpisodes).toHaveBeenCalledTimes(1);
    expect(mounted.current.entryEpisodeError).toBeNull();
    expect(mounted.current.metadata?.ratingKey).toBe('19517');
    expect(mounted.current.onDeckEpisode?.ratingKey).toBe('26044');
    expect(mounted.current.entryEpisode?.ratingKey).toBe('26099');
    expect(mounted.current.episodesError).toBe("Couldn't load episodes from Media.");
    expect(mounted.current.seasons).toEqual([]);
    mounted.unmount();

    // Matching On Deck episode skips redundant fetchMetadata call.
    fetchMetadata.mockClear();
    const mountedOnDeck = hookRuntime.mount(() =>
      useDetailLoader({
        server,
        entry: { key: '19517', seasonKey: 's1', episodeKey: '26044', openDetails: true },
        serverApi,
        catalog,
        sessionStore,
        onEmptyKey: () => {},
      }),
    );
    for (let i = 0; i < 8; i += 1) await Promise.resolve();
    expect(fetchMetadata).not.toHaveBeenCalled();
    expect(mountedOnDeck.current.onDeckEpisode?.ratingKey).toBe('26044');
    mountedOnDeck.unmount();
  });
});
