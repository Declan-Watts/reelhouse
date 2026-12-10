import type { PlexMetadataDto, PlexStreamDto } from '../../data/plexModels';
import type { PlexMarker, TranscodeDecision } from '../../data/reelhouseContracts';
import { formatMediaBadges, formatTrackLabel, isSdhSubtitleStream, type PlaybackModeKind } from '../kit/vocabulary';

export interface PlayerOutput {
  direct: boolean;
  decision?: TranscodeDecision;
  width: number;
  height: number;
  bitrate?: number;
  videoCodec?: string;
  audioCodec?: string;
}

export function playbackMode(output: PlayerOutput): PlaybackModeKind {
  return output.direct ? 'direct_play' : decisionPlaybackMode(output.decision);
}

function decisionPlaybackMode(decision?: TranscodeDecision): PlaybackModeKind {
  const streams = decision?.streams ?? [];
  const converts = (type: number) => streams.some((s) => s.streamType === type && s.decision.toLowerCase() === 'transcode');
  if (converts(1) || streams.some((s) => s.streamType === 3 && s.decision.toLowerCase() === 'burn')) {
    return 'converting_video';
  }
  if (converts(2)) return 'converting_audio';
  if (decision?.containerDecision?.toLowerCase() === 'copy' ||
      streams.some((s) => s.streamType === 1 && s.decision.toLowerCase() === 'copy')) return 'direct_stream';
  return 'unknown';
}

export function decisionReason(decision: TranscodeDecision): string | undefined {
  if (decision.streams.some((stream) => stream.streamType === 3 && stream.decision.toLowerCase() === 'burn')) {
    return 'The server is adding subtitles to the picture.';
  }
  switch (decisionPlaybackMode(decision)) {
    case 'converting_video': return 'The server is converting the video for playback.';
    case 'converting_audio': return 'The server is converting the audio for playback.';
    case 'direct_stream': return 'The server is repackaging the stream for playback.';
    default: return undefined;
  }
}

const decisionActions = new Map([
  ['copy', 'Copied'],
  ['transcode', 'Converted'],
  ['burn', 'Burned in'],
]);

export function decisionStreamLabel(decision: string, codec?: string): string | undefined {
  const action = decisionActions.get(decision.toLowerCase());
  if (!action) return undefined;
  const format = codecLabel(codec);
  return format ? `${format} (${action.toLowerCase()})` : action;
}

export function codecLabel(codec?: string): string | undefined {
  const value = codec?.trim();
  if (!value || value.toLowerCase() === 'unknown') return undefined;
  const names: Record<string, string> = {
    h264: 'H.264', avc1: 'H.264', avc3: 'H.264', hevc: 'HEVC', h265: 'HEVC', hvc1: 'HEVC', hev1: 'HEVC',
    ac3: 'AC-3', 'ac-3': 'AC-3', eac3: 'E-AC-3', 'ec-3': 'E-AC-3', aac: 'AAC', mp4a: 'AAC',
    av01: 'AV1', vp09: 'VP9',
  };
  const key = value.toLowerCase().split('.')[0]!;
  return Object.hasOwn(names, key) ? names[key] : value.toUpperCase();
}

export function postPlayWindow(
  markers: readonly PlexMarker[],
  position: number,
  episode: boolean,
  ended: boolean,
  watchingCredits: boolean,
) {
  const final = markers.filter((m) => m.type === 'credits' && m.final && m.endTimeOffset > m.startTimeOffset)
    .reduce<PlexMarker | undefined>((earliest, m) => !earliest || m.startTimeOffset < earliest.startTimeOffset ? m : earliest, undefined);
  const inWindow = (marker: PlexMarker) => position >= marker.startTimeOffset && position < marker.endTimeOffset;
  const visible = episode && (ended || (!watchingCredits && !!final && position >= final.startTimeOffset));
  const skip = !visible && !ended
    ? markers.find((m) => inWindow(m) && (m.type === 'intro' || (m.type === 'credits' && (!m.final || !episode))))
    : undefined;
  return { visible, skip };
}

function languageTag(stream: PlexStreamDto) {
  return (stream.languageTag?.split('-')[0] ?? stream.languageCode ?? stream.language)?.toLowerCase();
}

function displayName(tag: string, locale: string): string | undefined {
  try {
    return new Intl.DisplayNames([locale], { type: 'language' }).of(tag);
  } catch {
    return undefined;
  }
}

export function orderedTracks(streams: PlexStreamDto[], audio: PlexStreamDto | undefined, locale: string) {
  const device = locale.split('-')[0]?.toLowerCase();
  const deviceName = device && displayName(device, 'en')?.toLowerCase();
  const priority = (stream: PlexStreamDto) => {
    const tag = languageTag(stream);
    if (stream.forced) return 3;
    if (tag && audio && tag === languageTag(audio)) return 0;
    if (tag === device || (deviceName && stream.language?.toLowerCase() === deviceName)) return 1;
    return 2;
  };
  const rows = streams.filter((stream): stream is PlexStreamDto & { id: number } => stream.id !== undefined)
    .sort((a, b) => priority(a) - priority(b) ||
      (a.language ?? a.displayTitle ?? '').localeCompare(b.language ?? b.displayTitle ?? '', locale))
    .map((stream) => {
      const text = [stream.title, stream.displayTitle, stream.extendedDisplayTitle].filter(Boolean).join(' ').toLowerCase();
      const region = stream.languageTag?.split('-').find((part, i) => i > 0 && /^[A-Z]{2}$/.test(part)) ??
        stream.displayTitle?.match(/\(([A-Z]{2})\)/)?.[1];
      const label = formatTrackLabel({
        language: stream.language ?? stream.displayTitle?.split(' (')[0],
        region: region === 'CC' ? undefined : region,
        forced: stream.forced || text.includes('forced'),
        sdh: stream.streamType === 3 && isSdhSubtitleStream(!!stream.hearingImpaired, stream.title, stream.displayTitle),
        commentary: text.includes('commentary'),
        descriptive: text.includes('descriptive') || text.includes('audio description'),
      });
      return { stream, label: [label.label, ...label.chips].join(' · ') };
    });
  return rows.map(({ stream, label }) => {
    const similar = rows.filter((row) => row.label === label);
    const native = stream.languageTag && displayName(stream.languageTag.split('-')[0]!, stream.languageTag);
    const nativeName = native && native.toLowerCase() !== stream.language?.toLowerCase() ? native : undefined;
    const details: (string | undefined)[] = [];
    if (similar.length > 1) {
      details.push(stream.codec?.toUpperCase());
      if (similar.filter((row) => row.stream.codec === stream.codec).length > 1) {
        const title = stream.title ?? stream.extendedDisplayTitle;
        details.push(title && similar.filter((row) => (row.stream.title ?? row.stream.extendedDisplayTitle) === title).length === 1
          ? title : `Track ${similar.findIndex((row) => row.stream.id === stream.id) + 1}`);
      }
    }
    return { id: stream.id, label, detail: details.filter(Boolean).join(' · '), nativeName };
  });
}

export function playerBadges(item: PlexMetadataDto, audioId: number | null) {
  const media = item.media[0];
  const streams = media?.parts[0]?.streams ?? [];
  const audio = streams.find((s) => s.streamType === 2 && s.id === audioId);
  const video = streams.find((s) => s.streamType === 1);
  return formatMediaBadges({
    videoResolution: media?.videoResolution, doviPresent: video?.doviPresent, colorTrc: video?.colorTrc,
    audioProfile: audio?.profile, audioTitle: audio?.title ?? audio?.displayTitle, audioChannels: audio?.channels,
    hasSdhSubtitle: streams.some((s) => s.streamType === 3 &&
      isSdhSubtitleStream(!!s.hearingImpaired, s.title, s.displayTitle)),
  });
}

export function postPlayCard(
  windowOpen: boolean,
  nextKnown: boolean,
  nextResolved: boolean,
  autoplay: boolean,
  watchingCredits: boolean,
  consecutive: number,
) {
  if (!windowOpen) return 'hidden';
  if (!nextKnown) return nextResolved ? 'no-next' : 'waiting';
  if (!autoplay || watchingCredits) return 'manual';
  return consecutive >= 3 ? 'still-watching' : 'countdown';
}
