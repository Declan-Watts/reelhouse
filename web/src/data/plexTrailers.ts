import { fetchWithTimeout } from './http';
import { buildPlexHeaders, PLEX_DEFAULT_DEVICE_NAME } from './plexClientHeaders';
import { DISCOVER_BASE_URL, METADATA_BASE_URL } from './plexDiscoverApi';
import {
  extractDiscoverRatingKey,
  isItemEpisode,
  isItemSeason,
  itemDiscoverRatingKey,
  type MediaItem,
  type PlexMetadataDto,
} from './plexModels';

export interface PlexExtraPart {
  key: string;
  container?: string;
}

export interface PlexExtraMedia {
  protocol?: string;
  container?: string;
  videoCodec?: string;
  audioCodec?: string;
  bitrate?: number;
  parts: PlexExtraPart[];
}

export interface PlexExtraClip {
  type: string;
  subtype?: string;
  extraType?: number;
  primary: boolean;
  title?: string;
  media: PlexExtraMedia[];
}

export interface TrailerSource {
  readonly kind: 'hls' | 'mp4';
  readonly providerBaseUrl: string;
  readonly partKey: string;
}

type JsonRecord = Record<string, unknown>;

function asRecord(value: unknown): JsonRecord | null {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
    ? (value as JsonRecord)
    : null;
}

function asArray(value: unknown): unknown[] {
  return Array.isArray(value) ? value : [];
}

function asOptionalString(value: unknown): string | undefined {
  if (typeof value === 'string') return value;
  if (typeof value === 'number') return String(value);
  return undefined;
}

function asOptionalNumber(value: unknown): number | undefined {
  if (typeof value === 'number' && Number.isFinite(value)) return value;
  if (typeof value === 'string' && value.trim().length > 0) {
    const parsed = Number(value);
    if (Number.isFinite(parsed)) return parsed;
  }
  return undefined;
}

function asBoolean(value: unknown): boolean {
  if (typeof value === 'boolean') return value;
  if (typeof value === 'number') return value !== 0;
  if (typeof value === 'string') return value === 'true' || value === '1';
  return false;
}

export function isSafeRelativePartKey(partKey: string): boolean {
  const trimmed = partKey.trim();
  return trimmed.startsWith('/') && !trimmed.startsWith('//') && !trimmed.includes('\\');
}

export function parseExtrasContainer(json: string): PlexExtraClip[] {
  if (!json.trim()) return [];
  const root = asRecord(JSON.parse(json) as unknown);
  const container = root ? asRecord(root.MediaContainer) : null;
  if (!container) return [];

  const clips: PlexExtraClip[] = [];
  for (const raw of asArray(container.Metadata)) {
    const obj = asRecord(raw);
    if (!obj) continue;
    const type = asOptionalString(obj.type) ?? '';
    const media: PlexExtraMedia[] = [];
    for (const rawMedia of asArray(obj.Media)) {
      const m = asRecord(rawMedia);
      if (!m) continue;
      const parts: PlexExtraPart[] = [];
      for (const rawPart of asArray(m.Part)) {
        const p = asRecord(rawPart);
        if (!p) continue;
        const key = asOptionalString(p.key)?.trim();
        if (!key) continue;
        parts.push({ key, container: asOptionalString(p.container) });
      }
      media.push({
        protocol: asOptionalString(m.protocol),
        container: asOptionalString(m.container),
        videoCodec: asOptionalString(m.videoCodec),
        audioCodec: asOptionalString(m.audioCodec),
        bitrate: asOptionalNumber(m.bitrate),
        parts,
      });
    }
    clips.push({
      type,
      subtype: asOptionalString(obj.subtype),
      extraType: asOptionalNumber(obj.extraType),
      primary: asBoolean(obj.primary),
      title: asOptionalString(obj.title),
      media,
    });
  }
  return clips;
}

function isTrailerClip(clip: PlexExtraClip): boolean {
  if (clip.type.toLowerCase() !== 'clip') return false;
  if (clip.subtype?.toLowerCase() === 'trailer') return true;
  if (clip.subtype === undefined && clip.extraType === 1) return true;
  return false;
}

function isAvcCodec(codec?: string): boolean {
  const lower = codec?.toLowerCase();
  return lower === 'h264' || lower === 'avc' || lower === 'avc1';
}

function isAacCodec(codec?: string): boolean {
  const lower = codec?.toLowerCase();
  return lower === 'aac' || lower === 'mp4a';
}

export function selectDiscoverHlsTrailer(
  clips: readonly PlexExtraClip[],
  baseUrl: string = DISCOVER_BASE_URL,
): TrailerSource | null {
  interface Candidate {
    source: TrailerSource;
    score: number;
    order: number;
  }

  const candidates: Candidate[] = [];
  let order = 0;

  for (const clip of clips) {
    if (!isTrailerClip(clip)) continue;
    const isExactSubtype = clip.subtype?.toLowerCase() === 'trailer';
    for (const media of clip.media) {
      const isHlsProtocol = media.protocol?.toLowerCase() === 'hls';
      for (const part of media.parts) {
        if (!isSafeRelativePartKey(part.key)) continue;
        const lowerKey = part.key.toLowerCase();
        const isHlsKey = lowerKey.includes('.m3u8');
        if (!isHlsProtocol && !isHlsKey) continue;

        let score = 0;
        if (isExactSubtype) score += 100;
        if (clip.primary) score += 40;
        if (isHlsProtocol) score += 20;
        if (isAvcCodec(media.videoCodec)) score += 15;
        if (isAacCodec(media.audioCodec)) score += 10;
        // Prefer master HLS playlist over fixed single-bitrate playlist
        if (lowerKey.endsWith('/hls.m3u8')) score += 5;

        candidates.push({
          source: {
            kind: 'hls',
            providerBaseUrl: baseUrl.replace(/\/+$/, ''),
            partKey: part.key.trim(),
          },
          score,
          order: order++,
        });
      }
    }
  }

  if (candidates.length === 0) return null;
  candidates.sort((a, b) => (b.score !== a.score ? b.score - a.score : a.order - b.order));
  return candidates[0]!.source;
}

export function selectMetadataMp4Trailer(
  clips: readonly PlexExtraClip[],
  baseUrl: string = METADATA_BASE_URL,
): TrailerSource | null {
  interface Candidate {
    source: TrailerSource;
    score: number;
    bitrate: number;
    order: number;
  }

  const candidates: Candidate[] = [];
  let order = 0;

  for (const clip of clips) {
    if (!isTrailerClip(clip)) continue;
    const isExactSubtype = clip.subtype?.toLowerCase() === 'trailer';
    for (const media of clip.media) {
      const mediaContainer = media.container?.toLowerCase();
      const mediaProtocol = media.protocol?.toLowerCase();
      for (const part of media.parts) {
        if (!isSafeRelativePartKey(part.key)) continue;
        const partContainer = part.container?.toLowerCase();
        const lowerKey = part.key.toLowerCase();
        const isMp4 =
          partContainer === 'mp4' ||
          mediaContainer === 'mp4' ||
          mediaProtocol === 'mp4' ||
          lowerKey.includes('/mp4') ||
          lowerKey.endsWith('.mp4');
        if (!isMp4) continue;

        let score = 0;
        if (isExactSubtype) score += 100;
        if (clip.primary) score += 40;
        if (isAvcCodec(media.videoCodec)) score += 15;
        if (isAacCodec(media.audioCodec)) score += 10;

        candidates.push({
          source: {
            kind: 'mp4',
            providerBaseUrl: baseUrl.replace(/\/+$/, ''),
            partKey: part.key.trim(),
          },
          score,
          bitrate: media.bitrate ?? 0,
          order: order++,
        });
      }
    }
  }

  if (candidates.length === 0) return null;
  candidates.sort((a, b) => {
    if (b.score !== a.score) return b.score - a.score;
    if (b.bitrate !== a.bitrate) return b.bitrate - a.bitrate;
    return a.order - b.order;
  });
  return candidates[0]!.source;
}

export function buildTrailerPlaybackUrl(source: TrailerSource, accountToken: string): string {
  if (!isSafeRelativePartKey(source.partKey)) {
    throw new Error('Refusing to follow unsafe trailer path');
  }
  const base = new URL(source.providerBaseUrl);
  const resolved = new URL(source.partKey, base);
  if (resolved.protocol !== base.protocol || resolved.host !== base.host) {
    throw new Error('Refusing to send Plex token to unexpected host');
  }
  resolved.searchParams.set('X-Plex-Token', accountToken);
  return resolved.toString();
}

export function trailerGuidIdForMediaItem(item: MediaItem): string | null {
  if (isItemEpisode(item) || isItemSeason(item)) {
    return extractDiscoverRatingKey(item.grandparentGuid);
  }
  return itemDiscoverRatingKey(item);
}

export function trailerGuidIdForMetadata(
  dto: PlexMetadataDto,
  fallbackDiscoverKey?: string,
): string | null {
  const lower = dto.type.toLowerCase();
  if (lower === 'episode' || lower === 'season') {
    return extractDiscoverRatingKey(dto.grandparentGuid);
  }
  const fromGuid = extractDiscoverRatingKey(dto.guid);
  if (fromGuid) return fromGuid;
  const fallback = fallbackDiscoverKey?.trim();
  return fallback && fallback.length > 0 ? fallback : null;
}

interface TrailerCacheEntry {
  source: TrailerSource | null;
  mp4Checked: boolean;
  expiresAtMs: number;
}

interface TrailerFetchOutcome {
  source: TrailerSource | null;
  failed: boolean;
}

const MAX_TRAILER_CACHE_ENTRIES = 200;
const TRAILER_HIT_TTL_MS = 60 * 60 * 1000;
const TRAILER_MISS_TTL_MS = 15 * 60 * 1000;
const TRAILER_ERROR_TTL_MS = 30 * 1000;
const TRAILER_FETCH_TIMEOUT_MS = 10_000;

export class TrailerService {
  private readonly deviceName: string;
  private readonly discoverBaseUrl: string;
  private readonly metadataBaseUrl: string;
  private readonly fetchFn: typeof fetch;
  private readonly clock: () => number;
  private readonly cache = new Map<string, TrailerCacheEntry>();
  private readonly inFlight = new Map<string, Promise<TrailerSource | null>>();

  constructor(options?: {
    deviceName?: string;
    discoverBaseUrl?: string;
    metadataBaseUrl?: string;
    fetchFn?: typeof fetch;
    clock?: () => number;
  }) {
    this.deviceName = options?.deviceName ?? PLEX_DEFAULT_DEVICE_NAME;
    this.discoverBaseUrl = (options?.discoverBaseUrl ?? DISCOVER_BASE_URL).replace(/\/+$/, '');
    this.metadataBaseUrl = (options?.metadataBaseUrl ?? METADATA_BASE_URL).replace(/\/+$/, '');
    this.fetchFn = options?.fetchFn ?? ((input, init) => fetch(input, init));
    this.clock = options?.clock ?? (() => Date.now());
  }

  private setCache(id: string, entry: TrailerCacheEntry): void {
    if (this.cache.has(id)) {
      this.cache.delete(id);
    } else if (this.cache.size >= MAX_TRAILER_CACHE_ENTRIES) {
      const oldest = this.cache.keys().next().value;
      if (oldest !== undefined) this.cache.delete(oldest);
    }
    this.cache.set(id, entry);
  }

  private getFreshCache(id: string): TrailerCacheEntry | undefined {
    const entry = this.cache.get(id);
    if (!entry) return undefined;
    if (this.clock() >= entry.expiresAtMs) {
      this.cache.delete(id);
      return undefined;
    }
    return entry;
  }

  async resolveTrailer(
    guidId: string,
    accountToken: string,
    clientId: string,
  ): Promise<TrailerSource | null> {
    const id = guidId.trim();
    if (!id) return null;

    const cached = this.getFreshCache(id);
    if (cached !== undefined) return cached.source;

    const existing = this.inFlight.get(id);
    if (existing) return existing;

    const promise = (async (): Promise<TrailerSource | null> => {
      const hls = await this.fetchDiscoverHls(id, accountToken, clientId);
      if (hls.source) {
        this.setCache(id, {
          source: hls.source,
          mp4Checked: false,
          expiresAtMs: this.clock() + TRAILER_HIT_TTL_MS,
        });
        return hls.source;
      }

      const mp4 = await this.fetchMetadataMp4(id, accountToken, clientId);
      const ttl = mp4.source
        ? TRAILER_HIT_TTL_MS
        : hls.failed || mp4.failed
          ? TRAILER_ERROR_TTL_MS
          : TRAILER_MISS_TTL_MS;
      this.setCache(id, {
        source: mp4.source,
        mp4Checked: !mp4.failed,
        expiresAtMs: this.clock() + ttl,
      });
      return mp4.source;
    })();

    this.inFlight.set(id, promise);
    try {
      return await promise;
    } finally {
      if (this.inFlight.get(id) === promise) {
        this.inFlight.delete(id);
      }
    }
  }

  async resolveMp4Fallback(
    guidId: string,
    accountToken: string,
    clientId: string,
  ): Promise<TrailerSource | null> {
    const id = guidId.trim();
    if (!id) return null;

    const cached = this.getFreshCache(id);
    if (cached?.mp4Checked) {
      return cached.source?.kind === 'mp4' ? cached.source : null;
    }

    const mp4 = await this.fetchMetadataMp4(id, accountToken, clientId);
    const ttl = mp4.source
      ? TRAILER_HIT_TTL_MS
      : mp4.failed
        ? TRAILER_ERROR_TTL_MS
        : TRAILER_MISS_TTL_MS;
    this.setCache(id, {
      source: mp4.source,
      mp4Checked: !mp4.failed,
      expiresAtMs: this.clock() + ttl,
    });
    return mp4.source;
  }

  clearCache(): void {
    this.cache.clear();
    this.inFlight.clear();
  }

  private async fetchDiscoverHls(
    guidId: string,
    accountToken: string,
    clientId: string,
  ): Promise<TrailerFetchOutcome> {
    try {
      const url = new URL(`/library/metadata/${encodeURIComponent(guidId)}/extras`, this.discoverBaseUrl);
      const response = await fetchWithTimeout(
        this.fetchFn,
        url.toString(),
        {
          method: 'GET',
          headers: buildPlexHeaders(clientId, this.deviceName, accountToken),
        },
        { timeoutMs: TRAILER_FETCH_TIMEOUT_MS },
      );
      if (response.status === 404) return { source: null, failed: false };
      if (!response.ok) return { source: null, failed: true };
      const clips = parseExtrasContainer(await response.text());
      return { source: selectDiscoverHlsTrailer(clips, this.discoverBaseUrl), failed: false };
    } catch {
      return { source: null, failed: true };
    }
  }

  private async fetchMetadataMp4(
    guidId: string,
    accountToken: string,
    clientId: string,
  ): Promise<TrailerFetchOutcome> {
    try {
      const url = new URL(`/library/metadata/${encodeURIComponent(guidId)}/extras`, this.metadataBaseUrl);
      const response = await fetchWithTimeout(
        this.fetchFn,
        url.toString(),
        {
          method: 'GET',
          headers: buildPlexHeaders(clientId, this.deviceName, accountToken),
        },
        { timeoutMs: TRAILER_FETCH_TIMEOUT_MS },
      );
      if (response.status === 404) return { source: null, failed: false };
      if (!response.ok) return { source: null, failed: true };
      const clips = parseExtrasContainer(await response.text());
      return { source: selectMetadataMp4Trailer(clips, this.metadataBaseUrl), failed: false };
    } catch {
      return { source: null, failed: true };
    }
  }
}
