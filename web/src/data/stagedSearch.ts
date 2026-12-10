import { emptyIndexView, enrichIndexedItem, type CatalogSession, type LibraryIndexView } from './catalogRepository';
import { applyMutationOverlay, type MutationQueue } from './mutationQueue';
import type { PlexDiscoverApi } from './plexDiscoverApi';
import { isItemInLibrary, itemDiscoverRatingKey, itemLibraryRatingKey, type MediaItem } from './plexModels';
import type { PlexServerApi } from './plexServerApi';
import type { SearchSource, StagedSearch, WatchlistSnapshot } from './reelhouseContracts';
import type { WatchlistStore } from './watchlistStore';

const LIMIT = 30;
export const MAX_EPISODE_SEARCH_HITS = 4;
const PENDING: SearchSource = { kind: 'pending' };

type Update =
  | { key: 'server' | 'catalog'; source: SearchSource }
  | { key: 'index'; index: LibraryIndexView }
  | { key: 'abort' };

export class StagedSearchCoordinator {
  private generation = 0;
  private active: AbortController | null = null;

  cancel(): void {
    this.active?.abort();
    this.active = null;
  }

  async *search(
    query: string,
    signal: AbortSignal | undefined,
    sessionProvider: () => Promise<CatalogSession>,
    serverApi: PlexServerApi,
    discoverApi: PlexDiscoverApi,
    indexFor: (session: CatalogSession) => Promise<LibraryIndexView>,
    watchlist: WatchlistStore,
    mutations: MutationQueue,
  ): AsyncGenerator<StagedSearch> {
    this.cancel();
    const generation = ++this.generation;
    const controller = new AbortController();
    const stop = () => controller.abort();
    this.active = controller;
    if (signal?.aborted) stop();
    else signal?.addEventListener('abort', stop, { once: true });
    try {
      if (controller.signal.aborted) return;
      const trimmed = query.trim();
      if (!trimmed) {
        const empty: SearchSource = { kind: 'loaded', items: [] };
        yield { generation, server: empty, catalog: empty };
        return;
      }
      yield { generation, server: PENDING, catalog: PENDING };
      const session = await sessionProvider().catch((error: unknown) => ({ error }));
      if (controller.signal.aborted) return;
      if ('error' in session) {
        const failed: SearchSource = { kind: 'failed', error: session.error };
        yield { generation, server: failed, catalog: failed };
        return;
      }

      const pending = new Map<Update['key'], Promise<Update>>([
        ['server', loadSource('server', trimmed, () => serverApi.searchLibrary(
          session.server, session.clientId, trimmed, LIMIT, controller.signal,
        ))],
        ['catalog', loadSource('catalog', trimmed, () => discoverApi.search(
          session.authToken, session.clientId, trimmed, LIMIT, controller.signal,
        ))],
        ['index', indexFor(session).then(
          (index): Update => ({ key: 'index', index }),
          (): Update => ({ key: 'index', index: emptyIndexView() }),
        )],
      ]);
      const aborted = new Promise<Update>((resolve) => {
        controller.signal.addEventListener('abort', () => resolve({ key: 'abort' }), { once: true });
      });
      let server: SearchSource = PENDING;
      let catalog: SearchSource = PENDING;
      let index = emptyIndexView();
      while (pending.size > 0) {
        const update = await Promise.race([...pending.values(), aborted]);
        if (controller.signal.aborted || update.key === 'abort') return;
        pending.delete(update.key);
        if (update.key === 'index') {
          index = update.index;
          if (catalog.kind !== 'loaded') continue;
        } else if (update.key === 'server') server = update.source;
        else catalog = update.source;

        const membership = watchlist.peek(session);
        const local = mapItems(server, (items) => applyMutationOverlay(
          items.map((item) => withMembership(item, membership)), mutations.getState(),
        ));
        const serverItems = local.kind === 'loaded' ? local.items : [];
        const catalogStage = local.kind === 'pending' && catalog.kind === 'loaded'
          ? PENDING
          : mapItems(catalog, (items) => excludeServerSearchMatches(
              items.map((item) => withMembership(enrichIndexedItem(item, index), membership)), serverItems,
            ).slice(0, LIMIT - serverItems.length));
        yield { generation, server: local, catalog: catalogStage };
      }
    } finally {
      signal?.removeEventListener('abort', stop);
      stop();
      if (this.active === controller) this.active = null;
    }
  }
}

function withMembership(item: MediaItem, membership: WatchlistSnapshot): MediaItem {
  const key = itemDiscoverRatingKey(item);
  if (!key) return item;
  return { ...item, onWatchlist: membership.items.some((saved) => itemDiscoverRatingKey(saved) === key) };
}

async function loadSource(
  key: 'server' | 'catalog', query: string, fetch: () => Promise<MediaItem[]>,
): Promise<Update> {
  try { return { key, source: { kind: 'loaded', items: rankSearchResults(query, await fetch()) } }; }
  catch (error) { return { key, source: { kind: 'failed', error } }; }
}

function mapItems(source: SearchSource, transform: (items: MediaItem[]) => MediaItem[]): SearchSource {
  return source.kind === 'loaded' ? { kind: 'loaded', items: transform(source.items) } : source;
}

const STOP_WORDS = new Set(['a', 'an', 'and', 'for', 'in', 'of', 'on', 'the', 'to']);

function words(text: string): string[] {
  return text.toLowerCase().normalize('NFD').replace(/\p{M}+/gu, '').match(/[\p{L}\p{N}]+/gu) ?? [];
}

function crossSourceIds(item: MediaItem): string[] {
  const keys: string[] = [];
  const discover = itemDiscoverRatingKey(item);
  const local = itemLibraryRatingKey(item);
  if (item.guid?.trim()) keys.push(`guid:${item.guid.trim()}`);
  if (discover) keys.push(`discover:${discover}`);
  if (local) keys.push(`local:${local}`);
  return keys;
}

export function excludeServerSearchMatches(catalog: readonly MediaItem[], server: readonly MediaItem[]): MediaItem[] {
  const localIds = new Set(server.flatMap(crossSourceIds));
  return catalog.filter((item) => !isItemInLibrary(item) && !crossSourceIds(item).some((key) => localIds.has(key)));
}

function searchIdentity(item: MediaItem): string[] {
  return [`${item.type}:${item.ratingKey}`, ...crossSourceIds(item)];
}

interface TitleMatch {
  readonly rank: number;
  readonly sigTier: number;
  readonly exactTokens: number;
  readonly prefixTokens: number;
}

function scoreTitle(
  titleWords: readonly string[],
  significant: readonly string[],
  needle: string,
  sigNeedle: string,
): TitleMatch | null {
  if (titleWords.length === 0) return null;
  const prefixTokens = significant.filter((prefix) => titleWords.some((word) => word.startsWith(prefix))).length;
  if (prefixTokens === 0) return null;
  const exactTokens = significant.filter((token) => titleWords.some((word) => word === token)).length;
  const padded = ` ${titleWords.join(' ')} `;
  const exactPhrase = padded.includes(needle);
  const sigPhrase = padded.includes(sigNeedle);
  const rank = exactPhrase
    ? 0
    : exactTokens === significant.length
      ? 1
      : prefixTokens === significant.length
        ? 2
        : 3;
  const sigTier = sigPhrase
    ? 0
    : exactTokens === significant.length
      ? 1
      : prefixTokens === significant.length
        ? 2
        : 3;
  return { rank, sigTier, exactTokens, prefixTokens };
}

function episodeBeatsShow(episode: TitleMatch, show: TitleMatch | null): boolean {
  if (show === null) return true;
  if (episode.sigTier !== show.sigTier) return episode.sigTier < show.sigTier;
  if (episode.prefixTokens !== show.prefixTokens) return episode.prefixTokens > show.prefixTokens;
  return episode.exactTokens > show.exactTokens;
}

function compareRanked(
  a: { readonly match: TitleMatch },
  b: { readonly match: TitleMatch },
): number {
  if (a.match.rank !== b.match.rank) return a.match.rank - b.match.rank;
  if (a.match.prefixTokens !== b.match.prefixTokens) return b.match.prefixTokens - a.match.prefixTokens;
  return b.match.exactTokens - a.match.exactTokens;
}

export function rankSearchResults(query: string, items: readonly MediaItem[]): MediaItem[] {
  const phrase = words(query);
  if (phrase.length === 0) return [];
  const filtered = phrase.filter((word) => !STOP_WORDS.has(word));
  const significant = filtered.length ? filtered : phrase;
  const needle = ` ${phrase.join(' ')} `;
  const sigNeedle = ` ${significant.join(' ')} `;

  const primary: Array<{ match: TitleMatch; item: MediaItem }> = [];
  const episodes: Array<{ match: TitleMatch; item: MediaItem }> = [];

  for (const item of items) {
    const lowerType = item.type.toLowerCase();
    const childItem = lowerType === 'episode' || lowerType === 'season';
    if (childItem) {
      const ownMatch = scoreTitle(words(item.title), significant, needle, sigNeedle);
      if (!ownMatch) continue;
      const showMatch = item.showTitle ? scoreTitle(words(item.showTitle), significant, needle, sigNeedle) : null;
      if (!episodeBeatsShow(ownMatch, showMatch)) continue;
      episodes.push({ match: ownMatch, item });
    } else {
      const titleWords = words(item.title);
      const effectiveWords = titleWords.length > 0 ? titleWords : words(item.showTitle ?? '');
      const match = scoreTitle(effectiveWords, significant, needle, sigNeedle);
      if (!match) continue;
      primary.push({ match, item });
    }
  }

  const seen = new Set<string>();
  const dedupe = (entries: Array<{ match: TitleMatch; item: MediaItem }>, limit: number): MediaItem[] =>
    entries
      .sort(compareRanked)
      .flatMap(({ item }) => {
        const keys = searchIdentity(item);
        if (keys.some((key) => seen.has(key))) return [];
        for (const key of keys) seen.add(key);
        return [item];
      })
      .slice(0, limit);

  const primaryResults = dedupe(primary, LIMIT);
  const episodeBudget = Math.min(MAX_EPISODE_SEARCH_HITS, Math.max(0, LIMIT - primaryResults.length));
  const episodeResults = episodeBudget > 0 ? dedupe(episodes, episodeBudget) : [];
  return [...primaryResults, ...episodeResults];
}
