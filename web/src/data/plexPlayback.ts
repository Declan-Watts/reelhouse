import { PlexHttpError } from './http';
import { buildPlexHeaders, PLEX_DEFAULT_DEVICE_NAME, PLEX_PLATFORM, PLEX_PRODUCT } from './plexClientHeaders';
import type { PlexMetadataDto, PlexPartDto, PlexStreamDto, SelectedServer } from './plexModels';

const DIRECT_PLAY_CONTAINERS = new Set(['mp4', 'mkv', 'webm', 'ts', 'mpegts', 'mov']);
const WEB_DIRECT_PLAY_CONTAINERS = new Set(['mp4', 'webm', 'mov']);

export type QualityId = 'original' | '1080p' | '720p' | '480p';

export interface QualityOption {
  readonly id: QualityId;
  readonly label: string;
  readonly height: number | null;
  readonly maxVideoBitrate: number | null;
  readonly videoResolution: string | null;
  readonly videoQuality: number | null;
}

export const QUALITY_OPTIONS: readonly QualityOption[] = [
  {
    id: 'original',
    label: 'Original',
    height: null,
    maxVideoBitrate: null,
    videoResolution: null,
    videoQuality: null,
  },
  {
    id: '1080p',
    label: '1080p (8 Mbps)',
    height: 1080,
    maxVideoBitrate: 8000,
    videoResolution: '1920x1080',
    videoQuality: 60,
  },
  {
    id: '720p',
    label: '720p (4 Mbps)',
    height: 720,
    maxVideoBitrate: 4000,
    videoResolution: '1280x720',
    videoQuality: 100,
  },
  {
    id: '480p',
    label: '480p (1.5 Mbps)',
    height: 480,
    maxVideoBitrate: 1500,
    videoResolution: '720x480',
    videoQuality: 60,
  },
] as const;

export function parseQualityId(raw: string | null | undefined): QualityId {
  if (raw === '1080p' || raw === '720p' || raw === '480p') return raw;
  return 'original';
}

export function getQualityOption(id: QualityId): QualityOption {
  return QUALITY_OPTIONS.find((q) => q.id === id) ?? QUALITY_OPTIONS[0]!;
}

export function sourceResolutionHeight(item: PlexMetadataDto): number | null {
  const media = item.media[0];
  if (!media) return null;

  const resStr = media.videoResolution?.trim().toLowerCase();
  if (resStr) {
    if (resStr === '4k') return 2160;
    if (resStr === 'sd') return 480;
    const numeric = Number.parseInt(resStr, 10);
    if (Number.isFinite(numeric) && numeric > 0) return numeric;
  }

  const videoStream = media.parts[0]?.streams.find((s) => s.streamType === 1);
  const height = media.height ?? videoStream?.height ?? 0;
  const width = media.width ?? videoStream?.width ?? 0;
  if (height > 0 || width > 0) {
    // Account for wide cinema aspect ratios (e.g. 1920x800 is 1080p)
    const fromWidth = width > 0 ? Math.round((width * 9) / 16) : 0;
    return Math.max(height, fromWidth);
  }

  return null;
}

export function availableQualityOptions(item: PlexMetadataDto): QualityOption[] {
  const sourceHeight = sourceResolutionHeight(item);
  if (sourceHeight === null) return [...QUALITY_OPTIONS];
  return QUALITY_OPTIONS.filter((opt) => opt.height === null || opt.height < sourceHeight);
}

export function resolveEffectiveQuality(preferred: QualityId, item: PlexMetadataDto): QualityId {
  if (preferred === 'original') return 'original';
  const available = availableQualityOptions(item);
  return available.some((opt) => opt.id === preferred) ? preferred : 'original';
}

export function getPrimaryPart(item: PlexMetadataDto): PlexPartDto | null {
  return item.media[0]?.parts[0] ?? null;
}

export function getAudioStreams(item: PlexMetadataDto): PlexStreamDto[] {
  return (getPrimaryPart(item)?.streams ?? []).filter((s) => s.streamType === 2 && s.id !== undefined);
}

export function getSubtitleStreams(item: PlexMetadataDto): PlexStreamDto[] {
  return (getPrimaryPart(item)?.streams ?? []).filter((s) => s.streamType === 3 && s.id !== undefined);
}

export function getSelectedAudioStreamId(item: PlexMetadataDto): number | null {
  const streams = getAudioStreams(item);
  const active = streams.find((s) => s.selected) ?? streams.find((s) => s.default) ?? streams[0];
  return active?.id ?? null;
}

export function getSelectedSubtitleStreamId(item: PlexMetadataDto): number {
  const streams = getSubtitleStreams(item);
  const active = streams.find((s) => s.selected);
  return active?.id ?? 0;
}

export function formatStreamLabel(stream: PlexStreamDto): string {
  // Plex builds extendedDisplayTitle as "{title} ({details})", so an untitled stream comes back
  // wrapped in parentheses, e.g. "(English EAC3 5.1)".
  const ext = stream.extendedDisplayTitle?.trim().replace(/^\((.*)\)$/, '$1');
  const disp = stream.displayTitle?.trim();
  let base = ext || disp || '';
  if (!base) {
    const lang = stream.title?.trim() || stream.language?.trim() || stream.languageCode?.trim() || '';
    const codec = stream.codec?.trim().toUpperCase() || '';
    if (lang && codec) {
      base = `${lang} (${codec})`;
    } else {
      base = lang || codec || 'Unknown';
    }
  }
  if (stream.forced && !/\bforced\b/i.test(base)) {
    return `${base} (Forced)`;
  }
  return base;
}

export type SubtitleTranscodeMode = 'burn' | 'none';

export interface TranscodeOptions {
  deviceName?: string;
  quality?: QualityId;
  subtitles?: SubtitleTranscodeMode;
  platform?: string;
}

function codecFor(part: PlexPartDto, streamType: number, mediaCodec?: string): string | null {
  const matching = part.streams.filter((s) => s.streamType === streamType);
  const stream =
    matching.find((s) => s.selected) ??
    matching.find((s) => s.default) ??
    matching[0];
  const codec = stream?.codec ?? mediaCodec;
  return codec ? codec.toLowerCase() : null;
}

export function directPlayPart(
  item: PlexMetadataDto,
  isCodecSupported: (codec: string, streamType: number) => boolean,
  allowedContainers: ReadonlySet<string> = DIRECT_PLAY_CONTAINERS,
): PlexPartDto | null {
  const media = item.media[0];
  if (!media) return null;
  const part = media.parts[0];
  if (!part) return null;
  const container = (part.container ?? media.container)?.toLowerCase();
  if (!container || !allowedContainers.has(container) || !part.key.startsWith('/') || part.key.startsWith('//')) {
    return null;
  }

  const video = codecFor(part, 1, media.videoCodec);
  const audio = codecFor(part, 2, media.audioCodec);
  if (!video || !audio) return null;
  return isCodecSupported(video, 1) && isCodecSupported(audio, 2) ? part : null;
}

export function browserSupportsDirectPlay(item: PlexMetadataDto): PlexPartDto | null {
  if (typeof document === 'undefined') return null;
  const video = document.createElement('video');
  if (typeof video.canPlayType !== 'function') return null;

  const media = item.media[0];
  const part = media?.parts[0];
  const container = (part?.container ?? media?.container)?.toLowerCase();
  if (!container || !WEB_DIRECT_PLAY_CONTAINERS.has(container)) return null;

  const audio = part?.streams.filter((stream) => stream.streamType === 2) ?? [];
  const defaultAudio = audio.find((stream) => stream.default) ?? audio[0];
  const selectedAudio = audio.find((stream) => stream.selected);
  if (selectedAudio && selectedAudio !== defaultAudio) return null;

  const mimeBase = container === 'webm' ? 'video/webm' : 'video/mp4';
  const codecMap: Record<string, string> = {
    h264: 'avc1.640028',
    avc: 'avc1.640028',
    hevc: 'hvc1.1.6.L93.B0',
    h265: 'hvc1.1.6.L93.B0',
    ac3: 'ac-3',
    eac3: 'ec-3',
    ec3: 'ec-3',
    vp8: 'vp8',
    vp9: 'vp09.00.10.08',
    av1: 'av01.0.04M.08',
    aac: 'mp4a.40.2',
    mp3: 'mp3',
    opus: 'opus',
    vorbis: 'vorbis',
    flac: 'flac',
  };

  return directPlayPart(
    item,
    (codec, _streamType) => {
      const mapped = codecMap[codec.toLowerCase()];
      if (!mapped) return false;
      const support = video.canPlayType(`${mimeBase}; codecs="${mapped}"`);
      return support === 'probably' || support === 'maybe';
    },
    WEB_DIRECT_PLAY_CONTAINERS,
  );
}

export function directPlayUrl(server: SelectedServer, part: PlexPartDto): string {
  const base = server.baseUrl.replace(/\/+$/, '');
  const url = new URL(`${base}${part.key}`);
  url.searchParams.set('X-Plex-Token', server.accessToken);
  return url.toString();
}

function metadataPath(ratingKey: string): string {
  return `/library/metadata/${ratingKey}`;
}

export function applyTranscodeParams(
  params: URLSearchParams,
  clientId: string,
  ratingKey: string,
  positionMs: number,
  sessionId: string,
  options?: TranscodeOptions,
): void {
  const qualityId = options?.quality ?? 'original';
  const quality = getQualityOption(qualityId);
  const isFixed = quality.id !== 'original';

  params.set('path', metadataPath(ratingKey));
  params.set('protocol', 'hls');
  params.set('directPlay', '0');
  params.set('directStream', isFixed ? '0' : '1');
  params.set('mediaIndex', '0');
  params.set('partIndex', '0');
  params.set('offset', String(Math.floor(Math.max(0, positionMs) / 1000)));
  params.set('fastSeek', '1');
  params.set('hasMDE', '1');
  params.set('session', sessionId);

  if (isFixed && quality.maxVideoBitrate !== null && quality.videoResolution && quality.videoQuality !== null) {
    params.set('maxVideoBitrate', String(quality.maxVideoBitrate));
    params.set('videoResolution', quality.videoResolution);
    params.set('videoQuality', String(quality.videoQuality));
  }

  if (options?.subtitles) {
    params.set('subtitles', options.subtitles);
  }

  params.set('X-Plex-Session-Identifier', sessionId);
  params.set('X-Plex-Client-Identifier', clientId);
  params.set('X-Plex-Device-Name', options?.deviceName ?? PLEX_DEFAULT_DEVICE_NAME);
  params.set('X-Plex-Product', PLEX_PRODUCT);
  params.set('X-Plex-Platform', options?.platform ?? PLEX_PLATFORM);
}

export function transcodeUrl(
  server: SelectedServer,
  clientId: string,
  ratingKey: string,
  positionMs: number,
  sessionId: string,
  optionsOrPlatform?: TranscodeOptions | string,
): string {
  const options: TranscodeOptions | undefined =
    typeof optionsOrPlatform === 'string' ? { platform: optionsOrPlatform } : optionsOrPlatform;
  const base = server.baseUrl.replace(/\/+$/, '');
  const url = new URL(`${base}/video/:/transcode/universal/start.m3u8`);
  applyTranscodeParams(url.searchParams, clientId, ratingKey, positionMs, sessionId, options);
  url.searchParams.set('X-Plex-Token', server.accessToken);
  return url.toString();
}

export function transcodeDecisionUrl(
  server: SelectedServer,
  clientId: string,
  ratingKey: string,
  positionMs: number,
  sessionId: string,
  options?: TranscodeOptions,
): string {
  const base = server.baseUrl.replace(/\/+$/, '');
  const url = new URL(`${base}/video/:/transcode/universal/decision`);
  applyTranscodeParams(url.searchParams, clientId, ratingKey, positionMs, sessionId, options);
  return url.toString();
}

export class PlaybackRequestError extends PlexHttpError {
  constructor(status: number) {
    super({ status, target: 'server', message: `Plex returned HTTP ${status}` });
  }
}

export class TranscodeDecisionError extends Error {
  constructor(readonly unsupportedDolbyVision = false) {
    super('Plex did not approve the requested stream');
  }
}

export function requireTranscodeDecision(body: unknown): void {
  if (typeof body !== 'object' || body === null || !('MediaContainer' in body)) {
    throw new TranscodeDecisionError();
  }
  const container = body.MediaContainer;
  if (typeof container !== 'object' || container === null) throw new TranscodeDecisionError();
  const general = 'generalDecisionCode' in container ? Number(container.generalDecisionCode) : NaN;
  const transcode = 'transcodeDecisionCode' in container ? Number(container.transcodeDecisionCode) : NaN;
  // Plex can reject direct play independently of approving the requested HLS stream.
  if (general >= 2000 || transcode >= 2000 || (general !== 1001 && transcode !== 1001)) {
    const text = 'transcodeDecisionText' in container ? container.transcodeDecisionText : undefined;
    const unsupportedDolbyVision = transcode === 2003 && typeof text === 'string' &&
      /\b(?:DoVi|Dolby Vision) \(?Profile 5\)? colou?r space is not supported\b/i.test(text);
    throw new TranscodeDecisionError(unsupportedDolbyVision);
  }
}

export const START_RETRY_DELAYS_MS = [500, 1500, 3500] as const;
export const RECOVERY_DELAYS_MS = [1000, 2000, 4000] as const;

export function isRetryableStartStatus(status: number): boolean {
  return [0, 400, 404, 408, 410, 429].includes(status) || status >= 500;
}

export type TimelineState = 'playing' | 'paused' | 'stopped';

export interface TimelineRequestSpec {
  url: string;
  headers: Record<string, string>;
}

export function buildTimelineRequest(
  server: SelectedServer,
  clientId: string,
  deviceName: string,
  sessionId: string,
  ratingKey: string,
  state: TimelineState,
  positionMs: number,
  durationMs: number,
): TimelineRequestSpec {
  const base = server.baseUrl.replace(/\/+$/, '');
  const url = new URL(`${base}/:/timeline`);
  url.searchParams.set('ratingKey', ratingKey);
  url.searchParams.set('key', metadataPath(ratingKey));
  url.searchParams.set('state', state);
  url.searchParams.set('time', String(Math.floor(Math.max(0, positionMs))));
  url.searchParams.set('duration', String(Math.floor(Math.max(0, durationMs))));
  const headers = buildPlexHeaders(clientId, deviceName, server.accessToken, {
    'X-Plex-Session-Identifier': sessionId,
  });
  return { url: url.toString(), headers };
}
