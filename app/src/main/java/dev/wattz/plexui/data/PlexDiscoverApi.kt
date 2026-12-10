package dev.wattz.plexui.data

import dev.wattz.plexui.data.PlexClientHeaders.addPlexHeaders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromStream
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream

class PlexDiscoverApi(
    private val httpClient: OkHttpClient,
    private val deviceName: String,
    discoverBaseUrl: String = DISCOVER_BASE_URL,
    metadataBaseUrl: String = METADATA_BASE_URL,
    private val authRecovery: AuthRecoveryCoordinator? = null,
    private val dryRunWrite: (String, String, String) -> Boolean = { _, _, _ -> false },
    clock: () -> Long = System::currentTimeMillis,
) {
    private val discoverUrl: HttpUrl = discoverBaseUrl.trimEnd('/').toHttpUrl()
    private val metadataUrl: HttpUrl = metadataBaseUrl.trimEnd('/').toHttpUrl()

    private val trailers = object : LinkedHashMap<Pair<String, TrailerFormat>, TrailerClip?>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<String, TrailerFormat>, TrailerClip?>): Boolean =
            size > MAX_TRAILER_CACHE_ENTRIES
    }

    internal suspend fun fetchTrailer(
        id: String,
        accountToken: String,
        clientId: String,
        format: TrailerFormat,
    ): TrailerClip? {
        val cacheKey = id to format
        synchronized(trailers) { if (cacheKey in trailers) return trailers[cacheKey] }

        val base = if (format == TrailerFormat.HLS) discoverUrl else metadataUrl
        val url = base.newBuilder()
            .addPathSegments("library/metadata").addPathSegment(id).addPathSegment("extras")
            .build()
        fun resolve(path: String): HttpUrl? =
            runCatching { resolveSafeUrl(base, path) }.getOrNull()
                ?.takeUnless { resolved -> resolved.queryParameterNames.any { it.equals("X-Plex-Token", true) } }
        val clip = fetchAndParse(accountToken, clientId, url, allowNotFound = true) { stream ->
            selectTrailerPart(stream, format) { resolve(it) != null }
                ?.let { TrailerClip(checkNotNull(resolve(it)), format) }
        }
        // Only cache definitive hits and clean 200/404 misses (thrown network/5xx errors skip this).
        synchronized(trailers) { trailers[cacheKey] = clip }
        return clip
    }

    internal fun rememberPlayingTrailer(id: String, clip: TrailerClip) {
        if (clip.format == TrailerFormat.MP4) {
            synchronized(trailers) { trailers[id to TrailerFormat.HLS] = null }
        }
    }

    fun clearTrailerCache() {
        synchronized(trailers) { trailers.clear() }
    }

    /** Drops secondary genre & trailer caches under OS memory pressure. */
    fun trimMemory() {
        clearGenreCache()
        clearTrailerCache()
    }

    suspend fun search(
        accountToken: String,
        clientId: String,
        query: String,
        limit: Int = DEFAULT_SEARCH_LIMIT,
    ): List<MediaItem> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()
        val url = discoverUrl.newBuilder()
            .addPathSegments("library/search")
            .addQueryParameter("query", trimmed)
            .addQueryParameter("limit", limit.toString())
            .addQueryParameter("searchTypes", "movies,tv")
            .addQueryParameter("searchProviders", "discover")
            .addQueryParameter("includeMetadata", "1")
            .build()
        return fetchAndParse(accountToken, clientId, url) { parseDiscoverSearch(it) }
    }

    suspend fun fetchHomeHubs(
        accountToken: String,
        clientId: String,
    ): List<PlexHubDto> {
        val url = discoverUrl.newBuilder()
            .addPathSegments("hubs/sections/home")
            .build()
        return fetchAndParse(accountToken, clientId, url) { parseDiscoverHubs(it) }
    }

    suspend fun fetchHubItems(
        accountToken: String,
        clientId: String,
        hubKey: String,
    ): List<MediaItem> {
        val resolved = resolveSafeUrl(discoverUrl, hubKey)
        val url = if (resolved.queryParameter("X-Plex-Container-Size") == null) {
            resolved.newBuilder()
                .addQueryParameter("X-Plex-Container-Start", "0")
                .addQueryParameter("X-Plex-Container-Size", DEFAULT_HUB_PAGE_SIZE.toString())
                .build()
        } else {
            resolved
        }
        return fetchAndParse(accountToken, clientId, url, allowNotFound = true) { parseDiscoverItems(it) }
    }

    suspend fun fetchTrending(
        accountToken: String,
        clientId: String,
    ): List<MediaItem> = fetchHubItems(accountToken, clientId, "/hubs/sections/home/trending-plex")

    private val genreDirectories = ExpiringCache<String, List<DiscoverGenre>>(GENRE_CACHE_TTL_MS, clock = clock)
    private val genreShelves = ExpiringCache<Triple<String, String, DiscoverGenreShelf>, DiscoverShelfContents>(
        ttlMs = GENRE_CACHE_TTL_MS,
        maxEntries = MAX_GENRE_SHELF_CACHE_ENTRIES,
        clock = clock,
    )

    fun clearGenreCache() {
        genreDirectories.clear()
        genreShelves.clear()
    }

    internal suspend fun fetchGenreDirectory(accountToken: String, clientId: String): List<DiscoverGenre> {
        val scope = sha256Hex(accountToken)
        genreDirectories[scope]?.let { return it }
        val url = discoverUrl.newBuilder().addPathSegments("library/categories").build()
        return fetchAndParse(accountToken, clientId, url) { parseDiscoverGenres(it) }
            .also { genreDirectories[scope] = it }
    }

    internal suspend fun fetchGenreShelf(
        accountToken: String,
        clientId: String,
        slug: String,
        shelf: DiscoverGenreShelf,
    ): DiscoverShelfContents {
        val key = Triple(sha256Hex(accountToken), slug, shelf)
        genreShelves[key]?.let { return it }
        val url = discoverUrl.newBuilder()
            .addPathSegments("library/categories")
            .addPathSegment(slug)
            .addPathSegment(shelf.endpoint(slug))
            .build()
        return fetchAndParse(accountToken, clientId, url) { parseDiscoverGenreShelf(it, shelf) }
            .also { genreShelves[key] = it }
    }

    @OptIn(ExperimentalSerializationApi::class)
    internal suspend fun fetchTrendingGenreArt(accountToken: String, clientId: String, slug: String): List<String> {
        val url = discoverUrl.newBuilder()
            .addPathSegments("library/categories")
            .addPathSegment(slug)
            .addPathSegment("trending-$slug")
            .addQueryParameter("X-Plex-Container-Start", "0")
            .addQueryParameter("X-Plex-Container-Size", "10")
            .build()
        return fetchAndParse(accountToken, clientId, url, allowNotFound = true) { stream ->
            // Genre hubs can carry fields that the full title model cannot decode.
            val envelope = PlexJson.decodeFromStream<JsonElement>(stream) as? JsonObject
            val container = envelope?.get("MediaContainer") as? JsonObject
            val items = container?.get("Metadata") as? JsonArray ?: return@fetchAndParse emptyList()
            items.mapNotNull { entry ->
                val item = entry as? JsonObject ?: return@mapNotNull null
                val type = (item["type"] as? JsonPrimitive)?.content?.lowercase()
                if (type !in DISCOVER_TITLE_TYPES) return@mapNotNull null
                (item["art"] as? JsonPrimitive)?.content?.toHttpUrlOrNull()
            }
                .filter { art ->
                    art.isHttps && art.host in DISCOVER_ART_HOSTS &&
                        art.username.isEmpty() && art.password.isEmpty() &&
                        art.queryParameterNames.none { it.equals("X-Plex-Token", ignoreCase = true) }
                }
                .map(HttpUrl::toString)
        }
    }

    suspend fun fetchDiscoverRows(
        accountToken: String,
        clientId: String,
        maxHubs: Int = DEFAULT_MAX_HOME_HUBS,
    ): List<MediaRow> = coroutineScope {
        val selectedHubs = selectDiscoverHomeHubs(fetchHomeHubs(accountToken, clientId), maxHubs)
        if (selectedHubs.isEmpty()) return@coroutineScope emptyList()

        val permits = Semaphore(4)
        val results = selectedHubs.map { hub ->
            async {
                val title = hub.title?.trim().orEmpty()
                val rowId = hub.hubIdentifier?.takeIf { it.isNotBlank() }
                    ?: hub.key?.takeIf { it.isNotBlank() }
                    ?: title
                if (hub.metadata.isNotEmpty()) {
                    val items = hub.metadata
                        .filter { it.isDiscoverTitle() }
                        .map { it.toMediaItem(availability = MediaAvailability.NotInLibrary) }
                    Result.success(
                        items.takeIf { it.isNotEmpty() }?.let {
                            MediaRow(id = rowId, title = title, cardStyle = CardStyle.POSTER_2_3, items = it)
                        },
                    )
                } else {
                    val hubKey = hub.key ?: return@async Result.success(null)
                    permits.withPermit {
                        runCatchingNonCancellation {
                            val items = fetchHubItems(accountToken, clientId, hubKey)
                            items.takeIf { it.isNotEmpty() }?.let {
                                MediaRow(id = rowId, title = title, cardStyle = CardStyle.POSTER_2_3, items = it)
                            }
                        }
                    }
                }
            }
        }.awaitAll()

        if (results.all { it.isFailure }) {
            throw results.firstNotNullOf { it.exceptionOrNull() }
        }
        results.mapNotNull { it.getOrNull() }
    }

    /**
     * "More from this cast & crew" for a title (Casino and Raging Bull for GoodFellas). Plex's
     * metadata `related` endpoint and Discover `similarTitles` return little or unrelated free-streaming
     * titles, so this is the source that gives real recommendations, including ones not on the server.
     */
    suspend fun fetchRelated(
        accountToken: String,
        clientId: String,
        discoverRatingKey: String,
    ): List<MediaItem> {
        val id = discoverRatingKey.trim()
        if (id.isEmpty()) return emptyList()
        val url = discoverUrl.newBuilder()
            .addPathSegments("library/metadata")
            .addPathSegment(id)
            .addPathSegment("more-from-credits")
            .build()
        return fetchAndParse(accountToken, clientId, url, allowNotFound = true) { stream ->
            parseDiscoverItems(stream)
                .filter { it.discoverRatingKey != id }
                .distinctBy { it.guid?.takeIf(String::isNotBlank) ?: it.ratingKey }
        }
    }

    suspend fun fetchWatchlist(accountToken: String, clientId: String): List<MediaItem> =
        fetchWatchlistContents(accountToken, clientId).items

    internal suspend fun fetchWatchlistContents(accountToken: String, clientId: String): WatchlistContents {
        val collected = LinkedHashMap<String, MediaItem>()
        var start = 0
        var complete = false
        while (start < MAX_WATCHLIST_ITEMS) {
            val url = discoverUrl.newBuilder()
                .addPathSegments("library/sections/watchlist/all")
                .addQueryParameter("X-Plex-Container-Start", start.toString())
                .addQueryParameter("X-Plex-Container-Size", WATCHLIST_PAGE_SIZE.toString())
                .addQueryParameter("includeUserState", "1")
                .build()
            val page = fetchAndParse(accountToken, clientId, url) { parseWatchlistPage(it) }
            val previousCount = collected.size
            page.items.forEach { collected.putIfAbsent(it.discoverRatingKey ?: it.ratingKey, it) }
            val next = start + page.rawCount
            val total = page.totalSize
            val repeated = page.rawCount > 0 && collected.size == previousCount
            complete = page.valid && !repeated && (total != null && next == total ||
                total == null && page.rawCount < WATCHLIST_PAGE_SIZE)
            if (complete || page.rawCount <= 0 || repeated) break
            start = next
        }
        return WatchlistContents(orderSavedTitles(collected.values.take(MAX_WATCHLIST_ITEMS)), complete && collected.size <= MAX_WATCHLIST_ITEMS)
    }

    suspend fun addToWatchlist(
        accountToken: String,
        clientId: String,
        discoverRatingKey: String,
    ) {
        val id = discoverRatingKey.trim()
        require(id.isNotEmpty()) { "discoverRatingKey must not be blank" }
        if (dryRunWrite("PUT", "/actions/addToWatchlist", id)) return
        val url = discoverUrl.newBuilder()
            .addPathSegments("actions/addToWatchlist")
            .addQueryParameter("ratingKey", id)
            .build()
        sendPut(accountToken, clientId, url)
    }

    suspend fun removeFromWatchlist(
        accountToken: String,
        clientId: String,
        discoverRatingKey: String,
    ) {
        val id = discoverRatingKey.trim()
        require(id.isNotEmpty()) { "discoverRatingKey must not be blank" }
        if (dryRunWrite("PUT", "/actions/removeFromWatchlist", id)) return
        val url = discoverUrl.newBuilder()
            .addPathSegments("actions/removeFromWatchlist")
            .addQueryParameter("ratingKey", id)
            .build()
        sendPut(accountToken, clientId, url)
    }

    suspend fun fetchUserState(
        accountToken: String,
        clientId: String,
        discoverRatingKey: String,
    ): PlexUserStateDto? {
        val id = discoverRatingKey.trim()
        if (id.isEmpty()) return null
        val url = discoverUrl.newBuilder()
            .addPathSegments("library/metadata")
            .addPathSegment(id)
            .addPathSegment("userState")
            .build()
        return fetchAndParse(accountToken, clientId, url, allowNotFound = true) { parseUserState(it) }
    }

    private suspend fun <T> fetchAndParse(
        accountToken: String,
        clientId: String,
        url: HttpUrl,
        allowNotFound: Boolean = false,
        parse: (InputStream) -> T,
    ): T {
        return try {
            executeIdempotentGetWithRetry {
                val request = Request.Builder()
                    .url(url)
                    .get()
                    .addPlexHeaders(clientId = clientId, deviceName = deviceName, token = accountToken)
                    .build()
                httpClient.executeCancellable(request, callTimeoutMs = DISCOVER_CALL_TIMEOUT_MS) { response ->
                    if (allowNotFound && response.code == 404) {
                        return@executeCancellable parse(ByteArrayInputStream(EMPTY_JSON_BYTES))
                    }
                    if (!response.isSuccessful) {
                        throw PlexHttpException(
                            statusCode = response.code,
                            target = ApiTarget.DISCOVER,
                            message = "Plex Discover returned HTTP ${response.code} for ${url.encodedPath}",
                            path = url.encodedPath,
                            retryAfterSeconds = response.retryAfterSeconds(),
                        )
                    }
                    val stream = response.body?.byteStream() ?: ByteArrayInputStream(EMPTY_JSON_BYTES)
                    parse(stream)
                }
            }
        } catch (e: PlexHttpException) {
            if (e.statusCode == 401) {
                authRecovery?.handleAccountUnauthorized(clientId, accountToken)
            }
            throw e
        }
    }

    private suspend fun sendPut(
        accountToken: String,
        clientId: String,
        url: HttpUrl,
    ) {
        val request = Request.Builder()
            .url(url)
            .put(ByteArray(0).toRequestBody(null))
            .addPlexHeaders(clientId = clientId, deviceName = deviceName, token = accountToken)
            .build()
        try {
            httpClient.executeCancellable(request, callTimeoutMs = DISCOVER_CALL_TIMEOUT_MS) { response ->
                if (!response.isSuccessful) {
                    throw PlexHttpException(
                        statusCode = response.code,
                        target = ApiTarget.DISCOVER,
                        message = "Plex Discover returned HTTP ${response.code} for ${url.encodedPath}",
                        path = url.encodedPath,
                        retryAfterSeconds = response.retryAfterSeconds(),
                    )
                }
            }
        } catch (e: PlexHttpException) {
            if (e.statusCode == 401) {
                authRecovery?.handleAccountUnauthorized(clientId, accountToken)
            }
            throw e
        }
    }

    private fun resolveSafeUrl(base: HttpUrl, path: String): HttpUrl {
        val trimmed = path.trim()
        if (!trimmed.startsWith("/") || trimmed.startsWith("//")) {
            throw IOException("Refusing to follow non-relative Plex Discover path")
        }
        val resolved = base.resolve(trimmed)
            ?: throw IOException("Invalid Plex Discover path")
        if (resolved.scheme != base.scheme || resolved.host != base.host || resolved.port != base.port) {
            throw IOException("Refusing to send Plex token to unexpected host")
        }
        return resolved
    }

    companion object {
        private val EMPTY_JSON_BYTES = "{}".toByteArray()
        const val DISCOVER_BASE_URL = "https://discover.provider.plex.tv"
        const val METADATA_BASE_URL = "https://metadata.provider.plex.tv"
        const val DEFAULT_SEARCH_LIMIT = 20
        // Trending, Most watchlisted and Coming soon; the other Discover hubs are editorial filler.
        const val DEFAULT_MAX_HOME_HUBS = 3
        const val DEFAULT_HUB_PAGE_SIZE = 30
        const val WATCHLIST_PAGE_SIZE = 100
        const val MAX_WATCHLIST_ITEMS = 1_000
        const val DISCOVER_CALL_TIMEOUT_MS = 12_000L
        const val MAX_TRAILER_CACHE_ENTRIES = 200
        const val MAX_GENRE_SHELF_CACHE_ENTRIES = 24

        internal val PREFERRED_HOME_HUB_IDS = listOf(
            "home.trending-plex",
            "home.top_watchlisted",
            "home.coming-soon",
            "home.highly-anticipated-movies",
        )
    }
}

private data class WatchlistPage(
    val items: List<MediaItem>,
    val rawCount: Int,
    val totalSize: Int?,
    val valid: Boolean = true,
)

private fun extractWatchlistPage(container: PlexMediaContainerDto?): WatchlistPage {
    if (container == null) return WatchlistPage(emptyList(), 0, null, valid = false)
    val rawItems = if (container.metadata.isNotEmpty()) {
        container.metadata
    } else {
        container.hubs.flatMap { it.metadata }
    }
    val items = rawItems
        .filter { it.isDiscoverTitle() }
        .map { it.toMediaItem(availability = MediaAvailability.Unknown, onWatchlist = true) }
    val rawCount = container.size ?: rawItems.size
    return WatchlistPage(items = items, rawCount = rawCount, totalSize = container.totalSize)
}

@OptIn(ExperimentalSerializationApi::class)
private fun parseWatchlistPage(stream: InputStream): WatchlistPage =
    extractWatchlistPage(PlexJson.decodeFromStream(PlexMediaContainerEnvelope.serializer(), stream).mediaContainer)

private val DISCOVER_TITLE_TYPES = setOf("movie", "show")
private val DISCOVER_ART_HOSTS = setOf("metadata-static.plex.tv", "image.tmdb.org")
private val DISCOVER_GENRE_SLUGS = setOf(
    "action", "animation", "anime", "comedy", "crime", "documentary", "drama", "family", "horror", "music",
    "news", "reality", "romance", "sci-fi-and-fantasy", "thriller", "war", "western",
)
private val GENRE_WHITESPACE = Regex("\\s+")
private val EXCLUDED_HUB_TYPES = setOf("clip", "directory")
private val EXCLUDED_HUB_STYLES = setOf("button", "availabilityPlatforms")

internal fun discoverGenreSlug(title: String): String? {
    val slug = title.lowercase().replace("&", " and ").trim().replace(GENRE_WHITESPACE, "-")
    return when (slug) {
        "adventure" -> "action"
        "science-fiction", "sci-fi", "fantasy" -> "sci-fi-and-fantasy"
        "mystery", "suspense" -> "thriller"
        "kids", "children" -> "family"
        "musical" -> "music"
        "reality-tv" -> "reality"
        else -> slug.takeIf { it in DISCOVER_GENRE_SLUGS }
    }
}

private fun PlexMetadataDto.isDiscoverTitle(): Boolean =
    ratingKey.isNotBlank() &&
        title.isNotBlank() &&
        type.lowercase() in DISCOVER_TITLE_TYPES

private fun PlexHubDto.isMediaHub(): Boolean {
    if (title.isNullOrBlank()) return false
    if (type?.lowercase() in EXCLUDED_HUB_TYPES) return false
    if (style in EXCLUDED_HUB_STYLES) return false
    return metadata.isNotEmpty() || !key.isNullOrBlank()
}

internal fun selectDiscoverHomeHubs(
    hubs: List<PlexHubDto>,
    maxHubs: Int = PlexDiscoverApi.DEFAULT_MAX_HOME_HUBS,
): List<PlexHubDto> {
    val eligible = hubs.filter { it.isMediaHub() }
    val preferredRank = PlexDiscoverApi.PREFERRED_HOME_HUB_IDS
        .withIndex()
        .associate { (index, id) -> id to index }
    val ordered = eligible.withIndex()
        .sortedWith(
            compareBy<IndexedValue<PlexHubDto>>(
                { preferredRank[it.value.hubIdentifier] ?: Int.MAX_VALUE },
                { it.index },
            ),
        )
        .map { it.value }
    return ordered.take(maxHubs.coerceAtLeast(0))
}

private fun extractDiscoverSearch(container: PlexMediaContainerDto?): List<MediaItem> {
    if (container == null) return emptyList()
    return container.searchResults
        .flatMap { it.results }
        .mapNotNull { it.metadata }
        .filter { it.isDiscoverTitle() }
        .map { it.toMediaItem(availability = MediaAvailability.NotInLibrary) }
}

fun parseDiscoverSearch(json: String): List<MediaItem> =
    extractDiscoverSearch(PlexJson.decodeFromString(PlexMediaContainerEnvelope.serializer(), json).mediaContainer)

@OptIn(ExperimentalSerializationApi::class)
fun parseDiscoverSearch(stream: InputStream): List<MediaItem> =
    extractDiscoverSearch(PlexJson.decodeFromStream(PlexMediaContainerEnvelope.serializer(), stream).mediaContainer)

fun parseDiscoverHubs(json: String): List<PlexHubDto> =
    PlexJson.decodeFromString(PlexMediaContainerEnvelope.serializer(), json).mediaContainer?.hubs.orEmpty()

@OptIn(ExperimentalSerializationApi::class)
fun parseDiscoverHubs(stream: InputStream): List<PlexHubDto> =
    PlexJson.decodeFromStream(PlexMediaContainerEnvelope.serializer(), stream).mediaContainer?.hubs.orEmpty()

fun parseDiscoverItems(json: String, onWatchlist: Boolean = false): List<MediaItem> =
    parseMetadataContainer(json)
        .filter { it.isDiscoverTitle() }
        .map { it.toMediaItem(availability = MediaAvailability.NotInLibrary, onWatchlist = onWatchlist) }

fun parseDiscoverItems(stream: InputStream, onWatchlist: Boolean = false): List<MediaItem> =
    parseMetadataContainer(stream)
        .filter { it.isDiscoverTitle() }
        .map { it.toMediaItem(availability = MediaAvailability.NotInLibrary, onWatchlist = onWatchlist) }

fun parseUserState(json: String): PlexUserStateDto? =
    PlexJson.decodeFromString(PlexMediaContainerEnvelope.serializer(), json).mediaContainer
        ?.userStates?.firstOrNull { it.ratingKey.isNotBlank() }

@OptIn(ExperimentalSerializationApi::class)
fun parseUserState(stream: InputStream): PlexUserStateDto? =
    PlexJson.decodeFromStream(PlexMediaContainerEnvelope.serializer(), stream).mediaContainer
        ?.userStates?.firstOrNull { it.ratingKey.isNotBlank() }

private inline fun <T> runCatchingNonCancellation(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }

/** Genre shelves refresh like Discover rows instead of living until the process dies. */
internal const val GENRE_CACHE_TTL_MS = 10 * 60 * 1_000L

internal class ExpiringCache<K, V>(
    private val ttlMs: Long,
    private val maxEntries: Int = Int.MAX_VALUE,
    private val clock: () -> Long,
) {
    private val entries = object : LinkedHashMap<K, Pair<V, Long>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, Pair<V, Long>>): Boolean =
            size > maxEntries
    }

    @Synchronized
    operator fun get(key: K): V? = entries[key]?.takeIf { clock() - it.second < ttlMs }?.first

    @Synchronized
    operator fun set(key: K, value: V) {
        val now = clock()
        entries.values.removeAll { now - it.second >= ttlMs }
        entries[key] = value to now
    }

    @Synchronized
    fun clear() = entries.clear()
}
