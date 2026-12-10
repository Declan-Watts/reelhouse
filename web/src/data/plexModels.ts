import type { PlexChapter, PlexCredit, PlexImage, PlexMarker, ShowProgress, WatchState } from './reelhouseContracts';
import { detailPath, titlePath } from '../nav/routes';

export interface PlexPinResponse {
  id: number;
  code: string;
  expiresIn?: number | null;
  expiresAt?: string | null;
  authToken?: string | null;
}

export function isPinLinked(pin: PlexPinResponse): boolean {
  return typeof pin.authToken === 'string' && pin.authToken.trim().length > 0;
}

export function isPinExpired(pin: PlexPinResponse, nowMs: number = Date.now()): boolean {
  if (typeof pin.expiresIn === 'number' && pin.expiresIn <= 0) return true;
  if (pin.expiresAt) {
    const expMs = Date.parse(pin.expiresAt);
    if (!Number.isNaN(expMs) && nowMs >= expMs) return true;
  }
  return false;
}

export interface PlexConnectionDto {
  protocol: string;
  address: string;
  port: number;
  uri: string;
  local: boolean;
  relay: boolean;
  ipv6: boolean;
}

export interface PlexServer {
  id: string;
  name: string;
  accessToken: string;
  owned: boolean;
  connections: PlexConnectionDto[];
  sourceTitle?: string;
}

export type ConnectionKind = 'local' | 'remote' | 'relay';

export interface SelectedServer {
  id: string;
  name: string;
  baseUrl: string;
  accessToken: string;
  connectionKind?: ConnectionKind | null;
  resolvedAtMs?: number | null;
}

export interface PlexGenreDto {
  tag: string;
}

export interface PlexStreamDto {
  id?: number;
  streamType: number;
  codec?: string;
  selected: boolean;
  default: boolean;
  forced?: boolean;
  language?: string;
  languageCode?: string;
  title?: string;
  displayTitle?: string;
  extendedDisplayTitle?: string;
  key?: string;
  channels?: number;
  languageTag?: string;
  hearingImpaired?: boolean;
  profile?: string;
  bitrate?: number;
  colorTrc?: string;
  doviPresent?: boolean;
  width?: number;
  height?: number;
}

export interface PlexPartDto {
  id?: number;
  key: string;
  container?: string;
  streams: PlexStreamDto[];
  indexes?: string;
}

export interface PlexMediaDto {
  container?: string;
  videoCodec?: string;
  audioCodec?: string;
  videoResolution?: string;
  width?: number;
  height?: number;
  parts: PlexPartDto[];
  bitrate?: number;
  audioChannels?: number;
  audioProfile?: string;
}

export interface PlexMetadataDto {
  ratingKey: string;
  key: string;
  guid?: string;
  grandparentGuid?: string;
  parentGuid?: string;
  type: string;
  title: string;
  grandparentTitle?: string;
  parentRatingKey?: string;
  grandparentRatingKey?: string;
  parentTitle?: string;
  summary?: string;
  year?: number;
  contentRating?: string;
  thumb?: string;
  art?: string;
  parentThumb?: string;
  grandparentThumb?: string;
  grandparentArt?: string;
  duration?: number;
  viewOffset?: number;
  addedAt?: number;
  originallyAvailableAt?: string;
  index?: number;
  parentIndex?: number;
  viewCount?: number;
  leafCount?: number;
  viewedLeafCount?: number;
  genres: PlexGenreDto[];
  media: PlexMediaDto[];
  onDeckEpisode?: PlexMetadataDto | null;
  childCount?: number;
  clearLogoPath?: string;
  rating?: number;
  audienceRating?: number;
  ratingImage?: string;
  audienceRatingImage?: string;
  tagline?: string;
  studio?: string;
  watchlistedAt?: number;
  roles?: PlexCredit[];
  directors?: PlexCredit[];
  writers?: PlexCredit[];
  images?: PlexImage[];
  markers?: PlexMarker[];
  chapters?: PlexChapter[];
}

export interface PlexHubDto {
  title?: string;
  hubIdentifier?: string;
  type?: string;
  key?: string;
  style?: string;
  placeholder: boolean;
  metadata: PlexMetadataDto[];
}

export interface PlexDirectoryDto {
  key: string;
  title: string;
  type?: string;
  fastKey?: string;
  hidden: number;
}

export interface PlexUserStateDto {
  ratingKey: string;
  type?: string;
  viewCount: number;
  viewOffset: number;
  watchlistedAt?: number;
}

export function isMetadataShow(dto: PlexMetadataDto): boolean {
  return dto.type === 'show';
}

export function isMetadataEpisode(dto: PlexMetadataDto): boolean {
  return dto.type === 'episode';
}

export function isMetadataWatched(dto: PlexMetadataDto): boolean {
  if (isMetadataShow(dto)) {
    const total = dto.leafCount ?? 0;
    return total > 0 && (dto.viewedLeafCount ?? 0) >= total;
  }
  return (dto.viewCount ?? 0) > 0;
}

export type MediaAvailability =
  | { readonly kind: 'inLibrary'; readonly ratingKey: string }
  | { readonly kind: 'notInLibrary' }
  | { readonly kind: 'unknown' };

export const UNKNOWN_AVAILABILITY: MediaAvailability = { kind: 'unknown' };

export const NOT_IN_LIBRARY: MediaAvailability = { kind: 'notInLibrary' };

export function inLibrary(ratingKey: string): MediaAvailability {
  return { kind: 'inLibrary', ratingKey };
}

export interface LibrarySection {
  id: string;
  title: string;
  type: string;
  changeStamp?: string | null;
}

export function isVideoLibrarySection(section: LibrarySection): boolean {
  const lower = section.type.toLowerCase();
  return lower === 'movie' || lower === 'show';
}

export interface LibraryGenre {
  id: string;
  title: string;
}

export interface LibraryIndexEntry {
  ratingKey: string;
  addedAt: number | null;
}

export function extractDiscoverRatingKey(guid?: string | null): string | null {
  const value = guid?.trim();
  if (!value) return null;
  if (!value.toLowerCase().startsWith('plex://')) return null;
  const tail = value.slice(value.lastIndexOf('/') + 1);
  return tail.length > 0 ? tail : null;
}

export interface MediaItem {
  ratingKey: string;
  type: string;
  title: string;
  showTitle: string | null;
  summary: string;
  year: number | null;
  contentRating: string | null;
  seasonNumber: number | null;
  episodeNumber: number | null;
  durationMs: number;
  viewOffsetMs: number;
  artPath: string | null;
  landscapePath: string | null;
  posterPath: string | null;
  grandparentRatingKey: string | null;
  guid: string | null;
  availability: MediaAvailability;
  onWatchlist: boolean;
  grandparentGuid: string | null;
  genres: string[];
  libraryAddedAt: number | null;
  originallyAvailableAt: string | null;
  parentRatingKey?: string;
  viewCount?: number;
  leafCount?: number;
  viewedLeafCount?: number;
  childCount?: number;
  clearLogoPath?: string;
  rating?: number;
  audienceRating?: number;
  ratingImage?: string;
  audienceRatingImage?: string;
  tagline?: string;
  studio?: string;
  watchlistedAt?: number;
}

export function isItemInLibrary(item: MediaItem): boolean {
  return item.availability.kind === 'inLibrary';
}

export function itemLibraryRatingKey(item: MediaItem): string | null {
  return item.availability.kind === 'inLibrary' ? item.availability.ratingKey : null;
}

export function itemDiscoverRatingKey(item: MediaItem): string | null {
  const fromGuid = extractDiscoverRatingKey(item.guid);
  if (fromGuid) return fromGuid;
  if (item.availability.kind !== 'inLibrary' && item.ratingKey.trim().length > 0) {
    return item.ratingKey;
  }
  return null;
}

export function isItemEpisode(item: MediaItem): boolean {
  return item.type.toLowerCase() === 'episode';
}

export function isItemSeason(item: MediaItem): boolean {
  return item.type.toLowerCase() === 'season';
}

export function itemDetailRatingKey(item: MediaItem): string {
  if (isItemSeason(item) && item.parentRatingKey?.trim()) return item.parentRatingKey;
  if ((isItemEpisode(item) || isItemSeason(item)) && item.grandparentRatingKey && item.grandparentRatingKey.trim().length > 0) {
    return item.grandparentRatingKey;
  }
  return itemLibraryRatingKey(item) ?? item.ratingKey;
}

export function itemPrimaryTitle(item: MediaItem): string {
  if ((isItemEpisode(item) || isItemSeason(item)) && item.showTitle && item.showTitle.trim().length > 0) {
    return item.showTitle;
  }
  return item.title;
}

export function itemEpisodeCode(item: MediaItem): string | null {
  if (!isItemEpisode(item)) return null;
  if (item.seasonNumber != null && item.episodeNumber != null) {
    return `S${item.seasonNumber} · E${item.episodeNumber}`;
  }
  if (item.episodeNumber != null) {
    return `E${item.episodeNumber}`;
  }
  return null;
}

export function itemEpisodeSubtitle(item: MediaItem): string | null {
  if (!isItemEpisode(item)) return null;
  const parts: string[] = [];
  const code = itemEpisodeCode(item);
  if (code) parts.push(code);
  if (item.title.trim().length > 0 && item.title !== item.showTitle) {
    parts.push(item.title);
  }
  return parts.length > 0 ? parts.join(' · ') : null;
}

export function isItemPartiallyWatched(item: MediaItem): boolean {
  return item.durationMs > 0 && item.viewOffsetMs > 0 && item.viewOffsetMs < item.durationMs;
}

export function itemProgressFraction(item: MediaItem): number {
  if (item.durationMs > 0 && item.viewOffsetMs > 0) {
    return Math.min(1, Math.max(0, item.viewOffsetMs / item.durationMs));
  }
  return 0;
}

export function itemRemainingMinutes(item: MediaItem): number | null {
  if (!isItemPartiallyWatched(item)) return null;
  const remainingMs = Math.max(0, item.durationMs - item.viewOffsetMs);
  return Math.max(1, Math.floor((remainingMs + 30_000) / 60_000));
}

export function formatMinutes(minutes: number): string {
  return minutes < 60 ? `${minutes} min` : `${Math.floor(minutes / 60)}h ${minutes % 60}m`;
}

export function itemRemainingLabel(item: MediaItem): string | null {
  const mins = itemRemainingMinutes(item);
  return mins != null ? `${formatMinutes(mins)} left` : null;
}

export function itemOpenRoute(item: MediaItem): string {
  const discoverKey = itemDiscoverRatingKey(item);
  if (!isItemInLibrary(item) && discoverKey) {
    return titlePath(discoverKey);
  }
  const key = itemDetailRatingKey(item);
  const itemKey = itemLibraryRatingKey(item) ?? item.ratingKey;
  return detailPath({
    key,
    seasonKey: isItemSeason(item) && key !== itemKey ? itemKey : undefined,
    episodeKey: isItemEpisode(item) ? itemKey : undefined,
  });
}

export type CardStyle = 'LANDSCAPE_16_9' | 'POSTER_2_3';

export interface MediaRow {
  id: string;
  title: string;
  cardStyle: CardStyle;
  items: MediaItem[];
}

// --- JSON Parsing Helpers (safe, no `any`) ---

type JsonRecord = Record<string, unknown>;

function asRecord(value: unknown): JsonRecord | null {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
    ? (value as JsonRecord)
    : null;
}

function asArray(value: unknown): unknown[] {
  return Array.isArray(value) ? value : [];
}

function asString(value: unknown, fallback = ''): string {
  if (typeof value === 'string') return value;
  if (typeof value === 'number') return String(value);
  return fallback;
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

function asBoolean(value: unknown, fallback = false): boolean {
  if (typeof value === 'boolean') return value;
  if (typeof value === 'number') return value !== 0;
  if (typeof value === 'string') return value === 'true' || value === '1';
  return fallback;
}

function nonBlank(value?: string | null): string | null {
  if (!value) return null;
  const trimmed = value.trim();
  return trimmed.length > 0 ? trimmed : null;
}

function parseJsonSafe(json: string): unknown {
  if (!json || json.trim().length === 0) return null;
  return JSON.parse(json) as unknown;
}

export function parsePinResponse(json: string): PlexPinResponse {
  const obj = asRecord(parseJsonSafe(json));
  if (!obj) throw new Error('Invalid Plex PIN response');
  const id = asOptionalNumber(obj.id);
  const code = asString(obj.code);
  if (id === undefined || code.length === 0) {
    throw new Error('Missing id or code in Plex PIN response');
  }
  return {
    id,
    code,
    expiresIn: asOptionalNumber(obj.expiresIn) ?? null,
    expiresAt: asOptionalString(obj.expiresAt) ?? null,
    authToken: asOptionalString(obj.authToken) ?? null,
  };
}

function parseConnectionDto(raw: unknown): PlexConnectionDto | null {
  const obj = asRecord(raw);
  if (!obj) return null;
  return {
    protocol: asString(obj.protocol, 'http'),
    address: asString(obj.address),
    port: asOptionalNumber(obj.port) ?? 32400,
    uri: asString(obj.uri),
    local: asBoolean(obj.local),
    relay: asBoolean(obj.relay),
    ipv6: asBoolean(obj.IPv6 ?? obj.ipv6),
  };
}

export function parseServerResources(json: string, fallbackToken = ''): PlexServer[] {
  const list = asArray(parseJsonSafe(json));
  const servers: PlexServer[] = [];
  for (const raw of list) {
    const obj = asRecord(raw);
    if (!obj) continue;
    const provides = asString(obj.provides);
    const providesServer = provides
      .split(',')
      .some((part) => part.trim().toLowerCase() === 'server');
    if (!providesServer) continue;

    const token = nonBlank(asOptionalString(obj.accessToken)) ?? nonBlank(fallbackToken);
    if (!token) continue;

    const connections = asArray(obj.connections)
      .map(parseConnectionDto)
      .filter((c): c is PlexConnectionDto => c !== null && c.uri.trim().length > 0);
    if (connections.length === 0) continue;

    const clientId = asString(obj.clientIdentifier);
    const name = asString(obj.name);
    servers.push({
      id: clientId.trim().length > 0 ? clientId : name,
      name: name.trim().length > 0 ? name : 'Plex Server',
      accessToken: token,
      owned: asBoolean(obj.owned),
      connections,
      sourceTitle: nonBlank(asOptionalString(obj.sourceTitle)) ?? undefined,
    });
  }
  return servers;
}

function parseStreamDto(raw: unknown): PlexStreamDto | null {
  const obj = asRecord(raw);
  if (!obj) return null;
  return {
    id: asOptionalNumber(obj.id),
    streamType: asOptionalNumber(obj.streamType) ?? 0,
    codec: asOptionalString(obj.codec),
    selected: asBoolean(obj.selected),
    default: asBoolean(obj.default),
    forced: asBoolean(obj.forced),
    language: asOptionalString(obj.language),
    languageCode: asOptionalString(obj.languageCode),
    title: asOptionalString(obj.title),
    displayTitle: asOptionalString(obj.displayTitle),
    extendedDisplayTitle: asOptionalString(obj.extendedDisplayTitle),
    key: asOptionalString(obj.key),
    channels: asOptionalNumber(obj.channels),
    languageTag: asOptionalString(obj.languageTag),
    hearingImpaired: asBoolean(obj.hearingImpaired),
    profile: asOptionalString(obj.profile),
    bitrate: asOptionalNumber(obj.bitrate),
    colorTrc: asOptionalString(obj.colorTrc),
    doviPresent: asBoolean(obj.DOVIPresent),
    width: asOptionalNumber(obj.width),
    height: asOptionalNumber(obj.height),
  };
}

function parsePartDto(raw: unknown): PlexPartDto | null {
  const obj = asRecord(raw);
  if (!obj) return null;
  return {
    id: asOptionalNumber(obj.id),
    key: asString(obj.key),
    container: asOptionalString(obj.container),
    indexes: asOptionalString(obj.indexes),
    streams: asArray(obj.Stream).map(parseStreamDto).filter((s): s is PlexStreamDto => s !== null),
  };
}

function parseMediaDto(raw: unknown): PlexMediaDto | null {
  const obj = asRecord(raw);
  if (!obj) return null;
  return {
    container: asOptionalString(obj.container),
    videoCodec: asOptionalString(obj.videoCodec),
    audioCodec: asOptionalString(obj.audioCodec),
    videoResolution: asOptionalString(obj.videoResolution),
    width: asOptionalNumber(obj.width),
    height: asOptionalNumber(obj.height),
    bitrate: asOptionalNumber(obj.bitrate),
    audioChannels: asOptionalNumber(obj.audioChannels),
    audioProfile: asOptionalString(obj.audioProfile),
    parts: asArray(obj.Part).map(parsePartDto).filter((p): p is PlexPartDto => p !== null),
  };
}

function parseOnDeckEpisode(raw: unknown): PlexMetadataDto | null {
  const obj = asRecord(raw);
  if (!obj) return null;
  const meta = obj.Metadata;
  const candidate = Array.isArray(meta) ? meta[0] : meta;
  const dto = parseMetadataDto(candidate);
  return dto && dto.ratingKey.trim().length > 0 ? dto : null;
}

function wireRecords(raw: unknown): JsonRecord[] {
  return asArray(raw).map(asRecord).filter((obj): obj is JsonRecord => obj !== null);
}

function parseCredits(raw: unknown): PlexCredit[] {
  return wireRecords(raw).map((obj) => ({
    id: asOptionalString(obj.id),
    tag: asString(obj.tag),
    role: asOptionalString(obj.role),
    thumb: asOptionalString(obj.thumb),
  }));
}

function parseTimeRanges(raw: unknown) {
  return wireRecords(raw).flatMap((obj) => {
    const startTimeOffset = asOptionalNumber(obj.startTimeOffset);
    const endTimeOffset = asOptionalNumber(obj.endTimeOffset);
    if (startTimeOffset === undefined || endTimeOffset === undefined) return [];
    return [{ obj, startTimeOffset, endTimeOffset }];
  });
}

export function parseMetadataDto(raw: unknown): PlexMetadataDto | null {
  const obj = asRecord(raw);
  if (!obj) return null;
  const genres: PlexGenreDto[] = asArray(obj.Genre)
    .map((g) => {
      const gr = asRecord(g);
      return gr ? { tag: asString(gr.tag) } : null;
    })
    .filter((g): g is PlexGenreDto => g !== null);

  const media: PlexMediaDto[] = asArray(obj.Media)
    .map(parseMediaDto)
    .filter((m): m is PlexMediaDto => m !== null);

  const images = wireRecords(obj.Image).map((image) => ({
    type: asString(image.type),
    url: nonBlank(asOptionalString(image.url)) ?? undefined,
  }));
  const onDeckEpisode = obj.OnDeck !== undefined ? parseOnDeckEpisode(obj.OnDeck) : undefined;

  return {
    ratingKey: asString(obj.ratingKey),
    key: asString(obj.key),
    guid: asOptionalString(obj.guid),
    grandparentGuid: asOptionalString(obj.grandparentGuid),
    parentGuid: asOptionalString(obj.parentGuid),
    type: asString(obj.type),
    title: asString(obj.title),
    grandparentTitle: asOptionalString(obj.grandparentTitle),
    parentRatingKey: asOptionalString(obj.parentRatingKey),
    grandparentRatingKey: asOptionalString(obj.grandparentRatingKey),
    parentTitle: asOptionalString(obj.parentTitle),
    summary: asOptionalString(obj.summary),
    year: asOptionalNumber(obj.year),
    contentRating: asOptionalString(obj.contentRating),
    thumb: asOptionalString(obj.thumb),
    art: asOptionalString(obj.art),
    parentThumb: asOptionalString(obj.parentThumb),
    grandparentThumb: asOptionalString(obj.grandparentThumb),
    grandparentArt: asOptionalString(obj.grandparentArt),
    duration: asOptionalNumber(obj.duration),
    viewOffset: asOptionalNumber(obj.viewOffset),
    addedAt: asOptionalNumber(obj.addedAt),
    originallyAvailableAt: asOptionalString(obj.originallyAvailableAt),
    index: asOptionalNumber(obj.index),
    parentIndex: asOptionalNumber(obj.parentIndex),
    viewCount: asOptionalNumber(obj.viewCount),
    leafCount: asOptionalNumber(obj.leafCount),
    viewedLeafCount: asOptionalNumber(obj.viewedLeafCount),
    childCount: asOptionalNumber(obj.childCount),
    clearLogoPath: images.find((i) => i.type === 'clearLogo' && i.url)?.url,
    rating: asOptionalNumber(obj.rating),
    audienceRating: asOptionalNumber(obj.audienceRating),
    ratingImage: asOptionalString(obj.ratingImage),
    audienceRatingImage: asOptionalString(obj.audienceRatingImage),
    tagline: asOptionalString(obj.tagline),
    studio: asOptionalString(obj.studio),
    watchlistedAt: asOptionalNumber(obj.watchlistedAt) ?? asOptionalNumber(asRecord(obj.UserState)?.watchlistedAt),
    roles: parseCredits(obj.Role),
    directors: parseCredits(obj.Director),
    writers: parseCredits(obj.Writer),
    images,
    markers: parseTimeRanges(obj.Marker).map(({ obj: marker, ...range }) => ({
      ...range, type: asString(marker.type), final: asBoolean(marker.final),
    })),
    chapters: parseTimeRanges(obj.Chapter).map(({ obj: chapter, ...range }) => ({
      ...range, id: asOptionalNumber(chapter.id), tag: asOptionalString(chapter.tag), thumb: asOptionalString(chapter.thumb),
    })),
    genres,
    media,
    ...(onDeckEpisode !== undefined ? { onDeckEpisode } : {}),
  };
}

export function parseHubDto(raw: unknown): PlexHubDto | null {
  const obj = asRecord(raw);
  if (!obj) return null;
  return {
    title: asOptionalString(obj.title),
    hubIdentifier: asOptionalString(obj.hubIdentifier),
    type: asOptionalString(obj.type),
    key: asOptionalString(obj.key),
    style: asOptionalString(obj.style),
    placeholder: asBoolean(obj.placeholder),
    metadata: asArray(obj.Metadata)
      .map(parseMetadataDto)
      .filter((m): m is PlexMetadataDto => m !== null),
  };
}

function getMediaContainer(json: string): JsonRecord | null {
  const root = asRecord(parseJsonSafe(json));
  return root ? asRecord(root.MediaContainer) : null;
}

export function parseMetadataContainer(json: string): PlexMetadataDto[] {
  const container = getMediaContainer(json);
  if (!container) return [];
  const direct = asArray(container.Metadata)
    .map(parseMetadataDto)
    .filter((m): m is PlexMetadataDto => m !== null);
  const rawItems =
    direct.length > 0
      ? direct
      : asArray(container.Hub)
          .map(parseHubDto)
          .filter((h): h is PlexHubDto => h !== null)
          .flatMap((h) => h.metadata);
  return rawItems.filter((m) => m.ratingKey.trim().length > 0);
}

export function metadataToMediaItem(
  dto: PlexMetadataDto,
  availability: MediaAvailability = inLibrary(dto.ratingKey),
  onWatchlist = false,
): MediaItem {
  const isEp = dto.type.toLowerCase() === 'episode';
  const isSeason = dto.type.toLowerCase() === 'season';
  const artCandidate = nonBlank(dto.art) ?? nonBlank(dto.grandparentArt) ?? nonBlank(dto.thumb);
  const landscapeCandidate = isEp
    ? nonBlank(dto.thumb) ?? nonBlank(dto.art) ?? nonBlank(dto.grandparentArt)
    : nonBlank(dto.art) ?? nonBlank(dto.grandparentArt) ?? nonBlank(dto.thumb);
  const posterCandidate = isEp
    ? nonBlank(dto.grandparentThumb) ?? nonBlank(dto.parentThumb) ?? nonBlank(dto.thumb)
    : nonBlank(dto.thumb) ?? nonBlank(dto.parentThumb) ?? nonBlank(dto.grandparentThumb);

  return {
    ratingKey: dto.ratingKey,
    type: dto.type,
    title: dto.title,
    showTitle: nonBlank(isSeason ? dto.parentTitle : dto.grandparentTitle),
    summary: (dto.summary ?? '').trim(),
    year: dto.year ?? null,
    contentRating: nonBlank(dto.contentRating),
    seasonNumber: dto.parentIndex ?? null,
    episodeNumber: dto.index ?? null,
    durationMs: Math.max(0, dto.duration ?? 0),
    viewOffsetMs: Math.max(0, dto.viewOffset ?? 0),
    artPath: artCandidate,
    landscapePath: landscapeCandidate,
    posterPath: posterCandidate,
    grandparentRatingKey: (isSeason ? dto.parentRatingKey : dto.grandparentRatingKey) ?? null,
    guid: nonBlank(dto.guid),
    availability,
    onWatchlist,
    grandparentGuid: nonBlank(isSeason ? (dto.parentGuid ?? dto.grandparentGuid) : dto.grandparentGuid),
    genres: dto.genres.map((g) => g.tag.trim()).filter((t) => t.length > 0),
    libraryAddedAt: availability.kind === 'inLibrary' ? (dto.addedAt ?? null) : null,
    originallyAvailableAt: nonBlank(dto.originallyAvailableAt),
    parentRatingKey: dto.parentRatingKey,
    viewCount: dto.viewCount,
    leafCount: dto.leafCount,
    viewedLeafCount: dto.viewedLeafCount,
    childCount: dto.childCount,
    clearLogoPath: dto.clearLogoPath,
    rating: dto.rating,
    audienceRating: dto.audienceRating,
    ratingImage: dto.ratingImage,
    audienceRatingImage: dto.audienceRatingImage,
    tagline: dto.tagline,
    studio: dto.studio,
    watchlistedAt: dto.watchlistedAt,
  };
}

export function parseMediaContainer(json: string): MediaItem[] {
  return parseMetadataContainer(json)
    .filter((dto) => dto.title.trim().length > 0 || nonBlank(dto.grandparentTitle) !== null)
    .map((dto) => metadataToMediaItem(dto));
}

export function parseLibrarySections(json: string): LibrarySection[] {
  const container = getMediaContainer(json);
  if (!container) throw new Error('Plex did not return library sections');
  const result: LibrarySection[] = [];
  for (const raw of asArray(container.Directory)) {
    const obj = asRecord(raw);
    if (!obj) continue;
    const key = asString(obj.key);
    const title = asString(obj.title);
    const hidden = asOptionalNumber(obj.hidden) ?? 0;
    if (key.trim().length > 0 && title.trim().length > 0 && hidden === 0) {
      const hasStamp =
        obj.contentChangedAt !== undefined ||
        obj.updatedAt !== undefined ||
        obj.scannedAt !== undefined;
      const changeStamp = hasStamp
        ? `${asString(obj.contentChangedAt)}:${asString(obj.updatedAt)}:${asString(obj.scannedAt)}`
        : null;
      result.push({ id: key, title, type: asString(obj.type), changeStamp });
    }
  }
  return result;
}

export function parseLibraryGenres(json: string): LibraryGenre[] {
  const container = getMediaContainer(json);
  if (!container) return [];
  const result: LibraryGenre[] = [];
  for (const raw of asArray(container.Directory)) {
    const obj = asRecord(raw);
    if (!obj) continue;
    const key = asString(obj.key);
    const title = asString(obj.title);
    if (key.trim().length > 0 && title.trim().length > 0) {
      result.push({ id: key, title });
    }
  }
  return result;
}

const LIBRARY_VIDEO_TYPES = new Set(['movie', 'show', 'episode']);

export function parseLibrarySearchHubs(json: string): MediaItem[] {
  const container = getMediaContainer(json);
  if (!container) return [];
  return asArray(container.Hub)
    .map(parseHubDto)
    .filter((hub): hub is PlexHubDto => {
      if (!hub) return false;
      const hubType = hub.type?.toLowerCase();
      return hubType === undefined || LIBRARY_VIDEO_TYPES.has(hubType);
    })
    .flatMap((hub) => hub.metadata)
    .filter(
      (dto) =>
        dto.ratingKey.trim().length > 0 &&
        LIBRARY_VIDEO_TYPES.has(dto.type.toLowerCase()) &&
        (dto.title.trim().length > 0 || nonBlank(dto.grandparentTitle) !== null),
    )
    .map((dto) => metadataToMediaItem(dto));
}

export interface SectionIndex { entries: Map<string, LibraryIndexEntry>; complete: boolean }

export function parseLibraryGuidIndex(json: string): Map<string, LibraryIndexEntry> {
  return parseSectionIndex(json).entries;
}

export function parseSectionIndex(json: string): SectionIndex {
  const container = getMediaContainer(json);
  const entries = new Map<string, LibraryIndexEntry>();
  if (!container) return { entries, complete: false };
  const rows = asArray(container.Metadata);
  let keysPresent = true;
  for (const raw of rows) {
    const obj = asRecord(raw);
    const guid = nonBlank(asOptionalString(obj?.guid));
    const key = nonBlank(asOptionalString(obj?.ratingKey));
    if (!guid || !key) {
      keysPresent = false;
      continue;
    }
    entries.set(guid, { ratingKey: key, addedAt: asOptionalNumber(obj?.addedAt) ?? null });
  }
  const count = rows.length;
  const size = asOptionalNumber(container.size);
  const total = asOptionalNumber(container.totalSize);
  const offset = asOptionalNumber(container.offset);
  const complete = (offset ?? 0) === 0 && (size === undefined || size === count) &&
    (total === undefined ? size === count : total === count) && keysPresent;
  return { entries, complete };
}

const TMDB_ORIGINAL_PREFIX = '/t/p/original/';

function tmdbSizeToken(width: number): string | null {
  if (width <= 342) return 'w342';
  if (width <= 500) return 'w500';
  if (width <= 780) return 'w780';
  if (width <= 1280) return 'w1280';
  return null;
}

function plexImageSizeToken(width: number): string | null {
  if (width <= 360) return 'medium-360';
  if (width <= 480) return 'large-480';
  if (width <= 720) return 'large-720';
  if (width <= 1280) return 'large-1280';
  return null;
}

function resizeAbsolutePhotoUrl(rawUrl: string, width: number): string {
  const targetWidth = Math.round(width);
  if (!Number.isFinite(targetWidth) || targetWidth <= 0) return rawUrl;
  let parsed: URL;
  try {
    parsed = new URL(rawUrl);
  } catch {
    return rawUrl;
  }
  if (parsed.username || parsed.password) return rawUrl;
  for (const key of parsed.searchParams.keys()) {
    if (key.toLowerCase() === 'x-plex-token') return rawUrl;
  }
  const host = parsed.hostname.toLowerCase();
  if (host === 'image.tmdb.org') {
    const token = tmdbSizeToken(targetWidth);
    if (!token || !parsed.pathname.startsWith(TMDB_ORIGINAL_PREFIX)) return rawUrl;
    parsed.pathname = `/t/p/${token}/${parsed.pathname.slice(TMDB_ORIGINAL_PREFIX.length)}`;
    return parsed.toString();
  }
  if (host === 'metadata-static.plex.tv') {
    const token = plexImageSizeToken(targetWidth);
    if (!token) return rawUrl;
    return `https://images.plex.tv/photo?size=${token}&scale=1&url=${encodeURIComponent(rawUrl)}`;
  }
  return rawUrl;
}

export function buildTranscodePhotoUrl(
  serverBaseUrl: string,
  imagePath: string | null | undefined,
  accessToken: string,
  width: number,
  height: number,
): string | null {
  if (!imagePath || imagePath.trim().length === 0) return null;
  const trimmedPath = imagePath.trim();
  const lower = trimmedPath.toLowerCase();
  if (lower.startsWith('http://') || lower.startsWith('https://')) {
    return resizeAbsolutePhotoUrl(trimmedPath, width);
  }
  if (!serverBaseUrl || serverBaseUrl.trim().length === 0) return null;
  const base = serverBaseUrl.replace(/\/+$/, '');
  const normalizedPath = trimmedPath.startsWith('/') ? trimmedPath : `/${trimmedPath}`;
  const encodedPath = encodeURIComponent(normalizedPath);
  const encodedToken = encodeURIComponent(accessToken);
  return `${base}/photo/:/transcode?width=${Math.round(width)}&height=${Math.round(height)}&minSize=1&upscale=1&url=${encodedPath}&X-Plex-Token=${encodedToken}`;
}

export function metadataShowProgress(dto: Pick<PlexMetadataDto, 'type' | 'viewedLeafCount' | 'leafCount'>): ShowProgress | null {
  const { type, viewedLeafCount, leafCount } = dto;
  if ((type !== 'show' && type !== 'season') || !leafCount || leafCount < 0) return null;
  return { viewed: Math.max(0, Math.min(viewedLeafCount ?? 0, leafCount)), total: leafCount };
}

export function itemShowProgress(item: MediaItem): ShowProgress | null {
  return metadataShowProgress(item);
}

function deriveWatchState(offset?: number, duration?: number, count?: number, progress?: ShowProgress | null): WatchState {
  if (offset && offset > 0) return { kind: 'inProgress', offset, duration: duration && duration > 0 ? duration : null };
  if (progress ? progress.viewed === progress.total : (count ?? 0) > 0) return { kind: 'watched' };
  return { kind: 'unwatched' };
}

export function metadataWatchState(dto: PlexMetadataDto): WatchState {
  return deriveWatchState(dto.viewOffset, dto.duration, dto.viewCount, metadataShowProgress(dto));
}

export function itemWatchState(item: MediaItem): WatchState {
  return deriveWatchState(item.viewOffsetMs, item.durationMs, item.viewCount, itemShowProgress(item));
}
