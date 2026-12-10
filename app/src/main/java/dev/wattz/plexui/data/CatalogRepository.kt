package dev.wattz.plexui.data

import androidx.compose.runtime.Immutable
import dev.wattz.plexui.data.tmdb.TmdbKind
import dev.wattz.plexui.data.tmdb.TmdbLibrary
import dev.wattz.plexui.data.tmdb.mergeTmdbLibrary

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

@Immutable
data class CatalogSession(
    val authToken: String,
    val server: SelectedServer,
    val clientId: String,
) {
    val accountScopeHash: String by lazy(LazyThreadSafetyMode.NONE) { sha256Hex(authToken) }
}

class CatalogRepository(
    private val serverApi: PlexServerApi,
    private val discoverApi: PlexDiscoverApi,
    private val sessionProvider: suspend () -> CatalogSession,
    private val indexTtlMs: Long = DEFAULT_INDEX_TTL_MS,
    private val watchlistCacheTtlMs: Long = DEFAULT_WATCHLIST_CACHE_TTL_MS,
    private val clock: () -> Long = System::currentTimeMillis,
    private val indexCache: LibraryIndexCache? = null,
    private val sectionsCacheTtlMs: Long = DEFAULT_SECTIONS_CACHE_TTL_MS,
    private val genresCacheTtlMs: Long = DEFAULT_GENRES_CACHE_TTL_MS,
    private val discoverCacheTtlMs: Long = DEFAULT_DISCOVER_CACHE_TTL_MS,
) {
    constructor(
        serverApi: PlexServerApi,
        discoverApi: PlexDiscoverApi,
        sessionStore: SessionStore,
        indexCache: LibraryIndexCache? = null,
    ) : this(
        serverApi = serverApi,
        discoverApi = discoverApi,
        sessionProvider = {
            val state = sessionStore.sessionFlow.first()
            val authToken = state.authToken?.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("Not signed in to Plex")
            val server = state.selectedServer
                ?: throw IllegalStateException("No Plex server selected")
            val clientId = sessionStore.getOrCreateClientId()
            CatalogSession(authToken = authToken, server = server, clientId = clientId)
        },
        indexCache = indexCache,
    ) {
        serviceScope.launch {
            sessionStore.sessionFlow.map { it.authToken to it.selectedServer?.id }
                .distinctUntilChanged().drop(1).collect {
                    invalidateCache(clearDisk = it.first == null)
                }
        }
    }

    private data class TimedValue<T>(val value: T, val fetchedAtMs: Long, val ttlMs: Long) {
        fun isFresh(nowMs: Long): Boolean = (nowMs - fetchedAtMs) < ttlMs
    }

    private val sectionsMutex = Mutex()
    private var cachedSectionsServerId: String? = null
    @Volatile private var cachedSections: TimedValue<List<LibrarySection>>? = null

    private data class GenreListKey(val serverId: String, val sectionId: String)
    private class GenreListSlot {
        val mutex = Mutex()
        var entry: TimedValue<List<LibraryGenre>>? = null
    }
    private val genresCache = ConcurrentHashMap<GenreListKey, GenreListSlot>()

    private val discoverMutex = Mutex()
    private var cachedDiscoverToken: String? = null
    private var cachedDiscoverRawRows: TimedValue<List<MediaRow>>? = null

    private val indexMutex = Mutex()
    private var cachedIndexServerId: String? = null
    private var cachedIndexAccount: String? = null
    private var cachedIndexView: LibraryIndexView? = null
    private var cachedIndexSections: List<LibrarySection>? = null
    private var cachedIndexCheckedAtMs: Long = 0L
    private var cachedSectionIndices: MutableMap<String, PersistedSectionIndex> = LinkedHashMap()
    private var cachedLibraryIndex: Map<String, LibraryIndexEntry>? = null

    private val tmdbLibraryMutex = Mutex()
    @Volatile private var cachedTmdbLibrary: Pair<String, TimedValue<TmdbLibrary>>? = null

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val watchlistStore = WatchlistStore(serviceScope, sessionProvider, discoverApi, clock, watchlistCacheTtlMs)
    val mutations = MutationQueue(serviceScope, sessionProvider, ::writeMutation, watchlistStore::setHidden)
    private val stagedSearch = StagedSearchCoordinator()

    private class LruMap<K, V>(private val maxEntries: Int) {
        private val map = object : LinkedHashMap<K, V>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>): Boolean =
                size > maxEntries
        }

        @Synchronized operator fun get(key: K): V? = map[key]
        @Synchronized operator fun set(key: K, value: V) { map[key] = value }
        @Synchronized fun getOrPut(key: K, create: () -> V): V = map.getOrPut(key, create)
        @Synchronized fun clear() { map.clear() }
    }

    private data class GenreArtKey(val serverId: String, val sectionId: String, val genreId: String)
    private class GenreArtSlot {
        val mutex = Mutex()
        var entry: TimedValue<List<String>>? = null
    }

    private val libraryGenreArt = LruMap<GenreArtKey, GenreArtSlot>(MAX_GENRE_ART_CACHE_ENTRIES)
    private val trendingGenreArt = LruMap<String, GenreArtSlot>(MAX_GENRE_ART_CACHE_ENTRIES)
    private val genreArtRequests = Semaphore(4)

    internal suspend fun <T> loadGenreArt(block: suspend () -> T): T = genreArtRequests.withPermit { block() }

    internal suspend fun genreArt(
        server: SelectedServer,
        sectionId: String,
        genreId: String,
        title: String,
    ): List<String> {
        val slug = discoverGenreSlug(title)
        if (slug != null) {
            val slot = trendingGenreArt.getOrPut(slug) { GenreArtSlot() }
            return slot.mutex.withLock {
                val now = clock()
                slot.entry?.takeIf { it.isFresh(now) }?.let { return@withLock it.value }
                loadGenreArt {
                    val session = sessionProvider()
                    if (session.server.id != server.id) return@loadGenreArt emptyList()
                    val result = catalogResult { discoverApi.fetchTrendingGenreArt(session.authToken, session.clientId, slug) }
                    val paths = result.getOrDefault(emptyList())
                    val ttl = if (result.isSuccess) GENRE_ART_TTL_MS else GENRE_ART_ERROR_TTL_MS
                    slot.entry = TimedValue(paths, clock(), ttl)
                    paths
                }
            }
        }
        val key = GenreArtKey(server.id, sectionId, genreId)
        val slot = libraryGenreArt.getOrPut(key) { GenreArtSlot() }
        return slot.mutex.withLock {
            val now = clock()
            slot.entry?.takeIf { it.isFresh(now) }?.let { return@withLock it.value }
            loadGenreArt {
                val session = sessionProvider()
                if (session.server.id != server.id) return@loadGenreArt emptyList()
                val result = catalogResult { serverApi.fetchGenreArt(server, session.clientId, sectionId, genreId) }
                val paths = result.getOrDefault(emptyList())
                val ttl = if (result.isSuccess) GENRE_ART_TTL_MS else GENRE_ART_ERROR_TTL_MS
                slot.entry = TimedValue(paths, clock(), ttl)
                paths
            }
        }
    }

    suspend fun search(query: String): List<MediaItem> = coroutineScope {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@coroutineScope emptyList()
        val session = sessionProvider()

        val libraryDeferred = async {
            runCatchingNonCancellation { serverApi.searchLibrary(session.server, session.clientId, trimmed) }
        }
        val discoverDeferred = async {
            runCatchingNonCancellation { discoverApi.search(session.authToken, session.clientId, trimmed) }
        }
        val indexDeferred = async {
            runCatchingNonCancellation { getLibraryIndex(session) }.getOrNull()
        }
        val watchlistDeferred = async {
            runCatchingNonCancellation { getWatchlistKeys(session) }.getOrDefault(emptySet())
        }

        val libraryResult = libraryDeferred.await()
        val discoverResult = discoverDeferred.await()
        if (libraryResult.isFailure && discoverResult.isFailure) {
            throw libraryResult.exceptionOrNull()
                ?: discoverResult.exceptionOrNull()
                ?: IllegalStateException("Search failed")
        }

        val libraryItems = libraryResult.getOrDefault(emptyList())
        val discoverItems = discoverResult.getOrDefault(emptyList())
        val libraryIndex = indexDeferred.await().orEmpty()
        val watchlistKeys = watchlistDeferred.await()

        withContext(Dispatchers.Default) {
            mergeSearchResults(
                libraryItems = libraryItems,
                discoverItems = discoverItems,
                libraryIndex = libraryIndex,
                watchlistKeys = watchlistKeys,
            )
        }
    }

    /** A new collection supersedes and cancels the preceding staged search. */
    fun searchStaged(query: String) = stagedSearch.search(
        query, sessionProvider, serverApi, discoverApi, ::getIndexView, watchlistStore, mutations,
    )

    suspend fun fetchLibraryPage(
        sectionId: String,
        query: LibraryQuery = LibraryQuery(),
        offset: Int = 0,
        limit: Int = 60,
        seenKeys: Set<String> = emptySet(),
    ): LibraryPage {
        val session = sessionProvider()
        val page = serverApi.fetchLibraryPage(session.server, session.clientId, sectionId, query, offset, limit, seenKeys)
        return page.copy(items = applyMutationOverlay(page.items))
    }

    suspend fun fetchFirstCharacters(sectionId: String, query: LibraryQuery = LibraryQuery()): List<FirstCharacter> {
        val session = sessionProvider()
        return serverApi.fetchFirstCharacters(session.server, session.clientId, sectionId, query)
    }

    suspend fun fetchCollections(sectionId: String): List<MediaItem> {
        val session = sessionProvider()
        return serverApi.fetchCollections(session.server, session.clientId, sectionId)
    }

    suspend fun fetchCollectionPage(
        collectionKey: String, offset: Int = 0, limit: Int = 60, seenKeys: Set<String> = emptySet(),
    ): LibraryPage {
        val session = sessionProvider()
        val page = serverApi.fetchCollectionPage(session.server, session.clientId, collectionKey, offset, limit, seenKeys)
        return page.copy(items = applyMutationOverlay(page.items))
    }

    suspend fun fetchByActor(
        sectionId: String, actorId: String, offset: Int = 0, limit: Int = 60, seenKeys: Set<String> = emptySet(),
    ): LibraryPage {
        require(actorId.isNotBlank())
        return fetchLibraryPage(sectionId, LibraryQuery(actorId = actorId), offset, limit, seenKeys)
    }

    suspend fun genreGroups(sectionId: String): List<GenreGroup> = mergeGenreGroups(genres(sectionId))

    fun applyMutationOverlay(items: List<MediaItem>, rowId: String? = null): List<MediaItem> =
        applyMutationOverlay(items, mutations.state.value, rowId)

    /** Call after confirmation with the loaded episodes for this scope. Progress counts completed writes. */
    suspend fun markEpisodes(
        episodes: List<PlexMetadataDto>, watched: Boolean, onProgress: (completed: Int, total: Int) -> Unit,
    ) {
        require(episodes.all { it.isEpisode && it.ratingKey.isNotBlank() })
        val session = sessionProvider()
        val unique = episodes.distinctBy { it.ratingKey }
        onProgress(0, unique.size)
        unique.forEachIndexed { i, episode ->
            val active = sessionProvider()
            if (!sameScope(active, session)) throw CancellationException("Library session changed")
            serverApi.setWatched(active.server, active.clientId, episode.ratingKey, watched)
            onProgress(i + 1, unique.size)
        }
    }

    private suspend fun writeMutation(session: CatalogSession, action: LibraryMutation) {
        when (action) {
            is LibraryMutation.Watched -> serverApi.setWatched(session.server, session.clientId, action.key, action.watched)
            is LibraryMutation.RemoveContinueWatching ->
                serverApi.removeFromContinueWatching(session.server, session.clientId, action.key)
            is LibraryMutation.RemoveWatchlist -> watchlistStore.remove(session, action.item)
        }
    }

    suspend fun sections(): List<LibrarySection> {
        val session = sessionProvider()
        return getVideoSections(session, forceRefresh = false)
    }

    suspend fun genres(sectionId: String): List<LibraryGenre> {
        val session = sessionProvider()
        val key = GenreListKey(session.server.id, sectionId)
        val slot = genresCache.computeIfAbsent(key) { GenreListSlot() }
        return slot.mutex.withLock {
            val now = clock()
            val existing = slot.entry
            if (existing != null && existing.isFresh(now)) {
                return@withLock existing.value
            }
            val result = runCatchingNonCancellation {
                serverApi.fetchGenres(session.server, session.clientId, sectionId)
            }
            if (result.isSuccess) {
                val fresh = result.getOrThrow()
                slot.entry = TimedValue(fresh, clock(), genresCacheTtlMs)
                fresh
            } else if (existing != null) {
                existing.value
            } else {
                throw result.exceptionOrNull()!!
            }
        }
    }

    suspend fun browse(sectionId: String, genreId: String? = null): List<MediaItem> = coroutineScope {
        val session = sessionProvider()
        val itemsDeferred = async {
            serverApi.fetchSectionItems(session.server, session.clientId, sectionId, genreId = genreId)
        }
        val watchlistDeferred = async {
            runCatchingNonCancellation { getWatchlistKeys(session) }.getOrDefault(emptySet())
        }
        val items = itemsDeferred.await()
        val watchlistKeys = watchlistDeferred.await()
        withContext(Dispatchers.Default) {
            items.map { item ->
                val onWatchlist = item.discoverRatingKey != null && item.discoverRatingKey in watchlistKeys
                if (item.onWatchlist == onWatchlist) item else item.copy(onWatchlist = onWatchlist)
            }
        }
    }

    suspend fun discoverRows(): List<MediaRow> = coroutineScope {
        val session = sessionProvider()
        val rowsDeferred = async { getRawDiscoverRows(session) }
        val indexDeferred = async { runCatchingNonCancellation { getIndexView(session) }.getOrNull() }
        val watchlistDeferred = async {
            runCatchingNonCancellation { getWatchlistKeys(session) }.getOrDefault(emptySet())
        }

        val rows = rowsDeferred.await()
        val libraryIndex = indexDeferred.await()
        val watchlistKeys = watchlistDeferred.await()
        withContext(Dispatchers.Default) {
            rows.map { row ->
                row.copy(items = enrichWithAvailability(row.items, libraryIndex, watchlistKeys))
            }
        }
    }

    /**
     * Returns Trending titles for Search without triggering the full 4-call Discover rows fan-out:
     * uses the cached `home.trending-plex` row if warm, otherwise fetches only that hub.
     */
    suspend fun trending(): List<MediaItem> = coroutineScope {
        val session = sessionProvider()
        val cachedTrending = discoverMutex.withLock {
            val now = clock()
            val entry = cachedDiscoverRawRows
            if (cachedDiscoverToken == session.authToken && entry != null && entry.isFresh(now)) {
                entry.value.firstOrNull {
                    it.id == "home.trending-plex" || it.title.contains("trending", ignoreCase = true)
                }?.items
            } else {
                null
            }
        }
        val rawItemsDeferred = async {
            cachedTrending ?: discoverApi.fetchTrending(session.authToken, session.clientId)
        }
        val indexDeferred = async { runCatchingNonCancellation { getIndexView(session) }.getOrNull() }
        val watchlistDeferred = async {
            runCatchingNonCancellation { getWatchlistKeys(session) }.getOrDefault(emptySet())
        }
        val rawItems = rawItemsDeferred.await()
        val libraryIndex = indexDeferred.await()
        val watchlistKeys = watchlistDeferred.await()
        withContext(Dispatchers.Default) {
            enrichWithAvailability(rawItems, libraryIndex, watchlistKeys)
        }
    }

    /**
     * "Because you watched" / "More like this": cast-and-crew picks from Plex (often not on the server)
     * interleaved with the server's own similar titles, so the row mixes both.
     */
    suspend fun related(item: MediaItem, limit: Int = MAX_RELATED): List<MediaItem> = coroutineScope {
        val episodeLike = item.isEpisode || item.isSeason
        val discoverId = (if (episodeLike) extractDiscoverRatingKey(item.grandparentGuid) else null)
            ?: item.discoverRatingKey
        val libraryKey = if (episodeLike) item.grandparentRatingKey else item.libraryRatingKey
        if (discoverId == null && libraryKey == null) return@coroutineScope emptyList()
        val session = sessionProvider()
        val creditsDeferred = async {
            discoverId?.let { id ->
                runCatchingNonCancellation { discoverApi.fetchRelated(session.authToken, session.clientId, id) }
                    .getOrDefault(emptyList())
            }.orEmpty()
        }
        val similarDeferred = async {
            libraryKey?.let { key ->
                runCatchingNonCancellation { serverApi.fetchSimilar(session.server, session.clientId, key) }
                    .getOrDefault(emptyList())
            }.orEmpty()
        }
        val indexDeferred = async { runCatchingNonCancellation { getIndexView(session) }.getOrNull() }
        val watchlistDeferred = async {
            runCatchingNonCancellation { getWatchlistKeys(session) }.getOrDefault(emptySet())
        }

        val credits = creditsDeferred.await()
        val similar = similarDeferred.await()
        val libraryIndex = indexDeferred.await()
        val watchlistKeys = watchlistDeferred.await()
        withContext(Dispatchers.Default) {
            val mixed = interleave(credits, similar)
                .filter { it.guid == null || (it.guid != item.guid && it.guid != item.grandparentGuid) }
                .distinctBy { it.guid?.takeIf(String::isNotBlank) ?: it.ratingKey }
                .take(limit)
            enrichWithAvailability(mixed, libraryIndex, watchlistKeys)
        }
    }

    private data class RelatedKey(val serverId: String, val discoverId: String?, val libraryKey: String?, val limit: Int)
    private val relatedCache = LruMap<RelatedKey, TimedValue<List<MediaItem>>>(MAX_RELATED_CACHE_ENTRIES)
    private val historyCache = ConcurrentHashMap<String, TimedValue<List<WatchedTitle>>>()
    private val genreRowCache = LruMap<Triple<String, String, Set<String>>, TimedValue<List<MediaItem>>>(MAX_GENRE_ROW_CACHE_ENTRIES)

    /** [related] kept for the Discover cache window so Home does not refetch on return. */
    suspend fun relatedCached(item: MediaItem, limit: Int = MAX_RELATED): List<MediaItem> {
        val episodeLike = item.isEpisode || item.isSeason
        val key = RelatedKey(
            serverId = sessionProvider().server.id,
            discoverId = (if (episodeLike) extractDiscoverRatingKey(item.grandparentGuid) else null) ?: item.discoverRatingKey,
            libraryKey = if (episodeLike) item.grandparentRatingKey else item.libraryRatingKey,
            limit = limit,
        )
        relatedCache[key]?.takeIf { it.isFresh(clock()) }?.let { return it.value }
        return related(item, limit).also { relatedCache[key] = TimedValue(it, clock(), discoverCacheTtlMs) }
    }

    /** Played movies and shows on the current server, from every movie and show section. */
    suspend fun watchHistory(): List<WatchedTitle> = coroutineScope {
        val session = sessionProvider()
        historyCache[session.server.id]?.takeIf { it.isFresh(clock()) }?.let { return@coroutineScope it.value }
        val sections = getVideoSections(session, forceRefresh = false)
            .filter { it.type.lowercase() in setOf("movie", "show") }
        val results = sections.map { section ->
            async { runCatchingNonCancellation { serverApi.fetchWatchHistory(session.server, session.clientId, section.id) } }
        }.awaitAll()
        if (results.isNotEmpty() && results.all { it.isFailure }) throw results.first().exceptionOrNull()!!
        results.flatMap { it.getOrDefault(emptyList()) }
            .also { historyCache[session.server.id] = TimedValue(it, clock(), discoverCacheTtlMs) }
    }

    /**
     * "{Genre} for you" candidates: Discover trending then fan favourites for the genre, then the
     * server's unwatched titles in it, limited to the media types the user watched in that genre.
     */
    suspend fun genreRecommendations(affinity: GenreAffinity, watched: Set<String>): List<MediaItem> {
        val key = Triple(sessionProvider().server.id, affinity.slug, affinity.types)
        genreRowCache[key]?.takeIf { it.isFresh(clock()) }?.let { return it.value }
        return loadGenreRecommendations(affinity, watched)
            .also { genreRowCache[key] = TimedValue(it, clock(), discoverCacheTtlMs) }
    }

    private suspend fun loadGenreRecommendations(affinity: GenreAffinity, watched: Set<String>): List<MediaItem> = coroutineScope {
        val session = sessionProvider()
        val slug = discoverGenreSlug(affinity.label)
        val discoverDeferred = async {
            if (slug == null) return@async emptyList()
            listOf(DiscoverGenreShelf.Trending, DiscoverGenreShelf.FanFavorites).map { shelf ->
                async {
                    runCatchingNonCancellation {
                        discoverApi.fetchGenreShelf(session.authToken, session.clientId, slug, shelf).items
                    }.getOrDefault(emptyList())
                }
            }.awaitAll().flatten()
        }
        val serverDeferred = async {
            getVideoSections(session, forceRefresh = false)
                .filter { it.type.lowercase() in affinity.types }
                .map { section ->
                    async {
                        runCatchingNonCancellation {
                            val ids = genres(section.id).filter { genreGroupFor(it.title)?.slug == affinity.slug }.map { it.id }
                            if (ids.isEmpty()) emptyList()
                            else serverApi.fetchUnwatchedInGenre(session.server, session.clientId, section.id, ids)
                        }.getOrDefault(emptyList())
                    }
                }.awaitAll().flatten().sortedByDescending { it.audienceRating ?: 0.0 }
        }
        val indexDeferred = async { runCatchingNonCancellation { getIndexView(session) }.getOrNull() }
        val watchlistDeferred = async {
            runCatchingNonCancellation { getWatchlistKeys(session) }.getOrDefault(emptySet())
        }
        val discover = discoverDeferred.await()
        val server = serverDeferred.await()
        val index = indexDeferred.await()
        val watchlistKeys = watchlistDeferred.await()
        withContext(Dispatchers.Default) {
            val enriched = enrichWithAvailability(discover, index, watchlistKeys)
            genreRowCandidates(enriched, server, affinity.types, watched)
        }
    }

    suspend fun watchlist(): List<MediaItem> = coroutineScope {
        val session = sessionProvider()
        val watchlistDeferred = async { getRawWatchlist(session) }
        val indexDeferred = async { getIndexView(session) }
        val items = watchlistDeferred.await()
        val index = indexDeferred.await()
        withContext(Dispatchers.Default) { items.map { index.enrich(it) } }
    }

    suspend fun membership(discoverKey: String): Membership = watchlistStore.membership(discoverKey)

    suspend fun isOnWatchlist(discoverKey: String): Boolean = membership(discoverKey) == Membership.Member

    suspend fun addToWatchlist(item: MediaItem) = watchlistStore.add(item)

    suspend fun removeFromWatchlist(item: MediaItem) = watchlistStore.remove(sessionProvider(), item)

    /** TMDB ids on the server, for genre page badges. Cached 10 minutes; 30 seconds if a section failed. */
    suspend fun tmdbLibrary(): TmdbLibrary = tmdbLibraryMutex.withLock {
        val session = sessionProvider()
        val scope = "${session.server.id}|${session.accountScopeHash}"
        cachedTmdbLibrary?.takeIf { it.first == scope && it.second.isFresh(clock()) }?.let { return@withLock it.second.value }
        val sections = getVideoSections(session, forceRefresh = false)
            .filter { it.type.equals("movie", ignoreCase = true) || it.type.equals("show", ignoreCase = true) }
        val results = coroutineScope {
            sections.map { section ->
                async {
                    TmdbKind.forPlexType(section.type) to runCatchingNonCancellation {
                        serverApi.fetchSectionTmdbIndex(session.server, session.clientId, section.id)
                    }.getOrNull()
                }
            }.awaitAll()
        }
        val library = withContext(Dispatchers.Default) { mergeTmdbLibrary(results) }
        val ttl = if (results.all { it.second?.complete == true }) DEFAULT_DISCOVER_CACHE_TTL_MS else GENRE_ART_ERROR_TTL_MS
        cachedTmdbLibrary = scope to TimedValue(library, clock(), ttl)
        library
    }

    /** A retry checks section stamps and retries any incomplete index instead of manufacturing a miss. */
    suspend fun availability(item: MediaItem, refresh: Boolean = false): Availability {
        val local = item.libraryRatingKey?.takeIf { it == item.ratingKey }
        if (local != null) return Availability.Available(local)
        val session = catalogResult { sessionProvider() }.getOrNull() ?: return Availability.Unknown
        val index = getIndexView(session, refresh)
        return when (val state = index.enrich(item).availability) {
            is MediaAvailability.InLibrary -> Availability.Available(state.ratingKey)
            MediaAvailability.NotInLibrary -> Availability.Missing
            MediaAvailability.Unknown -> Availability.Unknown
        }
    }

    /**
     * Batch availability enrichment: acquires session and library index ONCE and enriches all items
     * on [Dispatchers.Default], replacing per-item coroutine fan-outs.
     */
    suspend fun enrichAvailability(
        items: List<MediaItem>,
        refresh: Boolean = false,
    ): List<MediaItem> {
        if (items.isEmpty()) return items
        val index = catalogResult {
            val session = sessionProvider()
            getIndexView(session, refresh)
        }.getOrDefault(LibraryIndexView())
        return withContext(Dispatchers.Default) {
            items.map { item -> index.enrich(item) }
        }
    }

    suspend fun readyFromWatchlist(): List<MediaItem> = coroutineScope {
        val session = sessionProvider()
        val watchlistDeferred = async { getRawWatchlist(session) }
        val indexDeferred = async { getIndexView(session) }

        val items = watchlistDeferred.await()
        val verified = indexDeferred.await().verified
        withContext(Dispatchers.Default) { selectReadyFromWatchlist(items, verified) }
    }

    suspend fun requested(): List<MediaItem> = coroutineScope {
        val session = sessionProvider()
        val watchlistDeferred = async { getRawWatchlist(session) }
        val indexDeferred = async { getLibraryIndex(session) }

        val items = watchlistDeferred.await()
        val libraryIndex = indexDeferred.await()
        withContext(Dispatchers.Default) {
            selectRequestedFromWatchlist(items, libraryIndex)
        }
    }

    /**
     * Checks whether a single item is present in the server library.
     * Uses the cached per-session GUID index when warm and fresh, falling back to
     * `/library/all?guid=` when the index is missing, stale, or does not contain the GUID.
     */
    suspend fun lookupAvailability(item: MediaItem): MediaAvailability {
        val guid = item.guid?.trim()?.takeIf { it.isNotEmpty() } ?: return item.availability
        val session = sessionProvider()

        val cachedEntry = indexMutex.withLock {
            val now = clock()
            val fresh = cachedIndexServerId == session.server.id && cachedIndexAccount == session.accountScopeHash &&
                cachedLibraryIndex != null &&
                (now - cachedIndexCheckedAtMs) < indexTtlMs
            if (fresh) cachedLibraryIndex?.get(guid) else null
        }
        if (cachedEntry != null) {
            return MediaAvailability.InLibrary(cachedEntry.ratingKey)
        }

        val fallback = serverApi.findByGuid(session.server, session.clientId, guid)
            ?: return MediaAvailability.NotInLibrary
        indexMutex.withLock {
            if (cachedIndexServerId == session.server.id) {
                val updated = LinkedHashMap(cachedLibraryIndex.orEmpty())
                updated[guid] = fallback
                cachedLibraryIndex = updated
                cachedIndexView = cachedIndexView?.copy(entries = updated)
            }
        }
        return MediaAvailability.InLibrary(fallback.ratingKey)
    }

    /** Fast synchronous check against the in-memory library index (no network call). */
    suspend fun peekCachedAvailability(item: MediaItem): MediaAvailability? {
        val guid = item.guid?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val session = sessionProvider()
        return indexMutex.withLock {
            if (cachedIndexServerId == session.server.id && cachedIndexAccount == session.accountScopeHash && cachedLibraryIndex != null) {
                cachedLibraryIndex?.get(guid)?.let { MediaAvailability.InLibrary(it.ratingKey) }
            } else {
                null
            }
        }
    }

    /** Drops secondary in-memory caches under OS memory pressure while keeping the primary index warm. */
    fun trimMemory() {
        libraryGenreArt.clear()
        trendingGenreArt.clear()
        relatedCache.clear()
        historyCache.clear()
        genreRowCache.clear()
        cachedTmdbLibrary = null
    }

    suspend fun invalidateCache(clearDisk: Boolean = false) {
        mutations.reset()
        watchlistStore.reset()
        stagedSearch.cancel()
        libraryGenreArt.clear()
        trendingGenreArt.clear()
        genresCache.clear()
        relatedCache.clear()
        historyCache.clear()
        genreRowCache.clear()
        discoverApi.clearGenreCache()
        cachedTmdbLibrary = null
        sectionsMutex.withLock {
            cachedSectionsServerId = null
            cachedSections = null
        }
        discoverMutex.withLock {
            cachedDiscoverToken = null
            cachedDiscoverRawRows = null
        }
        indexMutex.withLock {
            cachedIndexServerId = null
            cachedIndexAccount = null
            cachedIndexSections = null
            cachedIndexView = null
            cachedIndexCheckedAtMs = 0L
            cachedSectionIndices = LinkedHashMap()
            cachedLibraryIndex = null
        }
        if (clearDisk) {
            indexCache?.clear()
            discoverApi.clearTrailerCache()
        }
    }

    private suspend fun getVideoSections(
        session: CatalogSession,
        forceRefresh: Boolean,
        allowStale: Boolean = true,
    ): List<LibrarySection> = sectionsMutex.withLock {
        val now = clock()
        val existing = cachedSections
        if (!forceRefresh &&
            cachedSectionsServerId == session.server.id &&
            existing != null &&
            existing.isFresh(now)
        ) {
            return@withLock existing.value
        }

        val result = runCatchingNonCancellation {
            serverApi.fetchSections(session.server, session.clientId)
                .filter { it.isVideoLibrary }
        }
        if (result.isSuccess) {
            val sections = result.getOrThrow()
            cachedSectionsServerId = session.server.id
            cachedSections = TimedValue(sections, clock(), sectionsCacheTtlMs)
            sections
        } else if (allowStale && cachedSectionsServerId == session.server.id && existing != null) {
            existing.value
        } else {
            throw result.exceptionOrNull()!!
        }
    }

    private suspend fun getRawDiscoverRows(session: CatalogSession): List<MediaRow> =
        discoverMutex.withLock {
            val now = clock()
            val existing = cachedDiscoverRawRows
            if (cachedDiscoverToken == session.authToken && existing != null && existing.isFresh(now)) {
                return@withLock existing.value
            }
            val result = runCatchingNonCancellation {
                discoverApi.fetchDiscoverRows(session.authToken, session.clientId)
            }
            if (result.isSuccess) {
                val rows = result.getOrThrow()
                cachedDiscoverToken = session.authToken
                cachedDiscoverRawRows = TimedValue(rows, clock(), discoverCacheTtlMs)
                rows
            } else if (cachedDiscoverToken == session.authToken && existing != null) {
                existing.value
            } else {
                throw result.exceptionOrNull()!!
            }
        }

    private suspend fun getLibraryIndex(session: CatalogSession): Map<String, LibraryIndexEntry> =
        getIndexView(session).entries

    private suspend fun getIndexView(session: CatalogSession, force: Boolean = false): LibraryIndexView {
        var toPersist: PersistedLibraryIndex? = null
        val view = indexMutex.withLock {
            val now = clock()
            val serverId = session.server.id
            val account = session.accountScopeHash
            if (cachedIndexServerId != serverId || cachedIndexAccount != account) {
                val persisted = indexCache?.load(serverId)?.takeIf { it.accountScope == account }
                cachedIndexServerId = serverId
                cachedIndexAccount = account
                cachedIndexSections = null
                cachedSectionIndices = LinkedHashMap(persisted?.sections.orEmpty())
                cachedLibraryIndex = persisted?.let { mergeSectionIndices(it.sections) }
                cachedIndexView = null
                cachedIndexCheckedAtMs = 0L
            }

            val fresh = cachedIndexSections == cachedSections?.value &&
                (now - cachedIndexCheckedAtMs) < indexTtlMs
            if (!force && fresh) cachedIndexView?.let { return@withLock it }

            val existing = cachedLibraryIndex
            val sections = runCatchingNonCancellation {
                getVideoSections(session, forceRefresh = existing != null || force, allowStale = false)
            }.getOrNull() ?: return@withLock LibraryIndexView(entries = existing.orEmpty()).also { cachedIndexView = null }

            val retained = cachedSectionIndices
            val next = LinkedHashMap<String, PersistedSectionIndex>(sections.size)
            val verified = LinkedHashMap<String, PersistedSectionIndex>(sections.size)
            val toFetch = sections.filter { section ->
                val previous = retained[section.id]
                val reusable = previous != null && section.changeStamp != null && previous.changeStamp == section.changeStamp &&
                    (previous.complete || !force)
                if (reusable) {
                    next[section.id] = previous
                    verified[section.id] = previous
                }
                !reusable
            }
            val results = coroutineScope {
                toFetch.map { section ->
                    async { section to runCatchingNonCancellation { serverApi.fetchSectionIndex(session.server, session.clientId, section.id) }.getOrNull() }
                }.awaitAll()
            }
            for ((section, result) in results) {
                if (result != null) {
                    val record = PersistedSectionIndex(section.changeStamp, result.entries, result.complete)
                    next[section.id] = record
                    verified[section.id] = record
                } else {
                    retained[section.id]?.let { next[section.id] = it }
                }
            }
            val built = withContext(Dispatchers.Default) {
                val completeKinds = setOf("movie", "show").filterTo(HashSet()) { type ->
                    sections.filter { it.type.equals(type, ignoreCase = true) }.all { verified[it.id]?.complete == true }
                }
                val mergedNext = mergeSectionIndices(next)
                val mergedVerified = if (
                    verified.size == next.size &&
                    verified.entries.all { (k, v) -> next[k] === v }
                ) {
                    mergedNext
                } else {
                    mergeSectionIndices(verified)
                }
                LibraryIndexView(mergedNext, mergedVerified, completeKinds)
            }
            val changed = next.size != retained.size || next.entries.any { (k, v) -> retained[k] !== v }
            cachedIndexSections = sections
            cachedIndexCheckedAtMs = clock()
            cachedSectionIndices = next
            cachedLibraryIndex = built.entries
            cachedIndexView = built
            if (changed && indexCache != null) {
                toPersist = PersistedLibraryIndex(serverId, cachedIndexCheckedAtMs, LinkedHashMap(next), account)
            }
            built
        }
        toPersist?.let { indexCache?.save(it) }
        return view
    }

    private suspend fun getRawWatchlist(session: CatalogSession): List<MediaItem> =
        watchlistStore.read(session).items

    private suspend fun getWatchlistKeys(session: CatalogSession): Set<String> =
        getRawWatchlist(session).mapNotNullTo(HashSet()) { it.discoverRatingKey }

    companion object {
        const val DEFAULT_INDEX_TTL_MS = 5 * 60 * 1_000L
        const val DEFAULT_WATCHLIST_CACHE_TTL_MS = 60 * 1_000L
        const val DEFAULT_SECTIONS_CACHE_TTL_MS = 15 * 60 * 1_000L
        const val DEFAULT_GENRES_CACHE_TTL_MS = 15 * 60 * 1_000L
        const val DEFAULT_DISCOVER_CACHE_TTL_MS = 10 * 60 * 1_000L
        const val GENRE_ART_TTL_MS = 15 * 60 * 1_000L
        const val GENRE_ART_ERROR_TTL_MS = 30 * 1_000L
        const val MAX_RELATED = 20
        const val MAX_RELATED_CACHE_ENTRIES = 30
        const val MAX_GENRE_ROW_CACHE_ENTRIES = 12
        const val MAX_GENRE_ART_CACHE_ENTRIES = 32
    }
}

internal data class LibraryIndexView(
    val entries: Map<String, LibraryIndexEntry> = emptyMap(),
    val verified: Map<String, LibraryIndexEntry> = emptyMap(),
    val completeKinds: Set<String> = emptySet(),
) {
    fun enrich(item: MediaItem): MediaItem {
        if (item.libraryRatingKey == item.ratingKey) return item
        val match = item.guid?.trim()?.let(verified::get)
        val availability = when {
            match != null -> MediaAvailability.InLibrary(match.ratingKey)
            item.guid?.startsWith("plex://", ignoreCase = true) == true && item.type in completeKinds ->
                MediaAvailability.NotInLibrary
            else -> MediaAvailability.Unknown
        }
        return item.copy(availability = availability, libraryAddedAt = match?.addedAt)
    }
}

private fun mergeSectionIndices(
    sections: Map<String, PersistedSectionIndex>,
): Map<String, LibraryIndexEntry> {
    val indexMap = LinkedHashMap<String, LibraryIndexEntry>()
    for (section in sections.values) {
        for ((guid, entry) in section.entries) {
            val previous = indexMap[guid]
            if (previous == null || (entry.addedAt ?: Long.MIN_VALUE) > (previous.addedAt ?: Long.MIN_VALUE)) {
                indexMap[guid] = entry
            }
        }
    }
    return indexMap
}

/** A missing or incomplete index gives Unknown, never a false "Not on your server". */
internal fun enrichWithAvailability(
    items: List<MediaItem>,
    index: LibraryIndexView?,
    watchlistKeys: Set<String> = emptySet(),
): List<MediaItem> = items.map { item ->
    val guid = item.guid?.trim()
    val libraryEntry = guid?.let { index?.entries?.get(it) }
    val availability = when {
        libraryEntry != null -> MediaAvailability.InLibrary(libraryEntry.ratingKey)
        item.availability is MediaAvailability.InLibrary -> item.availability
        index != null && item.type in index.completeKinds -> MediaAvailability.NotInLibrary
        else -> MediaAvailability.Unknown
    }
    val onWatchlist = item.onWatchlist || (item.discoverRatingKey != null && item.discoverRatingKey in watchlistKeys)
    val libraryAddedAt = libraryEntry?.addedAt
        ?: if (availability is MediaAvailability.InLibrary) item.libraryAddedAt else null
    item.copy(
        availability = availability,
        onWatchlist = onWatchlist,
        libraryAddedAt = libraryAddedAt,
    )
}

internal fun mergeSearchResults(
    libraryItems: List<MediaItem>,
    discoverItems: List<MediaItem>,
    libraryIndex: Map<String, LibraryIndexEntry>,
    watchlistKeys: Set<String> = emptySet(),
): List<MediaItem> {
    val seenGuids = HashSet<String>()
    val seenDiscoverKeys = HashSet<String>()
    val merged = ArrayList<MediaItem>(libraryItems.size + discoverItems.size)

    for (item in libraryItems) {
        item.guid?.trim()?.takeIf { it.isNotEmpty() }?.let { seenGuids.add(it) }
        item.discoverRatingKey?.let { seenDiscoverKeys.add(it) }
        val onWatchlist = item.discoverRatingKey != null && item.discoverRatingKey in watchlistKeys
        merged.add(
            item.copy(
                availability = MediaAvailability.InLibrary(item.libraryRatingKey ?: item.ratingKey),
                onWatchlist = onWatchlist,
            ),
        )
    }

    for (item in discoverItems) {
        val guid = item.guid?.trim()?.takeIf { it.isNotEmpty() }
        val discoverKey = item.discoverRatingKey
        if ((guid != null && guid in seenGuids) || (discoverKey != null && discoverKey in seenDiscoverKeys)) {
            continue
        }
        if (guid != null) seenGuids.add(guid)
        if (discoverKey != null) seenDiscoverKeys.add(discoverKey)

        val libraryEntry = guid?.let { libraryIndex[it] }
        val availability = libraryEntry?.let { MediaAvailability.InLibrary(it.ratingKey) }
            ?: MediaAvailability.NotInLibrary
        val onWatchlist = discoverKey != null && discoverKey in watchlistKeys
        merged.add(
            item.copy(
                availability = availability,
                onWatchlist = onWatchlist,
                libraryAddedAt = libraryEntry?.addedAt,
            ),
        )
    }

    return merged
}

@Immutable
data class WatchlistSplit(
    val ready: List<MediaItem>,
    val requested: List<MediaItem>,
)

fun splitWatchlist(items: List<MediaItem>): WatchlistSplit {
    val (inLibrary, notInLibrary) = items.partition { it.isInLibrary }
    val readySorted = inLibrary.sortedByDescending { it.libraryAddedAt ?: Long.MIN_VALUE }
    return WatchlistSplit(ready = readySorted, requested = notInLibrary)
}

internal fun mergeWatchlistWithLibrary(
    watchlistItems: List<MediaItem>,
    libraryIndex: Map<String, LibraryIndexEntry>,
): List<MediaItem> = watchlistItems.map { item ->
    val entry = item.guid?.trim()?.let { libraryIndex[it] }
    val availability = entry?.let { MediaAvailability.InLibrary(it.ratingKey) }
        ?: MediaAvailability.NotInLibrary
    item.copy(
        availability = availability,
        onWatchlist = true,
        libraryAddedAt = entry?.addedAt,
    )
}

internal fun selectReadyFromWatchlist(
    watchlistItems: List<MediaItem>,
    libraryIndex: Map<String, LibraryIndexEntry>,
): List<MediaItem> = watchlistItems
    .mapNotNull { item ->
        val entry = item.guid?.trim()?.let { libraryIndex[it] } ?: return@mapNotNull null
        item.copy(
            availability = MediaAvailability.InLibrary(entry.ratingKey),
            onWatchlist = true,
            libraryAddedAt = entry.addedAt,
        ) to entry
    }
    .sortedByDescending { (_, entry) -> entry.addedAt ?: Long.MIN_VALUE }
    .map { (item, _) -> item }

internal fun selectRequestedFromWatchlist(
    watchlistItems: List<MediaItem>,
    libraryIndex: Map<String, LibraryIndexEntry>,
): List<MediaItem> = watchlistItems
    .filter { item ->
        val guid = item.guid?.trim()
        guid == null || guid !in libraryIndex
    }
    .map { item ->
        item.copy(
            availability = MediaAvailability.NotInLibrary,
            onWatchlist = true,
            libraryAddedAt = null,
        )
    }

private inline fun <T> runCatchingNonCancellation(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }

internal fun <T> interleave(first: List<T>, second: List<T>): List<T> = buildList {
    for (i in 0 until maxOf(first.size, second.size)) {
        first.getOrNull(i)?.let(::add)
        second.getOrNull(i)?.let(::add)
    }
}
