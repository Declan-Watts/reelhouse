import { metadataToMediaItem, parseMetadataDto, type LibraryGenre } from './plexModels';
import type { FirstCharacter, GenreGroup, LibraryPage, LibraryQuery } from './reelhouseContracts';

function container(body: string): { offset?: number; totalSize?: number; Metadata?: unknown[]; Directory?: unknown[] } {
  const parsed: unknown = JSON.parse(body);
  if (!parsed || typeof parsed !== 'object' || !('MediaContainer' in parsed) ||
      !parsed.MediaContainer || typeof parsed.MediaContainer !== 'object') {
    throw new Error('Plex did not return a library container');
  }
  return parsed.MediaContainer;
}

function count(value: unknown): number | null {
  if (typeof value !== 'number' && (typeof value !== 'string' || !value.trim())) return null;
  const parsed = Number(value);
  return Number.isSafeInteger(parsed) && parsed >= 0 ? parsed : null;
}

export function parseLibraryPage(body: string, offset: number, limit: number, seenKeys: ReadonlySet<string>): LibraryPage {
  const data = container(body);
  const raw = Array.isArray(data.Metadata) ? data.Metadata : [];
  const acknowledged = count(data.offset) === offset || (offset === 0 && data.offset == null);
  if (!acknowledged) return { items: [], totalSize: null, nextOffset: null };

  const end = offset + raw.length;
  const declaredTotal = count(data.totalSize);
  const totalSize = declaredTotal !== null && declaredTotal >= end && raw.length <= limit ? declaredTotal : null;
  const keys = new Set(seenKeys);
  const items = raw.flatMap((row) => {
    const dto = parseMetadataDto(row);
    if (!dto?.ratingKey.trim() || keys.has(dto.ratingKey)) return [];
    keys.add(dto.ratingKey);
    return [metadataToMediaItem(dto)];
  });
  const canContinue = Number.isSafeInteger(end) && raw.length === limit && items.length > 0 &&
    (totalSize === null || end < totalSize);
  return { items, totalSize, nextOffset: canContinue ? end : null };
}

export function applyLibraryQuery(url: URL, query: LibraryQuery) {
  url.searchParams.set('sort', query.sort ?? 'titleSort');
  if (query.unwatched) url.searchParams.set('unwatched', '1');
  if (query.genreIds?.length) url.searchParams.set('genre', query.genreIds.join(','));
  if (query.actorId?.trim()) url.searchParams.set('actor', query.actorId);
}

export function parseFirstCharacters(body: string): FirstCharacter[] {
  const raw = container(body).Directory;
  if (!Array.isArray(raw)) return [];
  const items: FirstCharacter[] = [];
  let offset = 0;
  for (const value of raw) {
    if (!value || typeof value !== 'object') return [];
    const { title, size } = value as Record<string, unknown>;
    const n = count(size);
    if (typeof title !== 'string' || !title.trim() || n === null) return [];
    if (n > 0) items.push({ label: title, count: n, offset });
    offset += n;
  }
  return items;
}

const GENRE_SLUGS: Readonly<Record<string, string>> = {
  documentaries: 'documentary',
  'sci-fi': 'science-fiction',
  scifi: 'science-fiction',
  'sci-fi-and-fantasy': 'sci-fi-fantasy',
  'science-fiction-and-fantasy': 'sci-fi-fantasy',
  'action-and-adventure': 'action-adventure',
  kids: 'children',
  'children-s': 'children',
  'reality-tv': 'reality',
  'reality-show': 'reality',
};

const GENRE_LABELS: Readonly<Record<string, string>> = {
  documentary: 'Documentary',
  'science-fiction': 'Science Fiction',
  children: 'Children',
  reality: 'Reality',
};

export function mergeGenreGroups(genres: readonly LibraryGenre[]): GenreGroup[] {
  const groups = new Map<string, GenreGroup>();
  for (const genre of genres) {
    const normalized = genre.title.normalize('NFD').toLowerCase().replace(/\p{M}+/gu, '')
      .replaceAll('&', ' and ').trim().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '');
    const slug = GENRE_SLUGS[normalized] ?? normalized;
    if (!slug) continue;
    const group = groups.get(slug);
    if (!group) groups.set(slug, { label: GENRE_LABELS[slug] ?? genre.title.trim(), slug, tagIds: [genre.id] });
    else if (!group.tagIds.includes(genre.id)) group.tagIds.push(genre.id);
  }
  return [...groups.values()];
}
