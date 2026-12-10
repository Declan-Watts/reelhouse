import {
  isMetadataEpisode,
  isMetadataShow,
  isMetadataWatched,
  type PlexMetadataDto,
  type PlexStreamDto,
} from '../../data/plexModels';
import { seasonTotal, seasonWatched, selectContinueEpisode, type PlexSeason } from '../../data/plexShow';
import type { MutationState } from '../../data/reelhouseContracts';
import type { TitleEntry } from '../../nav/routes';
import {
  formatCount,
  formatDate,
  formatEpisodeCode,
  formatEpisodeJoined,
  formatMediaBadges,
  formatRating,
  formatRuntime,
  formatSeasonName,
  formatTimeLeft,
  formatTrackLabel,
  isSdhSubtitleStream,
  showHeadingLine,
  showPrimaryAction,
  Vocabulary,
  type RatingDisplay,
  type ShowActionState,
} from '../kit/vocabulary';
import { TitleCopy } from './titleCopy';

export const SEASON_CHIP_MAX = 6;
export const MAX_CAST_DISPLAY = 20;

export type TitleTab = 'episodes' | 'more' | 'cast' | 'details';

export const TITLE_TAB_LABELS: Readonly<Record<TitleTab, string>> = {
  episodes: 'Episodes',
  more: 'More like this',
  cast: 'Cast and crew',
  details: 'Details',
};

export type TitleFocusZone = 'actions' | 'tabs' | 'contentRow0' | 'contentRow1';
export type TitleNavKey = 'up' | 'down' | 'left' | 'right' | 'back';

export interface TitleFocusState {
  readonly zone: TitleFocusZone;
  readonly activeTab: TitleTab;
  readonly availableTabs: readonly TitleTab[];
  readonly hasSecondContentRow: boolean;
}

export type TitleFocusEffect =
  | { readonly kind: 'stay' }
  | { readonly kind: 'focusPrimaryAction' }
  | { readonly kind: 'scrollTopAndFocusPrimary' }
  | { readonly kind: 'popScreen' }
  | { readonly kind: 'focusTab'; readonly tab: TitleTab }
  | { readonly kind: 'focusTabAnchor'; readonly tab: TitleTab }
  | { readonly kind: 'focusSecondContentRow' }
  | { readonly kind: 'moveWithinRow' };

export interface TitleFocusTransition {
  readonly state: TitleFocusState;
  readonly effect: TitleFocusEffect;
}

/**
 * Pure focus map reducer implementing CONCEPT 4.8 Title focus map (movie and show).
 */
export function reduceTitleFocus(
  current: TitleFocusState,
  key: TitleNavKey,
): TitleFocusTransition {
  const tabs = current.availableTabs;
  const activeTab: TitleTab = tabs.includes(current.activeTab)
    ? current.activeTab
    : (tabs[0] ?? 'details');
  const normalized: TitleFocusState = { ...current, activeTab };

  switch (key) {
    case 'back':
      if (normalized.zone === 'actions') {
        return { state: normalized, effect: { kind: 'popScreen' } };
      }
      return {
        state: { ...normalized, zone: 'actions' },
        effect: { kind: 'scrollTopAndFocusPrimary' },
      };

    case 'down':
      if (normalized.zone === 'actions') {
        if (tabs.length === 0) return { state: normalized, effect: { kind: 'stay' } };
        if (activeTab === 'details') {
          return {
            state: { ...normalized, zone: 'tabs' },
            effect: { kind: 'focusTab', tab: activeTab },
          };
        }
        return {
          state: { ...normalized, zone: 'contentRow0' },
          effect: { kind: 'focusTabAnchor', tab: activeTab },
        };
      }
      if (normalized.zone === 'tabs') {
        if (activeTab === 'details') {
          return { state: normalized, effect: { kind: 'stay' } };
        }
        return {
          state: { ...normalized, zone: 'contentRow0' },
          effect: { kind: 'focusTabAnchor', tab: activeTab },
        };
      }
      if (normalized.zone === 'contentRow0') {
        if (normalized.hasSecondContentRow) {
          return {
            state: { ...normalized, zone: 'contentRow1' },
            effect: { kind: 'focusSecondContentRow' },
          };
        }
        return { state: normalized, effect: { kind: 'stay' } };
      }
      return { state: normalized, effect: { kind: 'stay' } };

    case 'up':
      if (normalized.zone === 'actions') {
        return { state: normalized, effect: { kind: 'stay' } };
      }
      if (normalized.zone === 'tabs') {
        return {
          state: { ...normalized, zone: 'actions' },
          effect: { kind: 'focusPrimaryAction' },
        };
      }
      if (normalized.zone === 'contentRow0') {
        return {
          state: { ...normalized, zone: 'tabs' },
          effect: { kind: 'focusTab', tab: activeTab },
        };
      }
      return {
        state: { ...normalized, zone: 'contentRow0' },
        effect: { kind: 'focusTabAnchor', tab: activeTab },
      };

    case 'left':
      if (normalized.zone === 'tabs') {
        const idx = tabs.indexOf(activeTab);
        if (idx > 0) {
          const prev = tabs[idx - 1]!;
          return {
            state: { ...normalized, activeTab: prev },
            effect: { kind: 'focusTab', tab: prev },
          };
        }
        return { state: normalized, effect: { kind: 'stay' } };
      }
      return { state: normalized, effect: { kind: 'moveWithinRow' } };

    case 'right':
      if (normalized.zone === 'tabs') {
        const idx = tabs.indexOf(activeTab);
        if (idx >= 0 && idx + 1 < tabs.length) {
          const next = tabs[idx + 1]!;
          return {
            state: { ...normalized, activeTab: next },
            effect: { kind: 'focusTab', tab: next },
          };
        }
        return { state: normalized, effect: { kind: 'stay' } };
      }
      return { state: normalized, effect: { kind: 'moveWithinRow' } };
  }
}

export function availableTitleTabs(params: {
  isShow: boolean;
  episodesLoading: boolean;
  hasSeasons: boolean;
  episodesError?: string | null;
  hasRelated: boolean;
  hasCastOrCrew: boolean;
  hasDetails: boolean;
}): TitleTab[] {
  const tabs: TitleTab[] = [];
  if (params.isShow && (params.episodesLoading || params.hasSeasons || params.episodesError != null)) tabs.push('episodes');
  if (params.hasRelated) tabs.push('more');
  if (params.hasCastOrCrew) tabs.push('cast');
  if (params.hasDetails) tabs.push('details');
  return tabs;
}

/**
 * Synchronously resolves a valid active tab so the first render never shows an unselected tab row
 * or empty tab content while waiting for a useEffect state sync.
 */
export function resolveEffectiveActiveTab(
  activeTab: TitleTab,
  tabs: readonly TitleTab[],
): TitleTab {
  return tabs.includes(activeTab) ? activeTab : (tabs[0] ?? activeTab);
}

/**
 * Resolves backdrop art with poster fallback so titles without fanart never sit on flat black.
 */
export function resolveBackdropPath(
  artPath?: string | null,
  seedArtPath?: string | null,
  posterPath?: string | null,
  seedPosterPath?: string | null,
): string | null {
  for (const candidate of [artPath, seedArtPath, posterPath, seedPosterPath]) {
    const trimmed = candidate?.trim();
    if (trimmed) return trimmed;
  }
  return null;
}

/**
 * Formats an episode heading using the shared "S1 E4 · Title" / "Special 1 · Title" vocabulary.
 */
export function formatEpisodeHeading(episode: PlexMetadataDto): string {
  return formatEpisodeJoined(formatEpisodeCode(episode.parentIndex, episode.index), episode.title);
}

export function hasDetailsMetadata(metadata: PlexMetadataDto | null | undefined): boolean {
  if (!metadata) return false;
  return Boolean(
    metadata.summary?.trim() ||
      metadata.tagline?.trim() ||
      metadata.studio?.trim() ||
      metadata.originallyAvailableAt?.trim() ||
      metadata.genres.length > 0 ||
      metadata.media.length > 0 ||
      metadata.contentRating?.trim() ||
      (metadata.duration ?? 0) > 0,
  );
}

/** Orders numbered seasons ascending and always puts Specials (index 0) last (CONCEPT 4.8). */
export function orderSeasonsSpecialsLast(seasons: readonly PlexSeason[]): PlexSeason[] {
  const regular = seasons
    .filter((s) => s.metadata.index !== 0)
    .sort((a, b) => (a.metadata.index ?? Number.MAX_SAFE_INTEGER) - (b.metadata.index ?? Number.MAX_SAFE_INTEGER));
  const specials = seasons.filter((s) => s.metadata.index === 0);
  return [...regular, ...specials];
}

/** <= 6 seasons render as two-line chips; > 6 render as a single dropdown selector (CONCEPT 4.8). */
export function usesSeasonDropdown(seasons: readonly PlexSeason[]): boolean {
  return seasons.length > SEASON_CHIP_MAX;
}

export function seasonDisplayName(season: PlexSeason): string {
  if (season.metadata.index !== undefined) return formatSeasonName(season.metadata.index);
  return season.metadata.title.trim() || 'Season';
}

export function pickSeasonAnchorEpisode(
  season: PlexSeason,
  rememberedEpisodeKey?: string | null,
): PlexMetadataDto | null {
  const eps = season.episodes;
  if (eps.length === 0) return null;
  if (rememberedEpisodeKey) {
    const remembered = eps.find((ep) => ep.ratingKey === rememberedEpisodeKey);
    if (remembered) return remembered;
  }
  const inProgress = eps.find((ep) => (ep.viewOffset ?? 0) > 0);
  if (inProgress) return inProgress;
  const unwatched = eps.find((ep) => !isMetadataWatched(ep));
  if (unwatched) return unwatched;
  return eps[0] ?? null;
}

export interface ShowLandingTarget {
  readonly seasonKey: string | null;
  readonly episodeKey: string | null;
  readonly openDetails: boolean;
}

export function resolveShowLanding(
  entry: TitleEntry,
  orderedSeasons: readonly PlexSeason[],
  onDeckEpisode?: PlexMetadataDto | null,
): ShowLandingTarget {
  const wantsEpisodeDetails = Boolean(entry.openDetails || entry.episodeKey);
  if (orderedSeasons.length === 0) {
    const fallbackEp = entry.episodeKey ?? onDeckEpisode?.ratingKey ?? null;
    return {
      seasonKey: entry.seasonKey ?? null,
      episodeKey: fallbackEp,
      openDetails: Boolean(wantsEpisodeDetails && fallbackEp),
    };
  }

  if (entry.episodeKey) {
    const owningSeason = orderedSeasons.find((s) =>
      s.episodes.some((ep) => ep.ratingKey === entry.episodeKey),
    );
    if (owningSeason) {
      return {
        seasonKey: owningSeason.metadata.ratingKey,
        episodeKey: entry.episodeKey,
        openDetails: wantsEpisodeDetails,
      };
    }
  }

  if (entry.seasonKey) {
    const matchedSeason = orderedSeasons.find((s) => s.metadata.ratingKey === entry.seasonKey);
    if (matchedSeason) {
      const anchor = pickSeasonAnchorEpisode(matchedSeason);
      return {
        seasonKey: matchedSeason.metadata.ratingKey,
        episodeKey: anchor?.ratingKey ?? null,
        openDetails: false,
      };
    }
  }

  const allEpisodes = orderedSeasons.flatMap((s) => s.episodes);
  const continueEp = selectContinueEpisode(allEpisodes, onDeckEpisode)?.episode ?? null;
  if (continueEp) {
    const owningSeason =
      orderedSeasons.find((s) => s.episodes.some((ep) => ep.ratingKey === continueEp.ratingKey)) ??
      orderedSeasons[0]!;
    return {
      seasonKey: owningSeason.metadata.ratingKey,
      episodeKey: continueEp.ratingKey,
      openDetails: false,
    };
  }

  const firstSeason = orderedSeasons[0]!;
  return {
    seasonKey: firstSeason.metadata.ratingKey,
    episodeKey: pickSeasonAnchorEpisode(firstSeason)?.ratingKey ?? null,
    openDetails: false,
  };
}

export function applyWatchedOverlayToMetadata(
  dto: PlexMetadataDto,
  mutations: MutationState,
): PlexMetadataDto {
  const actions = mutations.pending
    ? [...mutations.inFlight, mutations.pending]
    : [...mutations.inFlight];
  let watchedChange: boolean | undefined;
  for (const action of actions) {
    if (action.kind === 'watched' && action.key === dto.ratingKey) {
      watchedChange = action.watched;
    }
  }
  if (watchedChange === undefined) return dto;
  return {
    ...dto,
    viewOffset: 0,
    viewCount: watchedChange ? 1 : 0,
  };
}

export function applyWatchedOverlayToSeasons(
  seasons: readonly PlexSeason[],
  mutations: MutationState,
): PlexSeason[] {
  const actions = mutations.pending
    ? [...mutations.inFlight, mutations.pending]
    : [...mutations.inFlight];
  const watchedMap = new Map<string, boolean>();
  for (const action of actions) {
    if (action.kind === 'watched') {
      watchedMap.set(action.key, action.watched);
    }
  }
  if (watchedMap.size === 0) return [...seasons];
  return seasons.map((season) => {
    let changed = false;
    const updatedEpisodes = season.episodes.map((ep) => {
      const override = watchedMap.get(ep.ratingKey);
      if (override !== undefined) {
        changed = true;
        return { ...ep, viewOffset: 0, viewCount: override ? 1 : 0 };
      }
      return ep;
    });
    if (!changed) return season;
    const viewedCount = updatedEpisodes.filter(isMetadataWatched).length;
    return {
      metadata: {
        ...season.metadata,
        viewedLeafCount: viewedCount,
        leafCount: updatedEpisodes.length,
      },
      episodes: updatedEpisodes,
    };
  });
}

export interface ShowActionContext {
  readonly targetEpisode: PlexMetadataDto | null;
  readonly state: ShowActionState;
  readonly episodeCode: string | null;
  readonly buttonLabel: string;
  readonly buttonSublabel: string | null;
  readonly progressFraction: number | null;
  readonly headingLine: string | null;
  readonly restartingShow: boolean;
  readonly watchedCount: number;
  readonly totalCount: number;
}

const EMPTY_MUTATIONS: MutationState = { pending: null, inFlight: [], failure: null };

export function deriveShowActionContext(
  metadata: PlexMetadataDto,
  seasons: readonly PlexSeason[],
  onDeckEpisode?: PlexMetadataDto | null,
  mutations: MutationState = EMPTY_MUTATIONS,
): ShowActionContext {
  const overlaidSeasons = applyWatchedOverlayToSeasons(seasons, mutations);
  const allEpisodes = overlaidSeasons.flatMap((s) => s.episodes);
  const overlaidOnDeck = onDeckEpisode
    ? applyWatchedOverlayToMetadata(onDeckEpisode, mutations)
    : null;

  const total =
    overlaidSeasons.length > 0
      ? overlaidSeasons.reduce((acc, s) => acc + s.episodes.length, 0)
      : (metadata.leafCount ?? 0);
  const watched =
    overlaidSeasons.length > 0
      ? overlaidSeasons.reduce((acc, s) => acc + s.episodes.filter(isMetadataWatched).length, 0)
      : (metadata.viewedLeafCount ?? 0);

  const effectiveOnDeck =
    overlaidOnDeck &&
    (allEpisodes.length === 0 || !isMetadataWatched(overlaidOnDeck) || (overlaidOnDeck.viewOffset ?? 0) > 0)
      ? overlaidOnDeck
      : null;

  const chosen = selectContinueEpisode(allEpisodes, effectiveOnDeck);
  const target = chosen?.episode ?? null;
  const epCode = target ? formatEpisodeCode(target.parentIndex, target.index) : null;
  const offset = Math.max(0, target?.viewOffset ?? 0);
  const duration = Math.max(0, target?.duration ?? 0);
  const isInProgress = offset > 0 && (duration <= 0 || offset < duration);

  let actionState: ShowActionState;
  if (isInProgress) actionState = 'in_progress';
  else if (chosen?.restartingShow || (total > 0 && watched >= total)) actionState = 'all_watched';
  else if (watched > 0) actionState = 'next_unwatched';
  else actionState = 'never_started';

  const remainingMs = isInProgress && duration > offset ? duration - offset : 0;
  let sublabel: string | null = null;
  if (isInProgress && remainingMs > 0) sublabel = formatTimeLeft(remainingMs);
  else if (duration > 0) sublabel = formatRuntime(duration);

  const progress =
    isInProgress && duration > 0 ? Math.min(1, Math.max(0, offset / duration)) : null;

  return {
    targetEpisode: target,
    state: actionState,
    episodeCode: epCode,
    buttonLabel: showPrimaryAction(actionState, epCode),
    buttonSublabel: sublabel,
    progressFraction: progress,
    headingLine: target ? showHeadingLine(actionState, epCode, target.title) : null,
    restartingShow: Boolean(chosen?.restartingShow) || actionState === 'all_watched',
    watchedCount: watched,
    totalCount: total,
  };
}

export type ScopedMarkKind = 'season' | 'show';

export interface ScopedMarkPlan {
  readonly kind: ScopedMarkKind;
  readonly scopeLabel: string;
  readonly targetWatched: boolean;
  readonly episodesToWrite: readonly PlexMetadataDto[];
  readonly inProgressAffected: readonly PlexMetadataDto[];
  readonly confirmTitle: string;
  readonly confirmBody: string;
  readonly confirmActionLabel: string;
}

export function buildScopedMarkPlan(
  kind: ScopedMarkKind,
  scopeLabel: string,
  showTitle: string,
  scopeEpisodes: readonly PlexMetadataDto[],
  targetWatched: boolean,
): ScopedMarkPlan | null {
  const seen = new Set<string>();
  const unique: PlexMetadataDto[] = [];
  for (const ep of scopeEpisodes) {
    if (!isMetadataEpisode(ep) || !ep.ratingKey.trim() || seen.has(ep.ratingKey)) continue;
    seen.add(ep.ratingKey);
    unique.push(ep);
  }
  const toWrite = targetWatched
    ? unique.filter((ep) => !isMetadataWatched(ep) || (ep.viewOffset ?? 0) > 0)
    : unique.filter((ep) => isMetadataWatched(ep) || (ep.viewOffset ?? 0) > 0);

  if (toWrite.length === 0) return null;

  const inProgress = toWrite.filter((ep) => (ep.viewOffset ?? 0) > 0);
  const verb = targetWatched ? 'watched' : 'unwatched';
  const confirmTitle =
    kind === 'season' ? `Mark ${scopeLabel} ${verb}?` : `Mark show ${verb}?`;
  const countText = formatCount(toWrite.length, 'episode', 'episodes');
  const scopePhrase = kind === 'season' ? `${scopeLabel} of ${showTitle}` : showTitle;
  const baseBody = `${countText} in ${scopePhrase} will be marked ${verb}.`;

  let resumeNote: string | null = null;
  if (inProgress.length === 1) {
    const ep = inProgress[0]!;
    const code = formatEpisodeCode(ep.parentIndex, ep.index) ?? ep.title;
    resumeNote = `${code} loses its resume point.`;
  } else if (inProgress.length > 1) {
    resumeNote = `${inProgress.length} episodes lose their resume point.`;
  }

  return {
    kind,
    scopeLabel,
    targetWatched,
    episodesToWrite: toWrite,
    inProgressAffected: inProgress,
    confirmTitle,
    confirmBody: resumeNote ? `${baseBody} ${resumeNote}` : baseBody,
    confirmActionLabel: `Mark ${toWrite.length} ${verb}`,
  };
}

export function extractTitleRatings(metadata: PlexMetadataDto | null | undefined): RatingDisplay[] {
  if (!metadata) return [];
  const results: RatingDisplay[] = [];
  const primary = formatRating(metadata.ratingImage, metadata.rating);
  if (primary) results.push(primary);
  const audience = formatRating(metadata.audienceRatingImage, metadata.audienceRating);
  if (audience) results.push(audience);
  return results;
}

export function extractTitleMediaBadges(
  metadata: PlexMetadataDto | null | undefined,
  fallbackEpisode?: PlexMetadataDto | null,
): string[] {
  const source = metadata?.media[0] ?? fallbackEpisode?.media[0];
  if (!source) return [];
  const streams = source.parts[0]?.streams ?? [];
  const videoStream =
    streams.find((s) => s.streamType === 1 && s.selected) ??
    streams.find((s) => s.streamType === 1);
  const audioStream =
    streams.find((s) => s.streamType === 2 && s.selected) ??
    streams.find((s) => s.streamType === 2 && s.default) ??
    streams.find((s) => s.streamType === 2);
  const hasSdh = streams.some(
    (s) => s.streamType === 3 && isSdhSubtitleStream(Boolean(s.hearingImpaired), s.title, s.displayTitle),
  );

  return formatMediaBadges({
    videoResolution: source.videoResolution,
    doviPresent: Boolean(videoStream?.doviPresent),
    colorTrc: videoStream?.colorTrc,
    audioProfile: audioStream?.profile ?? source.audioProfile,
    audioTitle: audioStream?.displayTitle ?? audioStream?.title,
    audioChannels: audioStream?.channels ?? source.audioChannels,
    hasSdhSubtitle: hasSdh,
  });
}

function buildAudioSpec(
  stream: PlexStreamDto,
  mediaProfile?: string,
  mediaChannels?: number,
): string | null {
  const profile = stream.profile ?? mediaProfile;
  const hasAtmos =
    (profile?.toLowerCase().includes('atmos') ?? false) ||
    (stream.displayTitle?.toLowerCase().includes('atmos') ?? false) ||
    (stream.title?.toLowerCase().includes('atmos') ?? false);
  const ch = stream.channels ?? mediaChannels ?? 0;
  const chText = ch >= 8 ? '7.1' : ch >= 6 ? '5.1' : ch === 2 ? 'Stereo' : null;
  const parts: string[] = [];
  if (hasAtmos) parts.push('Dolby Atmos');
  if (chText) parts.push(chText);
  return parts.length > 0 ? parts.join(' ') : null;
}

function formatStreamSummaryName(stream: PlexStreamDto): string {
  const sdh = isSdhSubtitleStream(Boolean(stream.hearingImpaired), stream.title, stream.displayTitle);
  const parsed = formatTrackLabel({
    language: stream.language ?? stream.displayTitle,
    forced: Boolean(stream.forced),
    sdh,
  });
  return parsed.chips.length > 0 ? `${parsed.label} (${parsed.chips.join(', ')})` : parsed.label;
}

export function formatAudioSubtitleSummary(
  metadata: PlexMetadataDto | null | undefined,
): string | null {
  const media = metadata?.media[0];
  if (!media) return null;
  const streams = media.parts[0]?.streams ?? [];
  if (streams.length === 0) return null;

  const audioStreams = streams.filter((s) => s.streamType === 2);
  const subtitleStreams = streams.filter((s) => s.streamType === 3);
  const selectedAudio =
    audioStreams.find((s) => s.selected) ??
    audioStreams.find((s) => s.default) ??
    audioStreams[0];
  const selectedSub = subtitleStreams.find((s) => s.selected);

  const parts: string[] = [];
  if (selectedAudio) {
    const lang = selectedAudio.language?.trim() || selectedAudio.displayTitle?.trim() || null;
    const spec = buildAudioSpec(selectedAudio, media.audioProfile, media.audioChannels);
    if (lang) parts.push(lang);
    if (spec) parts.push(spec);
  }

  if (subtitleStreams.length > 0) {
    const primary = selectedSub ?? subtitleStreams[0]!;
    const formatted = formatStreamSummaryName(primary);
    const others = subtitleStreams.length - 1;
    parts.push(others > 0 ? `Subtitles ${formatted}, ${others} more` : `Subtitles ${formatted}`);
  }

  return parts.length > 0 ? parts.join(' · ') : null;
}

export function formatDirectorStudioLine(
  metadata: PlexMetadataDto | null | undefined,
): string | null {
  if (!metadata) return null;
  const directors = (metadata.directors ?? [])
    .map((d) => d.tag.trim())
    .filter((tag) => tag.length > 0)
    .slice(0, 2);
  let dirPart: string | null = null;
  if (directors.length === 1) dirPart = `Directed by ${directors[0]}`;
  else if (directors.length >= 2) dirPart = `Directed by ${directors[0]} and ${directors[1]}`;
  const studio = metadata.studio?.trim() || null;
  const parts = [dirPart, studio].filter((p): p is string => Boolean(p));
  return parts.length > 0 ? parts.join(' · ') : null;
}

export function castInitials(name: string): string {
  const words = name.trim().split(/\s+/).filter(Boolean);
  if (words.length === 0) return '?';
  if (words.length === 1) return words[0]!.slice(0, 1).toUpperCase();
  return `${words[0]!.slice(0, 1)}${words[words.length - 1]!.slice(0, 1)}`.toUpperCase();
}

export function episodeStateSummary(episode: PlexMetadataDto): string {
  const offset = Math.max(0, episode.viewOffset ?? 0);
  const duration = Math.max(0, episode.duration ?? 0);
  if (offset > 0 && (duration <= 0 || offset < duration)) {
    const remaining = Math.max(0, duration - offset);
    return formatTimeLeft(remaining) ?? 'In progress';
  }
  return isMetadataWatched(episode) ? Vocabulary.WATCHED : 'Not watched';
}

// ---- Round 2: T2 switching pane and T3 episode list ----

/** Season chip label: "S1 · 3/13", "Specials · 0/3"; no count when the total is unknown. */
export function seasonChipLabelFor(
  seasonIndex: number | null | undefined,
  title: string,
  watched: number,
  total: number,
): string {
  const name =
    seasonIndex === 0
      ? 'Specials'
      : seasonIndex != null
        ? `S${seasonIndex}`
        : title.trim() || 'Season';
  return total > 0 ? `${name} · ${Math.min(Math.max(watched, 0), total)}/${total}` : name;
}

export function seasonChipLabel(season: PlexSeason): string {
  return seasonChipLabelFor(season.metadata.index, season.metadata.title, seasonWatched(season), seasonTotal(season));
}

export type EpisodeRowStatus = 'watched' | 'upNext' | 'none';

export interface EpisodeRowInfo {
  readonly title: string;
  readonly meta: string | null;
  readonly status: EpisodeRowStatus;
  readonly progress: number;
}

/** One T3 episode row: "4. Lovesick Danny", "48 min left" or "43 min", Watched / Up next, bar fill. */
export function episodeRowInfo(episode: PlexMetadataDto, upNextKey: string | null): EpisodeRowInfo {
  const offset = Math.max(0, episode.viewOffset ?? 0);
  const duration = Math.max(0, episode.duration ?? 0);
  const inProgress = offset > 0 && (duration <= 0 || offset < duration);
  const remaining = inProgress && duration > offset ? duration - offset : 0;
  const title = episode.index != null ? `${episode.index}. ${episode.title}` : episode.title;
  const meta = remaining > 0 ? formatTimeLeft(remaining) : formatRuntime(duration);
  const status: EpisodeRowStatus =
    episode.ratingKey === upNextKey
      ? 'upNext'
      : isMetadataWatched(episode) && !inProgress
        ? 'watched'
        : 'none';
  const progress = inProgress && duration > 0 ? Math.min(1, Math.max(0, offset / duration)) : 0;
  return { title, meta, status, progress };
}

export interface DetailRow {
  readonly label: string;
  readonly value: string;
}

/** Details pane facts, in reading order. `where` is the availability line for titles off the server. */
export function titleDetailRows(metadata: PlexMetadataDto | null | undefined, where?: string | null): DetailRow[] {
  const rows: DetailRow[] = [];
  if (metadata) {
    const released = formatDate(metadata.originallyAvailableAt);
    if (released) rows.push({ label: TitleCopy.RELEASED, value: released });
    if (!isMetadataShow(metadata)) {
      const runtime = formatRuntime(metadata.duration ?? 0);
      if (runtime) rows.push({ label: TitleCopy.RUNTIME, value: runtime });
    }
    const rating = metadata.contentRating?.trim();
    if (rating) rows.push({ label: TitleCopy.RATING, value: rating });
    const genres = (metadata.genres ?? []).map((g) => g.tag.trim()).filter(Boolean);
    if (genres.length > 0) rows.push({ label: TitleCopy.GENRES, value: genres.join(', ') });
    const studio = metadata.studio?.trim();
    if (studio) rows.push({ label: TitleCopy.STUDIO, value: studio });
    const directors = (metadata.directors ?? []).map((d) => d.tag.trim()).filter(Boolean).slice(0, 3);
    if (directors.length > 0) {
      rows.push({ label: directors.length > 1 ? TitleCopy.DIRECTORS : TitleCopy.DIRECTOR, value: directors.join(', ') });
    }
    const media = metadata.media?.[0];
    if (media) {
      const video = [media.videoResolution?.toUpperCase(), media.videoCodec?.toUpperCase(), media.container?.toUpperCase()]
        .filter(Boolean)
        .join(' · ');
      if (video) rows.push({ label: TitleCopy.VIDEO, value: video });
    }
    const audioSub = formatAudioSubtitleSummary(metadata);
    if (audioSub) rows.push({ label: TitleCopy.AUDIO_SUBS, value: audioSub });
  }
  const whereText = where?.trim();
  if (whereText) rows.push({ label: TitleCopy.WHERE, value: whereText });
  return rows;
}

/** Two columns, the left one taking the odd row. */
export function splitDetailColumns(rows: readonly DetailRow[]): [DetailRow[], DetailRow[]] {
  const leftCount = Math.ceil(rows.length / 2);
  return [rows.slice(0, leftCount), rows.slice(leftCount)];
}

/** Crew line under the cast row: Director, Writers, Studio. */
export function crewLine(metadata: PlexMetadataDto | null | undefined): DetailRow[] {
  if (!metadata) return [];
  const rows: DetailRow[] = [];
  const directors = (metadata.directors ?? []).map((d) => d.tag.trim()).filter(Boolean).slice(0, 2);
  if (directors.length > 0) rows.push({ label: TitleCopy.DIRECTOR, value: directors.join(', ') });
  const writers = (metadata.writers ?? []).map((w) => w.tag.trim()).filter(Boolean).slice(0, 2);
  if (writers.length > 0) rows.push({ label: TitleCopy.WRITERS, value: writers.join(', ') });
  const studio = metadata.studio?.trim();
  if (studio) rows.push({ label: TitleCopy.STUDIO, value: studio });
  return rows;
}
