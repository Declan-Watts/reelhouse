/**
 * Pure vocabulary module for labels and formats (CONCEPT section 2).
 * State truth is computed in the data layer; sentences combining multiple facts live in screens.
 * Kept at 100% parity with app/.../ui/kit/Vocabulary.kt and verified by the shared case table.
 */

export const Vocabulary = {
  // 2.1 State labels
  WATCHED: 'Watched',
  UNWATCHED: 'Unwatched',
  NEW: 'New',
  ON_YOUR_SERVER: 'On your server',
  NOT_ON_YOUR_SERVER: 'Not on your server',
  CHECKING_YOUR_SERVER: 'Checking your server',
  COULDNT_CHECK_YOUR_SERVER: "Couldn't check your server",

  // 2.2 Primary actions
  PLAY: 'Play',
  RESUME: 'Resume',
  START_OVER: 'Start over',

  // 2.4 Saving and availability
  WATCHLIST: 'Watchlist',
  DOWNLOAD: 'Download',
  SAVED: 'Saved',
  TOAST_WATCHLIST_SAVED: 'Saved to your watchlist',
  TOAST_DOWNLOAD_SAVED: "Added to your watchlist. It plays here once it's on your server.",
  TOAST_WATCHLIST_REMOVED: 'Removed from your watchlist',
  UNDO: 'Undo',
  NOT_ON_SERVER_LINE: "Not on your server. Saved titles play here once they're on the server.",
  GROUP_ON_YOUR_SERVER: 'On your server',
  GROUP_NOT_ON_YOUR_SERVER: 'Not on your server',
  GROUP_READY_TO_WATCH: 'Ready to watch',
  GROUP_WAITING: 'Waiting',
  GROUP_AVAILABILITY_UNKNOWN: 'Availability unknown',
  HOME_READY_FROM_WATCHLIST: 'Ready from your watchlist',
  HOME_YOUR_WATCHLIST: 'Your watchlist',
  HOME_TOP_PICKS: 'Top picks for you',
  HOME_TRENDING_NOW: 'Trending now',

  // Downloads (relay on the Plex box)
  DOWNLOADS: 'Downloads',
  DOWNLOADS_ROW: 'Downloading',
  DOWNLOADS_SEE_ALL: 'See all',
  DOWNLOADS_YOURS: 'Yours',
  DOWNLOADS_EVERYONE_ELSE: 'Everyone else',
  DOWNLOADS_GROUP_ACTIVE: 'Downloading',
  DOWNLOADS_GROUP_MOVING: 'Moving to Plex',
  DOWNLOADS_GROUP_READY: 'Ready to watch',
  DOWNLOADS_GROUP_FAILED: 'Failed',
  DOWNLOADS_HOME_NETWORK: 'Downloads cannot be reached right now. Try again in a moment.',
  DOWNLOADS_NOT_ALLOWED: "Downloads aren't available for this account.",
  DOWNLOADS_UNAVAILABLE: "Couldn't load downloads. Trying again shortly.",
  DOWNLOADS_EMPTY: 'Nothing is downloading right now.',
  DOWNLOADS_NOT_FOUND: "Couldn't find this title on Plex yet.",
  DOWNLOAD_QUEUED: 'In the queue',
  DOWNLOAD_MOVING: 'Moving to Plex',
  DOWNLOAD_WAITING_APPROVAL: 'Waiting for approval',
  DOWNLOAD_SEARCHING: 'Searching',
  DOWNLOAD_READY: 'Ready to watch',
  DOWNLOAD_FAILED: 'Failed',

  // TMDB genre rows
  TMDB_SEE_ALL: 'See all',
  TMDB_SORT: 'Sort',
  TMDB_OPEN_FAILED: "Couldn't open this title on Plex.",
  TMDB_GRID_EMPTY: 'No titles found.',
  TMDB_GRID_FAILED: "Couldn't load more titles.",
  TMDB_ATTRIBUTION: 'This product uses the TMDB API but is not endorsed or certified by TMDB.',

  // 2.5 Playback words
  QUALITY_ORIGINAL: 'Original',
  QUALITY_ORIGINAL_DESC: "No limit. The server may still convert if this device can't play the file.",
  QUALITY_1080P: 'Limit to 1080p',
  QUALITY_1080P_BITRATE: '8 Mbps',
  QUALITY_720P: 'Limit to 720p',
  QUALITY_720P_BITRATE: '4 Mbps',
  QUALITY_480P: 'Limit to 480p',
  QUALITY_480P_BITRATE: '1.5 Mbps',

  MODE_DIRECT_PLAY: 'Direct play',
  MODE_DIRECT_STREAM: 'Direct stream',
  MODE_CONVERTING_AUDIO: 'Converting audio',
  MODE_CONVERTING_VIDEO: 'Converting video',
  MODE_UNKNOWN: 'Unknown',

  ROW_PLAYING: 'Playing',
  ROW_APPLYING: 'Applying',
  RETRY: 'Retry',

  TRACK_OFF: 'Off',
  NO_SUBTITLES_AVAILABLE: 'No subtitles available',
  TRACK_FLAG_FORCED: 'Forced',
  TRACK_FLAG_SDH: 'SDH',
  TRACK_FLAG_COMMENTARY: 'Commentary',
  TRACK_FLAG_DESCRIPTIVE: 'Descriptive',

  HUD_CHAPTERS: 'Chapters',
  HUD_EPISODES: 'Episodes',
  HUD_AUDIO_SUBTITLES: 'Audio & Subtitles',
  HUD_QUALITY: 'Quality',
  HUD_INFO: 'Info',
  HUD_NEXT_EPISODE: 'Next episode',
  HUD_VOLUME: 'Volume',
  HUD_FULL_SCREEN: 'Full screen',

  UP_NEXT: 'Up next',
  PLAY_NEXT: 'Play next',
  WATCH_CREDITS: 'Watch credits',
  BACK_TO_SHOW: 'Back to show',
  AUTOPLAY_OFF_MESSAGE: 'Autoplay is off. Choose what happens next.',
  STILL_WATCHING: 'Still watching?',
  CONTINUE: 'Continue',

  SKIP_INTRO: 'Skip intro',
  SKIP_CREDITS: 'Skip credits',

  STARTING: 'Starting…',
  STILL_GETTING_READY: 'Still getting this ready…',
  RECONNECTING: 'Reconnecting',
  PLAYBACK_STOPPED: 'Playback stopped',
  BACK_TO_TITLE: 'Back to title',
} as const;

export type AvailabilityDisplayState =
  | 'available'
  | 'missing'
  | 'unknown_pending'
  | 'unknown_failed';

export type MembershipDisplayState = 'member' | 'not_member' | 'unknown';

export type ShowActionState = 'in_progress' | 'next_unwatched' | 'never_started' | 'all_watched';

export type PlaybackModeKind =
  | 'direct_play'
  | 'direct_stream'
  | 'converting_audio'
  | 'converting_video'
  | 'unknown';

export type RatingBadgeKind =
  | 'critic_ripe'
  | 'critic_rotten'
  | 'audience_upright'
  | 'audience_spilled'
  | 'imdb'
  | 'tmdb';

export interface RatingDisplay {
  readonly kind: RatingBadgeKind;
  readonly valueText: string;
  readonly sourceLabel: string | null;
}

export interface MediaBadgeInput {
  readonly videoResolution?: string | null;
  readonly doviPresent?: boolean;
  readonly colorTrc?: string | null;
  readonly audioProfile?: string | null;
  readonly audioTitle?: string | null;
  readonly audioChannels?: number | null;
  readonly hasSdhSubtitle?: boolean;
}

export interface TrackLabelInput {
  readonly language?: string | null;
  readonly region?: string | null;
  readonly forced?: boolean;
  readonly sdh?: boolean;
  readonly commentary?: boolean;
  readonly descriptive?: boolean;
}

export interface TrackLabelDisplay {
  readonly label: string;
  readonly chips: readonly string[];
}

export interface QualityOptionDisplay {
  readonly id: 'original' | '1080p' | '720p' | '480p';
  readonly label: string;
  readonly detail: string;
}

export const QUALITY_OPTIONS: readonly QualityOptionDisplay[] = [
  { id: 'original', label: Vocabulary.QUALITY_ORIGINAL, detail: Vocabulary.QUALITY_ORIGINAL_DESC },
  { id: '1080p', label: Vocabulary.QUALITY_1080P, detail: Vocabulary.QUALITY_1080P_BITRATE },
  { id: '720p', label: Vocabulary.QUALITY_720P, detail: Vocabulary.QUALITY_720P_BITRATE },
  { id: '480p', label: Vocabulary.QUALITY_480P, detail: Vocabulary.QUALITY_480P_BITRATE },
];

const SHORT_MONTHS = [
  'Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun',
  'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec',
] as const;

const SDH_PATTERN = /\b(sdh|cc)\b/i;

export function availabilityLabel(state: AvailabilityDisplayState): string {
  switch (state) {
    case 'available':
      return Vocabulary.ON_YOUR_SERVER;
    case 'missing':
      return Vocabulary.NOT_ON_YOUR_SERVER;
    case 'unknown_pending':
      return Vocabulary.CHECKING_YOUR_SERVER;
    case 'unknown_failed':
      return Vocabulary.COULDNT_CHECK_YOUR_SERVER;
  }
}

export function membershipLabel(state: MembershipDisplayState): string | null {
  switch (state) {
    case 'member':
      return Vocabulary.SAVED;
    case 'not_member':
      return Vocabulary.WATCHLIST;
    case 'unknown':
      return null;
  }
}

/** Save button label: titles missing from the server offer Download (saving to the watchlist requests them). */
export function saveActionLabel(saved: boolean, onServer: boolean): string {
  if (saved) return Vocabulary.SAVED;
  return onServer ? Vocabulary.WATCHLIST : Vocabulary.DOWNLOAD;
}

export function showProgressLabel(
  viewed: number,
  total: number,
  seasonCount?: number | null,
): string | null {
  if (total > 0 && viewed >= total) return Vocabulary.WATCHED;
  if (total > 0 && viewed > 0) return `${viewed} of ${total} watched`;
  if (seasonCount != null && seasonCount > 0) {
    return formatCount(seasonCount, 'season', 'seasons');
  }
  return null;
}

export function moviePrimaryAction(inProgress: boolean): string {
  return inProgress ? Vocabulary.RESUME : Vocabulary.PLAY;
}

export function showPrimaryAction(state: ShowActionState, episodeCode?: string | null): string {
  const code = episodeCode?.trim() || 'S1 E1';
  if (state === 'in_progress') return `${Vocabulary.RESUME} ${code}`;
  return `${Vocabulary.PLAY} ${code}`;
}

export function showHeadingLine(
  state: ShowActionState,
  episodeCode?: string | null,
  episodeTitle?: string | null,
): string {
  const code = episodeCode?.trim() || 'S1 E1';
  const joined = formatEpisodeJoined(code, episodeTitle);
  switch (state) {
    case 'in_progress':
      return `Continue ${joined}`;
    case 'next_unwatched':
      return `Next up ${joined}`;
    case 'never_started':
      return `Start watching ${joined}`;
    case 'all_watched':
      return `Watched · Play from ${code}`;
  }
}

export function formatRuntime(durationMs: number): string | null {
  if (!Number.isFinite(durationMs) || durationMs <= 0) return null;
  const minutes = Math.floor(durationMs / 60_000);
  if (minutes <= 0) return null;
  const hours = Math.floor(minutes / 60);
  const rem = minutes % 60;
  if (hours > 0 && rem > 0) return `${hours}h ${rem}m`;
  if (hours > 0) return `${hours}h`;
  return `${minutes} min`;
}

export function formatTimeLeft(remainingMs: number): string | null {
  if (!Number.isFinite(remainingMs) || remainingMs <= 0) return null;
  const minutes = Math.floor(remainingMs / 60_000);
  if (minutes < 1) return 'Less than 1 min left';
  const hours = Math.floor(minutes / 60);
  const rem = minutes % 60;
  if (hours > 0 && rem > 0) return `${hours}h ${rem}m left`;
  if (hours > 0) return `${hours}h left`;
  return `${minutes} min left`;
}

export function downloadsStillLooking(count: number): string {
  return `Still looking (${count})`;
}

const clampPercent = (progress: number | null | undefined) => Math.min(100, Math.max(0, Math.round(progress ?? 0)));

/** "Downloading 42%, about 12 min left". The time is left out when the relay has no estimate. */
export function formatDownloadingLine(progress: number | null | undefined, etaSeconds: number | null | undefined): string {
  const line = `Downloading ${clampPercent(progress)}%`;
  if (etaSeconds == null || etaSeconds <= 0) return line;
  if (etaSeconds < 60) return `${line}, less than 1 min left`;
  return `${line}, about ${formatTimeLeft(etaSeconds * 1000)}`;
}

export function formatPausedLine(progress: number | null | undefined): string {
  return `Paused at ${clampPercent(progress)}%`;
}

export function formatStalledLine(progress: number | null | undefined): string {
  return `Stalled at ${clampPercent(progress)}%`;
}

export function formatFailedLine(message: string | null | undefined): string {
  const clean = message?.trim();
  return clean ? `${Vocabulary.DOWNLOAD_FAILED}: ${clean}` : Vocabulary.DOWNLOAD_FAILED;
}

export function formatTimeLeftMinutes(minutesLeft: number): string {
  if (minutesLeft < 1) return 'Less than 1 min left';
  if (minutesLeft >= 60 && minutesLeft % 60 === 0) return `${Math.floor(minutesLeft / 60)}h left`;
  if (minutesLeft >= 60) return `${Math.floor(minutesLeft / 60)}h ${minutesLeft % 60}m left`;
  return `${minutesLeft} min left`;
}

export function formatPosition(positionMs: number): string {
  const totalSeconds = Math.floor(Math.max(0, positionMs) / 1000);
  const hours = Math.floor(totalSeconds / 3600);
  const minutes = Math.floor((totalSeconds % 3600) / 60);
  const seconds = totalSeconds % 60;
  const pad = (n: number): string => String(n).padStart(2, '0');
  if (hours > 0) {
    return `${hours}:${pad(minutes)}:${pad(seconds)}`;
  }
  return `${minutes}:${pad(seconds)}`;
}

export function formatRemainingPosition(remainingMs: number): string {
  return `-${formatPosition(remainingMs)}`;
}

export function formatEndsAt(hour24: number, minute: number, is24Hour: boolean): string {
  const h = ((Math.trunc(hour24) % 24) + 24) % 24;
  const m = Math.min(59, Math.max(0, Math.trunc(minute)));
  const pad = (n: number): string => String(n).padStart(2, '0');
  if (is24Hour) {
    return `Ends at ${pad(h)}:${pad(m)}`;
  }
  const period = h >= 12 ? 'pm' : 'am';
  const h12 = h === 0 ? 12 : h > 12 ? h - 12 : h;
  return `Ends at ${h12}:${pad(m)} ${period}`;
}

export function formatEpisodeCode(
  seasonNumber?: number | null,
  episodeNumber?: number | null,
): string | null {
  if (seasonNumber === 0 && episodeNumber != null && episodeNumber > 0) {
    return `Special ${episodeNumber}`;
  }
  if (seasonNumber != null && seasonNumber > 0 && episodeNumber != null && episodeNumber > 0) {
    return `S${seasonNumber} E${episodeNumber}`;
  }
  if (episodeNumber != null && episodeNumber > 0) {
    return `E${episodeNumber}`;
  }
  return null;
}

export function formatEpisodeJoined(
  episodeCode?: string | null,
  title?: string | null,
): string {
  const code = episodeCode?.trim() || null;
  const cleanTitle = title?.trim() || null;
  if (code && cleanTitle) return `${code} · ${cleanTitle}`;
  if (code) return code;
  if (cleanTitle) return cleanTitle;
  return '';
}

export function formatSeasonName(seasonNumber: number): string {
  return seasonNumber === 0 ? 'Specials' : `Season ${seasonNumber}`;
}

export function formatSeasonWatched(viewed: number, total: number): string | null {
  if (total <= 0) return null;
  return `${viewed} of ${total} watched`;
}

export function formatDate(isoDate?: string | null): string | null {
  const raw = isoDate?.trim().slice(0, 10);
  if (!raw) return null;
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(raw);
  if (!match) return null;
  const year = Number(match[1]);
  const month = Number(match[2]);
  const day = Number(match[3]);
  if (month < 1 || month > 12 || day < 1 || day > 31) return null;
  return `${day} ${SHORT_MONTHS[month - 1]} ${year}`;
}

/** Home genre row title, e.g. "Action for you". */
export function genreForYou(genre: string): string {
  return `${genre.trim()} for you`;
}

export function formatCount(count: number, singular: string, plural: string): string {
  return count === 1 ? `1 ${singular}` : `${count} ${plural}`;
}

export function playbackModeLabel(mode: PlaybackModeKind): string {
  switch (mode) {
    case 'direct_play':
      return Vocabulary.MODE_DIRECT_PLAY;
    case 'direct_stream':
      return Vocabulary.MODE_DIRECT_STREAM;
    case 'converting_audio':
      return Vocabulary.MODE_CONVERTING_AUDIO;
    case 'converting_video':
      return Vocabulary.MODE_CONVERTING_VIDEO;
    case 'unknown':
      return Vocabulary.MODE_UNKNOWN;
  }
}

export function switchFailedMessage(previousLabel: string): string {
  return `Couldn't switch. Back on ${previousLabel}.`;
}

export function formatTrackLabel(input: TrackLabelInput): TrackLabelDisplay {
  const lang = input.language?.trim() || Vocabulary.MODE_UNKNOWN;
  const reg = input.region?.trim() || null;
  const label = reg ? `${lang} (${reg})` : lang;
  const chips: string[] = [];
  if (input.forced) chips.push(Vocabulary.TRACK_FLAG_FORCED);
  if (input.sdh) chips.push(Vocabulary.TRACK_FLAG_SDH);
  if (input.commentary) chips.push(Vocabulary.TRACK_FLAG_COMMENTARY);
  if (input.descriptive) chips.push(Vocabulary.TRACK_FLAG_DESCRIPTIVE);
  return { label, chips };
}

export function isSdhSubtitleStream(
  hearingImpaired: boolean,
  title?: string | null,
  displayTitle?: string | null,
): boolean {
  if (hearingImpaired) return true;
  if (title && SDH_PATTERN.test(title)) return true;
  if (displayTitle && SDH_PATTERN.test(displayTitle)) return true;
  return false;
}

export function formatMediaBadges(input: MediaBadgeInput): string[] {
  const badges: string[] = [];
  const res = input.videoResolution?.trim().toLowerCase();
  if (res === '4k' || res === '2160' || res === '2160p') badges.push('4K');
  else if (res === '1080' || res === '1080p') badges.push('1080p');
  else if (res === '720' || res === '720p') badges.push('720p');
  else if (res === 'sd' || res === '480' || res === '480p' || res === '576' || res === '576p') {
    badges.push('SD');
  }

  const trc = input.colorTrc?.trim().toLowerCase();
  if (input.doviPresent) badges.push('Dolby Vision');
  else if (trc === 'smpte2084') badges.push('HDR10');
  else if (trc === 'arib-std-b67') badges.push('HDR');

  const hasAtmos =
    (input.audioProfile?.toLowerCase().includes('atmos') ?? false) ||
    (input.audioTitle?.toLowerCase().includes('atmos') ?? false);
  if (hasAtmos) badges.push('Dolby Atmos');

  const channels = input.audioChannels ?? 0;
  if (channels >= 8) badges.push('7.1');
  else if (channels >= 6) badges.push('5.1');

  if (input.hasSdhSubtitle) badges.push('CC');
  return badges;
}

export function playingInSeconds(seconds: number): string {
  return `Playing in ${Math.max(0, Math.trunc(seconds))} s`;
}

export function reconnectingAt(positionMs: number): string {
  return `At ${formatPosition(positionMs)}.`;
}

export function lastPositionLine(positionMs: number): string {
  return `Last position ${formatPosition(positionMs)}.`;
}

export function subtitlesToast(trackLabel: string): string {
  return `Subtitles: ${trackLabel}`;
}

export function audioToast(trackLabel: string): string {
  return `Audio: ${trackLabel}`;
}

export function resumedAtToast(positionMs: number): string {
  return `Resumed at ${formatPosition(positionMs)}`;
}

export function formatRating(
  imageUri?: string | null,
  value?: number | null,
): RatingDisplay | null {
  if (!imageUri || !imageUri.trim() || value == null || !Number.isFinite(value)) return null;
  const uri = imageUri.trim().toLowerCase();
  switch (uri) {
    case 'rottentomatoes://image.rating.ripe':
      return {
        kind: 'critic_ripe',
        valueText: `${Math.round(value * 10)}%`,
        sourceLabel: 'Critics',
      };
    case 'rottentomatoes://image.rating.rotten':
      return {
        kind: 'critic_rotten',
        valueText: `${Math.round(value * 10)}%`,
        sourceLabel: 'Critics',
      };
    case 'rottentomatoes://image.rating.upright':
      return {
        kind: 'audience_upright',
        valueText: `${Math.round(value * 10)}%`,
        sourceLabel: 'Audience',
      };
    case 'rottentomatoes://image.rating.spilled':
      return {
        kind: 'audience_spilled',
        valueText: `${Math.round(value * 10)}%`,
        sourceLabel: 'Audience',
      };
    case 'imdb://image.rating':
      return {
        kind: 'imdb',
        valueText: `IMDb ${value.toFixed(1)}`,
        sourceLabel: null,
      };
    case 'themoviedb://image.rating':
      return {
        kind: 'tmdb',
        valueText: `TMDB ${value.toFixed(1)}`,
        sourceLabel: 'Audience',
      };
    default:
      return null;
  }
}
