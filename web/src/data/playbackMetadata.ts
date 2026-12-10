import type { PlexPartDto, SelectedServer } from './plexModels';
import { requireTranscodeDecision } from './plexPlayback';
import type { TranscodeDecision } from './reelhouseContracts';

function record(value: unknown): Record<string, unknown> | undefined {
  return value && typeof value === 'object' && !Array.isArray(value)
    ? value as Record<string, unknown>
    : undefined;
}

function firstRecord(value: unknown) {
  return Array.isArray(value) ? record(value[0]) : record(value);
}

function text(value: unknown): string | undefined {
  return typeof value === 'string' ? value : undefined;
}

function number(value: unknown): number | undefined {
  if (typeof value !== 'number' && (typeof value !== 'string' || !value.trim())) return undefined;
  const parsed = Number(value);
  return Number.isFinite(parsed) ? parsed : undefined;
}

/** Approves using the existing A1 rule and reads only the first requested rendition and part. */
export function parseApprovedDecision(body: unknown): TranscodeDecision {
  requireTranscodeDecision(body);
  const container = record(record(body)?.MediaContainer);
  const media = firstRecord(firstRecord(container?.Metadata)?.Media);
  const part = firstRecord(media?.Part);
  const streams = (Array.isArray(part?.Stream) ? part.Stream : []).flatMap((value: unknown) => {
    const stream = record(value);
    const streamType = number(stream?.streamType);
    const decision = text(stream?.decision);
    return streamType === undefined || decision === undefined ? [] : [{ streamType, decision, codec: text(stream?.codec) }];
  });
  const width = number(media?.width);
  const height = number(media?.height);
  return {
    generalDecisionCode: number(container?.generalDecisionCode),
    generalDecisionText: text(container?.generalDecisionText),
    directPlayDecisionCode: number(container?.directPlayDecisionCode),
    directPlayDecisionText: text(container?.directPlayDecisionText),
    transcodeDecisionCode: number(container?.transcodeDecisionCode),
    transcodeDecisionText: text(container?.transcodeDecisionText),
    containerDecision: text(part?.decision),
    streams,
    width: width && width > 0 ? width : undefined,
    height: height && height > 0 ? height : undefined,
  };
}

/** Signed single-frame request. Return null when the part has no SD index. */
export function previewThumbnailUrl(server: SelectedServer, part: PlexPartDto, offsetMs: number): string | null {
  if (!Number.isSafeInteger(part.id) || (part.id ?? 0) <= 0) return null;
  if (!part.indexes?.split(',').some((index) => index.trim() === 'sd') || !Number.isFinite(offsetMs)) return null;
  const offset = Math.max(0, Math.trunc(offsetMs));
  const url = new URL(`${server.baseUrl.replace(/\/+$/, '')}/library/parts/${part.id}/indexes/sd/${offset}`);
  url.searchParams.set('X-Plex-Token', server.accessToken);
  return url.toString();
}
