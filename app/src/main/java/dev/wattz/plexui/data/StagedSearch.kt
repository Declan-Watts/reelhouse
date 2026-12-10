package dev.wattz.plexui.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.text.Normalizer
import java.util.Locale

private const val SEARCH_LIMIT = 30
internal const val MAX_EPISODE_SEARCH_HITS = 4

internal class StagedSearchCoordinator {
    private val lock = Any()
    private var generation = 0L
    private var active: Job? = null

    fun cancel() = synchronized(lock) {
        active?.cancel()
        active = null
    }

    fun search(
        query: String,
        sessionProvider: suspend () -> CatalogSession,
        serverApi: PlexServerApi,
        discoverApi: PlexDiscoverApi,
        indexFor: suspend (CatalogSession, Boolean) -> LibraryIndexView,
        watchlist: WatchlistStore,
        mutations: MutationQueue,
    ): Flow<StagedSearch> = channelFlow {
        val job = coroutineContext.job
        val request = synchronized(lock) {
            active?.cancel()
            active = job
            ++generation
        }
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            val empty = SearchSource.Loaded(emptyList())
            send(StagedSearch(request, empty, empty))
            return@channelFlow
        }
        send(StagedSearch(request, SearchSource.Pending, SearchSource.Pending))
        val session = catalogResult { sessionProvider() }.getOrElse {
            val failed = SearchSource.Failed(it)
            send(StagedSearch(request, failed, failed))
            return@channelFlow
        }
        val results = StagedResults(this, request, session, watchlist, mutations)
        launch {
            val source = fetchSearchSource(trimmed) { serverApi.searchLibrary(session.server, session.clientId, trimmed, SEARCH_LIMIT) }
            results.update { server = source }
        }
        launch {
            val source = fetchSearchSource(trimmed) { discoverApi.search(session.authToken, session.clientId, trimmed, SEARCH_LIMIT) }
            results.update { catalog = source }
        }
        launch {
            val checked = catalogResult { indexFor(session, false) }.getOrDefault(LibraryIndexView())
            results.update { index = checked }
        }
    }.buffer(0).flowOn(Dispatchers.Default)
}

private class StagedResults(
    private val output: ProducerScope<StagedSearch>,
    private val generation: Long,
    private val session: CatalogSession,
    private val watchlist: WatchlistStore,
    private val mutations: MutationQueue,
) {
    private val lock = Mutex()
    var server: SearchSource = SearchSource.Pending
    var catalog: SearchSource = SearchSource.Pending
    var index = LibraryIndexView()
    private var last = StagedSearch(generation, server, catalog)

    suspend fun update(set: StagedResults.() -> Unit) = lock.withLock {
        set()
        val membership = watchlist.peek(session)
        val local = server.mapItems { items ->
            applyMutationOverlay(items.map { it.withMembership(membership) }, mutations.state.value)
        }
        val serverItems = (local as? SearchSource.Loaded)?.items.orEmpty()
        val catalogSource = if (local is SearchSource.Pending && catalog is SearchSource.Loaded) {
            SearchSource.Pending
        } else {
            catalog.mapItems { items ->
                excludeServerSearchMatches(items.map { index.enrich(it).withMembership(membership) }, serverItems)
                    .take((SEARCH_LIMIT - serverItems.size).coerceAtLeast(0))
            }
        }
        val next = StagedSearch(generation, local, catalogSource)
        if (next != last) {
            output.send(next)
            last = next
        }
    }
}

private fun MediaItem.withMembership(snapshot: WatchlistSnapshot): MediaItem {
    val key = discoverRatingKey ?: return this
    return copy(onWatchlist = snapshot.membership(key) == Membership.Member)
}

private fun SearchSource.mapItems(transform: (List<MediaItem>) -> List<MediaItem>): SearchSource =
    if (this is SearchSource.Loaded) SearchSource.Loaded(transform(items)) else this

private suspend fun fetchSearchSource(query: String, fetch: suspend () -> List<MediaItem>): SearchSource =
    try {
        SearchSource.Loaded(rankSearchResults(query, fetch()))
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        SearchSource.Failed(error)
    }

private data class TitleMatch(
    val rank: Int,
    val sigTier: Int,
    val exactTokens: Int,
    val prefixTokens: Int,
)

private fun scoreTitle(
    titleWords: List<String>,
    significant: List<String>,
    needle: String,
    sigNeedle: String,
): TitleMatch? {
    if (titleWords.isEmpty()) return null
    val prefixTokens = significant.count { prefix -> titleWords.any { it.startsWith(prefix) } }
    if (prefixTokens == 0) return null
    val exactTokens = significant.count { token -> titleWords.any { it == token } }
    val padded = " ${titleWords.joinToString(" ")} "
    val exactPhrase = padded.contains(" $needle ")
    val sigPhrase = padded.contains(" $sigNeedle ")
    val rank = when {
        exactPhrase -> 0
        exactTokens == significant.size -> 1
        prefixTokens == significant.size -> 2
        else -> 3
    }
    val sigTier = when {
        sigPhrase -> 0
        exactTokens == significant.size -> 1
        prefixTokens == significant.size -> 2
        else -> 3
    }
    return TitleMatch(rank = rank, sigTier = sigTier, exactTokens = exactTokens, prefixTokens = prefixTokens)
}

private fun episodeBeatsShow(episode: TitleMatch, show: TitleMatch?): Boolean {
    if (show == null) return true
    if (episode.sigTier != show.sigTier) return episode.sigTier < show.sigTier
    if (episode.prefixTokens != show.prefixTokens) return episode.prefixTokens > show.prefixTokens
    return episode.exactTokens > show.exactTokens
}

internal fun rankSearchResults(query: String, items: List<MediaItem>): List<MediaItem> {
    val phrase = words(query)
    if (phrase.isEmpty()) return emptyList()
    val significant = phrase.filterNot { it in stopWords }.ifEmpty { phrase }
    val needle = phrase.joinToString(" ")
    val sigNeedle = significant.joinToString(" ")

    val primary = mutableListOf<Pair<TitleMatch, MediaItem>>()
    val episodes = mutableListOf<Pair<TitleMatch, MediaItem>>()

    for (item in items) {
        val childItem = item.isEpisode || item.isSeason
        if (childItem) {
            val ownMatch = scoreTitle(words(item.title), significant, needle, sigNeedle) ?: continue
            val showMatch = item.showTitle?.let { scoreTitle(words(it), significant, needle, sigNeedle) }
            if (!episodeBeatsShow(ownMatch, showMatch)) continue
            episodes.add(ownMatch to item)
        } else {
            val titleWords = words(item.title).ifEmpty { words(item.showTitle.orEmpty()) }
            val match = scoreTitle(titleWords, significant, needle, sigNeedle) ?: continue
            primary.add(match to item)
        }
    }

    val comparator = compareBy<Pair<TitleMatch, MediaItem>>(
        { it.first.rank },
        { -it.first.prefixTokens },
        { -it.first.exactTokens },
    )
    val seen = mutableSetOf<String>()
    fun dedupe(entries: List<Pair<TitleMatch, MediaItem>>, limit: Int): List<MediaItem> =
        entries.sortedWith(comparator).mapNotNull { (_, item) ->
            val keys = searchIdentity(item)
            if (keys.any(seen::contains)) null
            else item.also { seen.addAll(keys) }
        }.take(limit)

    val primaryResults = dedupe(primary, SEARCH_LIMIT)
    val episodeBudget = minOf(MAX_EPISODE_SEARCH_HITS, (SEARCH_LIMIT - primaryResults.size).coerceAtLeast(0))
    val episodeResults = if (episodeBudget > 0) dedupe(episodes, episodeBudget) else emptyList()
    return primaryResults + episodeResults
}

private fun crossSourceIds(item: MediaItem): List<String> = buildList {
    item.guid?.trim()?.takeIf { it.isNotEmpty() }?.let { add("guid:$it") }
    item.discoverRatingKey?.let { add("discover:$it") }
    item.libraryRatingKey?.let { add("local:$it") }
}

internal fun excludeServerSearchMatches(catalog: List<MediaItem>, server: List<MediaItem>): List<MediaItem> {
    val localIds = server.flatMapTo(HashSet(), ::crossSourceIds)
    return catalog.filterNot { item ->
        item.availability is MediaAvailability.InLibrary || crossSourceIds(item).any(localIds::contains)
    }
}

private fun searchIdentity(item: MediaItem): List<String> =
    crossSourceIds(item) + "${item.type}:${item.ratingKey}"

private val stopWords = setOf("a", "an", "and", "for", "in", "of", "on", "the", "to")
private val word = Regex("[\\p{L}\\p{N}]+")
private val combiningMark = Regex("\\p{M}+")
private fun words(text: String): List<String> = word.findAll(
    Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD).replace(combiningMark, ""),
).map { it.value }.toList()
