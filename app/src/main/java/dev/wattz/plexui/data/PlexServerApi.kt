package dev.wattz.plexui.data

import dev.wattz.plexui.data.tmdb.SectionTmdbIndex
import dev.wattz.plexui.data.tmdb.parseSectionTmdbIndex

import dev.wattz.plexui.data.PlexClientHeaders.addPlexHeaders
import dev.wattz.plexui.ui.TitleEntry
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream

private const val CONTINUE_WATCHING_HUB = "/hubs/continueWatching"
private const val ON_DECK_HUB = "/library/onDeck"

class PlexServerApi(
    private val httpClient: OkHttpClient,
    private val deviceName: String,
    private val connectionManager: ServerConnectionManager? = null,
    private val authRecovery: AuthRecoveryCoordinator? = null,
    private val dryRunWrite: (String, String, String) -> Boolean = { _, _, _ -> false },
) {
    suspend fun fetchHomeRows(server: SelectedServer, clientId: String): List<MediaRow> =
        withServer(server, clientId) { activeServer ->
            coroutineScope {
                val continueWatchingDeferred = async {
                    fetchHomeHub(activeServer, clientId, CONTINUE_WATCHING_HUB)
                }
                val recentlyAddedDeferred = async {
                    fetchHomeHub(activeServer, clientId, "/library/recentlyAdded")
                }

                val cwResult = runCatchingNonCancellation { continueWatchingDeferred.await() }
                val recentResult = runCatchingNonCancellation { recentlyAddedDeferred.await() }

                val cwItemsFromHub = cwResult.getOrNull().orEmpty()
                val onDeckResult = if (cwItemsFromHub.isEmpty()) {
                    runCatchingNonCancellation {
                        fetchHomeHub(activeServer, clientId, ON_DECK_HUB)
                    }
                } else {
                    Result.success(emptyList())
                }

                if (cwResult.isFailure && onDeckResult.isFailure && recentResult.isFailure) {
                    throw cwResult.exceptionOrNull()
                        ?: onDeckResult.exceptionOrNull()
                        ?: recentResult.exceptionOrNull()
                        ?: IOException("Unable to load library from ${activeServer.name}")
                }

                val allOnDeck = onDeckResult.getOrDefault(emptyList())
                val continueWatchingItems = cwItemsFromHub.ifEmpty { allOnDeck }
                // Plex's Continue Watching hub already includes on-deck items; don't show them twice.
                val shownKeys = continueWatchingItems.mapTo(HashSet()) { it.ratingKey }
                val onDeckItems = allOnDeck.filterNot { it.ratingKey in shownKeys }
                val recentlyAddedItems = filterVideoMediaItems(recentResult.getOrDefault(emptyList()))

                buildList {
                    continueWatchingRow(continueWatchingItems)?.let(::add)
                    if (onDeckItems.isNotEmpty()) {
                        add(
                            MediaRow(
                                id = ROW_ON_DECK,
                                title = "On Deck",
                                cardStyle = CardStyle.POSTER_2_3,
                                items = onDeckItems,
                            ),
                        )
                    }
                    if (recentlyAddedItems.isNotEmpty()) {
                        add(
                            MediaRow(
                                id = ROW_RECENTLY_ADDED,
                                title = "Recently Added",
                                cardStyle = CardStyle.POSTER_2_3,
                                items = recentlyAddedItems,
                            ),
                        )
                    }
                }
            }
        }

    suspend fun fetchContinueWatching(server: SelectedServer, clientId: String): MediaRow? =
        withServer(server, clientId) { activeServer ->
            val items = fetchHomeHub(activeServer, clientId, CONTINUE_WATCHING_HUB).ifEmpty {
                fetchHomeHub(activeServer, clientId, ON_DECK_HUB)
            }
            continueWatchingRow(items)
        }

    private suspend fun fetchHomeHub(server: SelectedServer, clientId: String, path: String): List<MediaItem> =
        fetchContainer(
            server,
            clientId,
            "$path?X-Plex-Container-Start=0&X-Plex-Container-Size=$HOME_HUB_PAGE_SIZE",
            allowNotFound = true,
            callTimeoutMs = FAST_CALL_TIMEOUT_MS,
        )

    private fun continueWatchingRow(items: List<MediaItem>): MediaRow? =
        items.takeIf { it.isNotEmpty() }?.let {
            MediaRow(ROW_CONTINUE_WATCHING, "Continue Watching", CardStyle.LANDSCAPE_16_9, it)
        }

    internal suspend fun fetchDetail(
        server: SelectedServer,
        clientId: String,
        ratingKey: String,
    ): PlexDetail = withServer(server, clientId) { activeServer ->
        val selected = fetchMetadata(activeServer, clientId, ratingKey, includeOnDeck = true)
        val showKey = entryForMetadata(selected)?.takeIf { it.key != ratingKey }?.key
        val header = showKey?.let { fetchShowHeader(activeServer, clientId, it) }
            ?: ShowHeader(selected, selected.onDeckEpisode)
        val seasons = if (header.metadata.isShow) {
            fetchShowEpisodes(activeServer, clientId, header.metadata.ratingKey)
        } else emptyList()
        PlexDetail(header.metadata, seasons, header.onDeckEpisode)
    }

    /** Normalizes a library item to its title route and preserves selected child keys. */
    suspend fun resolveEntry(server: SelectedServer, clientId: String, anyKey: String): TitleEntry {
        val metadata = fetchMetadata(server, clientId, anyKey)
        entryForMetadata(metadata)?.let { return it }
        if (metadata.isEpisode) {
            val seasonKey = metadata.parentRatingKey?.takeIf { it.isNotBlank() }
            if (seasonKey != null) {
                val season = fetchMetadata(server, clientId, seasonKey)
                val showKey = season.parentRatingKey?.takeIf { it.isNotBlank() }
                if (showKey != null) return TitleEntry(showKey, seasonKey, metadata.ratingKey)
            }
        }
        throw IOException("Plex did not return this item's title key")
    }

    /** One metadata request for the title and its On Deck entry. */
    suspend fun fetchShowHeader(server: SelectedServer, clientId: String, showKey: String): ShowHeader {
        val metadata = fetchMetadata(server, clientId, showKey, includeOnDeck = true)
        val next = metadata.onDeckEpisode
        val showLogo = metadata.images.filter { it.type == "clearLogo" }
        val onDeck = if (next != null && showLogo.isNotEmpty()) {
            next.copy(images = next.images.filterNot { it.type == "clearLogo" } + showLogo)
        } else next
        return ShowHeader(metadata, onDeck)
    }

    /** Seasons and allLeaves are requested in parallel. An unavailable allLeaves falls back to children. */
    internal suspend fun fetchShowEpisodes(
        server: SelectedServer,
        clientId: String,
        showKey: String,
    ): List<PlexSeason> = withServer(server, clientId) { activeServer ->
        coroutineScope {
            val seasonsDeferred = async { fetchChildren(activeServer, clientId, showKey, "season") }
            val leavesDeferred = async {
                runCatchingNonCancellation { fetchAllLeaves(activeServer, clientId, showKey) }
            }
            val seasons = seasonsDeferred.await()
            if (seasons.isEmpty()) {
                leavesDeferred.cancel()
                return@coroutineScope emptyList()
            }
            val leaves = leavesDeferred.await().getOrNull().orEmpty()
            if (leaves.isNotEmpty()) return@coroutineScope assembleSeasonsFromLeaves(seasons, leaves)

            val permits = Semaphore(4)
            seasons.map { season ->
                async {
                    permits.withPermit {
                        val episodes = fetchChildren(activeServer, clientId, season.ratingKey, "episode")
                            .map { it.copy(parentIndex = it.parentIndex ?: season.index) }
                        PlexSeason(season, episodes)
                    }
                }
            }.awaitAll()
        }
    }

    suspend fun fetchMetadata(
        server: SelectedServer,
        clientId: String,
        ratingKey: String,
        includeOnDeck: Boolean = false,
        includePlaybackDetails: Boolean = false,
    ): PlexMetadataDto = withServer(server, clientId) { activeServer ->
        val builder = activeServer.endpoint("library/metadata")
            .addPathSegment(ratingKey)
        if (includeOnDeck) {
            builder.addQueryParameter("includeOnDeck", "1")
        }
        if (includePlaybackDetails) {
            builder.addQueryParameter("includeMarkers", "1").addQueryParameter("includeChapters", "1")
        }
        val url = builder.build()
        fetchAndParse(activeServer, clientId, url) { body ->
            parseMetadataContainer(body).firstOrNull { it.ratingKey == ratingKey }
                ?: throw IOException("Plex did not return this item's metadata")
        }
    }

    internal suspend fun fetchNextEpisode(
        server: SelectedServer,
        clientId: String,
        episode: PlexMetadataDto,
    ): PlexMetadataDto? = withServer(server, clientId) { activeServer ->
        val seasonKey = episode.parentRatingKey?.takeIf { it.isNotBlank() }
        val showKey = episode.grandparentRatingKey?.takeIf { it.isNotBlank() }
        suspend fun nextInSeason(key: String, seasonNumber: Int?): PlexMetadataDto? {
            val episodes = fetchChildren(activeServer, clientId, key, "episode")
            val index = episodes.indexOfFirst { it.ratingKey == episode.ratingKey }
            val next = if (index >= 0) episodes.getOrNull(index + 1) else null
            return next?.copy(parentIndex = next.parentIndex ?: seasonNumber)
        }

        if (seasonKey != null) nextInSeason(seasonKey, episode.parentIndex)?.let { return@withServer it }
        if (showKey == null) return@withServer null
        val seasons = fetchChildren(activeServer, clientId, showKey, "season")
        val index = seasons.indexOfFirst { season ->
            season.ratingKey == seasonKey || (episode.parentIndex != null && season.index == episode.parentIndex)
        }
        if (index < 0) return@withServer null
        if (seasonKey == null) {
            val season = seasons[index]
            nextInSeason(season.ratingKey, season.index)?.let { return@withServer it }
        }
        for (season in seasons.drop(index + 1)) {
            val next = fetchChildren(activeServer, clientId, season.ratingKey, "episode").firstOrNull()
            if (next != null) return@withServer next.copy(parentIndex = next.parentIndex ?: season.index)
        }
        null
    }

    private suspend fun fetchAllLeaves(
        server: SelectedServer,
        clientId: String,
        showRatingKey: String,
    ): List<PlexMetadataDto> {
        val url = server.endpoint("library/metadata")
            .addPathSegment(showRatingKey)
            .addPathSegment("allLeaves")
            .build()
        return fetchAndParse(server, clientId, url, allowNotFound = true) { body ->
            parseMetadataContainer(body).filter { it.type == "episode" }
        }
    }

    private suspend fun fetchChildren(
        server: SelectedServer,
        clientId: String,
        ratingKey: String,
        type: String,
    ): List<PlexMetadataDto> {
        val url = server.endpoint("library/metadata")
            .addPathSegment(ratingKey)
            .addPathSegment("children")
            .build()
        return fetchAndParse(server, clientId, url) { body ->
            parseMetadataContainer(body)
                .filter { it.type == type }
                .sortedBy { it.index ?: Int.MAX_VALUE }
        }
    }

    suspend fun fetchSections(
        server: SelectedServer,
        clientId: String,
    ): List<LibrarySection> = withServer(server, clientId) { activeServer ->
        val url = activeServer.endpoint("library/sections").build()
        fetchAndParse(activeServer, clientId, url, callTimeoutMs = FAST_CALL_TIMEOUT_MS) { body ->
            parseLibrarySections(body)
        }
    }

    suspend fun fetchGenres(
        server: SelectedServer,
        clientId: String,
        sectionId: String,
    ): List<LibraryGenre> = withServer(server, clientId) { activeServer ->
        val url = activeServer.endpoint("library/sections")
            .addPathSegment(sectionId)
            .addPathSegment("genre")
            .build()
        fetchAndParse(activeServer, clientId, url, callTimeoutMs = FAST_CALL_TIMEOUT_MS) { body ->
            parseLibraryGenres(body)
        }
    }

    internal suspend fun fetchGenreArt(
        server: SelectedServer,
        clientId: String,
        sectionId: String,
        genreId: String,
    ): List<String> = withServer(server, clientId) { activeServer ->
        val url = activeServer.endpoint("library/sections")
            .addPathSegment(sectionId)
            .addPathSegment("all")
            .addQueryParameter("genre", genreId)
            .addQueryParameter("sort", "audienceRating:desc")
            .addQueryParameter("X-Plex-Container-Start", "0")
            .addQueryParameter("X-Plex-Container-Size", "3")
            .build()
        fetchAndParse(activeServer, clientId, url, callTimeoutMs = FAST_CALL_TIMEOUT_MS) { body ->
            parseMetadataContainer(body).mapNotNull { item ->
                item.art?.takeIf { it.isNotBlank() } ?: item.thumb?.takeIf { it.isNotBlank() }
            }
        }
    }

    /** Played movies or shows in a section, most recent first (partly played ones included). */
    internal suspend fun fetchWatchHistory(
        server: SelectedServer,
        clientId: String,
        sectionId: String,
    ): List<WatchedTitle> = withServer(server, clientId) { activeServer ->
        val url = activeServer.endpoint("library/sections")
            .addPathSegment(sectionId)
            .addPathSegment("all")
            .addQueryParameter("sort", "lastViewedAt:desc")
            .addQueryParameter("lastViewedAt>>", "0")
            .addQueryParameter("X-Plex-Container-Start", "0")
            .addQueryParameter("X-Plex-Container-Size", WATCH_HISTORY_PAGE_SIZE.toString())
            .build()
        fetchAndParse(activeServer, clientId, url, callTimeoutMs = FAST_CALL_TIMEOUT_MS) { parseWatchHistory(it) }
    }

    /** Unwatched titles in a genre, best audience rating first. */
    internal suspend fun fetchUnwatchedInGenre(
        server: SelectedServer,
        clientId: String,
        sectionId: String,
        genreIds: List<String>,
        limit: Int = RECOMMENDATION_ROW_SIZE,
    ): List<MediaItem> = withServer(server, clientId) { activeServer ->
        val url = activeServer.endpoint("library/sections")
            .addPathSegment(sectionId)
            .addPathSegment("all")
            .addQueryParameter("genre", genreIds.joinToString(","))
            .addQueryParameter("unwatched", "1")
            .addQueryParameter("sort", "audienceRating:desc")
            .addQueryParameter("X-Plex-Container-Start", "0")
            .addQueryParameter("X-Plex-Container-Size", limit.toString())
            .build()
        fetchAndParse(activeServer, clientId, url, callTimeoutMs = FAST_CALL_TIMEOUT_MS) { parseMediaContainer(it) }
    }

    suspend fun fetchSectionItems(
        server: SelectedServer,
        clientId: String,
        sectionId: String,
        genreId: String? = null,
        sort: String = "addedAt:desc",
    ): List<MediaItem> = withServer(server, clientId) { activeServer ->
        val builder = activeServer.endpoint("library/sections")
            .addPathSegment(sectionId)
            .addPathSegment("all")
        if (!genreId.isNullOrBlank()) {
            builder.addQueryParameter("genre", genreId)
        }
        if (sort.isNotBlank()) {
            builder.addQueryParameter("sort", sort)
        }
        fetchAndParse(activeServer, clientId, builder.build()) { body ->
            parseMediaContainer(body)
        }
    }

    suspend fun fetchLibraryPage(
        server: SelectedServer,
        clientId: String,
        sectionId: String,
        query: LibraryQuery = LibraryQuery(),
        offset: Int = 0,
        limit: Int = 60,
        seenKeys: Set<String> = emptySet(),
    ): LibraryPage = withServer(server, clientId) { activeServer ->
        val url = activeServer.endpoint("library/sections").addPathSegment(sectionId)
            .addPathSegment("all").applyLibraryQuery(query).build()
        fetchPage(activeServer, clientId, url, offset, limit, seenKeys)
    }

    suspend fun fetchFirstCharacters(
        server: SelectedServer,
        clientId: String,
        sectionId: String,
        query: LibraryQuery = LibraryQuery(),
    ): List<FirstCharacter> = withServer(server, clientId) { activeServer ->
        if (query.sort != LibrarySort.Title) return@withServer emptyList()
        val url = activeServer.endpoint("library/sections").addPathSegment(sectionId)
            .addPathSegment("firstCharacter").applyLibraryQuery(query).build()
        fetchAndParse(activeServer, clientId, url) { parseFirstCharacters(it) }
    }

    suspend fun fetchCollections(server: SelectedServer, clientId: String, sectionId: String): List<MediaItem> =
        withServer(server, clientId) { activeServer ->
            val url = activeServer.endpoint("library/sections").addPathSegment(sectionId)
                .addPathSegment("collections").build()
            fetchAndParse(activeServer, clientId, url) { parseMediaContainer(it) }
        }

    suspend fun fetchCollectionPage(
        server: SelectedServer,
        clientId: String,
        collectionKey: String,
        offset: Int = 0,
        limit: Int = 60,
        seenKeys: Set<String> = emptySet(),
    ): LibraryPage = withServer(server, clientId) { activeServer ->
        val url = activeServer.endpoint("library/collections").addPathSegment(collectionKey)
            .addPathSegment("children").build()
        fetchPage(activeServer, clientId, url, offset, limit, seenKeys)
    }

    private suspend fun fetchPage(
        server: SelectedServer,
        clientId: String,
        url: HttpUrl,
        offset: Int,
        limit: Int,
        seenKeys: Set<String>,
    ): LibraryPage {
        require(offset >= 0 && limit in 1..200)
        val headers = mapOf("X-Plex-Container-Start" to offset.toString(), "X-Plex-Container-Size" to limit.toString())
        return fetchAndParse(server, clientId, url, headers = headers) { parseLibraryPage(it, offset, limit, seenKeys) }
    }

    suspend fun searchLibrary(
        server: SelectedServer,
        clientId: String,
        query: String,
        limit: Int = DEFAULT_SEARCH_LIMIT,
    ): List<MediaItem> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()
        return withServer(server, clientId) { activeServer ->
            val url = activeServer.endpoint("hubs/search")
                .addQueryParameter("query", trimmed)
                .addQueryParameter("limit", limit.toString())
                .build()
            fetchAndParse(activeServer, clientId, url, callTimeoutMs = FAST_CALL_TIMEOUT_MS) { body ->
                parseLibrarySearchHubs(body)
            }
        }
    }

    suspend fun fetchSectionGuidIndex(
        server: SelectedServer,
        clientId: String,
        sectionId: String,
    ): Map<String, LibraryIndexEntry> = fetchSectionIndex(server, clientId, sectionId).entries

    internal suspend fun fetchSectionIndex(
        server: SelectedServer,
        clientId: String,
        sectionId: String,
    ): SectionIndex = withServer(server, clientId) { activeServer ->
        val url = activeServer.endpoint("library/sections")
            .addPathSegment(sectionId)
            .addPathSegment("all")
            .addQueryParameter("excludeElements", INDEX_EXCLUDE_ELEMENTS)
            .addQueryParameter("excludeFields", INDEX_EXCLUDE_FIELDS)
            .build()
        executeIdempotentGetWithRetry {
            val request = serverRequest(activeServer, clientId, url)
            httpClient.executeCancellable(request, callTimeoutMs = INDEX_CALL_TIMEOUT_MS) { response ->
                if (!response.isSuccessful) {
                    throw PlexHttpException(
                        statusCode = response.code,
                        target = ApiTarget.SERVER,
                        message = "Plex returned HTTP ${response.code} for ${url.encodedPath}",
                        path = url.encodedPath,
                        retryAfterSeconds = response.retryAfterSeconds(),
                    )
                }
                val body = response.body ?: return@executeCancellable SectionIndex(emptyMap(), false)
                parseSectionIndex(body.byteStream())
            }
        }
    }

    /** TMDB id to ratingKey for one section, read from each title's external guids. */
    internal suspend fun fetchSectionTmdbIndex(
        server: SelectedServer,
        clientId: String,
        sectionId: String,
    ): SectionTmdbIndex = withServer(server, clientId) { activeServer ->
        val url = activeServer.endpoint("library/sections")
            .addPathSegment(sectionId)
            .addPathSegment("all")
            .addQueryParameter("includeGuids", "1")
            .addQueryParameter("excludeElements", INDEX_EXCLUDE_ELEMENTS.split(',').filter { it != "Guid" }.joinToString(","))
            .addQueryParameter("excludeFields", INDEX_EXCLUDE_FIELDS)
            .build()
        executeIdempotentGetWithRetry {
            val request = serverRequest(activeServer, clientId, url)
            httpClient.executeCancellable(request, callTimeoutMs = INDEX_CALL_TIMEOUT_MS) { response ->
                if (!response.isSuccessful) {
                    throw PlexHttpException(
                        statusCode = response.code,
                        target = ApiTarget.SERVER,
                        message = "Plex returned HTTP ${response.code} for ${url.encodedPath}",
                        path = url.encodedPath,
                        retryAfterSeconds = response.retryAfterSeconds(),
                    )
                }
                val body = response.body ?: return@executeCancellable SectionTmdbIndex(emptyMap(), false)
                parseSectionTmdbIndex(body.byteStream())
            }
        }
    }

    /** Titles on the server that Plex considers similar to [ratingKey] (a movie or show). */
    suspend fun fetchSimilar(server: SelectedServer, clientId: String, ratingKey: String): List<MediaItem> =
        withServer(server, clientId) { activeServer ->
            fetchContainer(
                activeServer,
                clientId,
                "/library/metadata/${ratingKey.trim()}/similar?count=20",
                allowNotFound = true,
                callTimeoutMs = FAST_CALL_TIMEOUT_MS,
            )
        }

    suspend fun findByGuid(
        server: SelectedServer,
        clientId: String,
        guid: String,
    ): LibraryIndexEntry? {
        val normalized = guid.trim()
        if (normalized.isEmpty()) return null
        return withServer(server, clientId) { activeServer ->
            val url = activeServer.endpoint("library/all")
                .addQueryParameter("guid", normalized)
                .build()
            fetchAndParse(activeServer, clientId, url, allowNotFound = true, callTimeoutMs = FAST_CALL_TIMEOUT_MS) { body ->
                val index = parseLibraryGuidIndex(body)
                index[normalized] ?: index.values.firstOrNull()
            }
        }
    }

    suspend fun setWatched(
        server: SelectedServer,
        clientId: String,
        ratingKey: String,
        watched: Boolean,
    ) {
        val action = if (watched) "/:/scrobble" else "/:/unscrobble"
        if (dryRunWrite("GET", action, ratingKey)) return
        withServer(server, clientId) { activeServer ->
            val url = activeServer.endpoint(action.trimStart('/'))
                .addQueryParameter("key", ratingKey)
                .addQueryParameter("identifier", "com.plexapp.plugins.library")
                .build()
            sendPlaybackRequest(serverRequest(activeServer, clientId, url))
        }
    }

    suspend fun removeFromContinueWatching(server: SelectedServer, clientId: String, ratingKey: String) {
        val path = "/actions/removeFromContinueWatching"
        if (dryRunWrite("PUT", path, ratingKey)) return
        val activeServer = connectionManager?.currentServerFor(server) ?: server
        val url = activeServer.endpoint(path.trimStart('/')).addQueryParameter("ratingKey", ratingKey).build()
        val request = serverRequest(activeServer, clientId, url).newBuilder()
            .put(ByteArray(0).toRequestBody(null)).build()
        sendPlaybackRequest(request)
    }

    internal suspend fun reportTimeline(
        server: SelectedServer,
        clientId: String,
        sessionId: String,
        ratingKey: String,
        state: TimelineState,
        positionMs: Long,
        durationMs: Long,
    ) {
        if (state == TimelineState.STOPPED && durationMs > 0 && positionMs == durationMs &&
            dryRunWrite("GET", "/:/timeline", ratingKey)
        ) return
        withServer(server, clientId) { active ->
            sendPlaybackRequest(
                timelineRequest(active, clientId, deviceName, sessionId, ratingKey, state, positionMs, durationMs),
            )
        }
    }

    internal suspend fun selectStream(
        server: SelectedServer,
        clientId: String,
        partId: Long,
        streamType: Int,
        streamId: Long,
    ) {
        val path = "/library/parts/$partId"
        if (dryRunWrite("PUT", path, partId.toString())) return
        withServer(server, clientId) { active ->
            val parameter = if (streamType == 2) "audioStreamID" else "subtitleStreamID"
            val url = active.endpoint(path.trimStart('/'))
                .addQueryParameter(parameter, streamId.toString())
                .build()
            val request = serverRequest(active, clientId, url).newBuilder()
                .put(ByteArray(0).toRequestBody(null))
                .build()
            sendPlaybackRequest(request)
        }
    }

    internal suspend fun primeTranscode(
        server: SelectedServer,
        clientId: String,
        ratingKey: String,
        positionMs: Long,
        sessionId: String,
        quality: PlaybackQuality,
        burnSubtitles: Boolean,
    ): TranscodeDecision = withServer(server, clientId) { active ->
        val url = transcodeUrl(
            active, clientId, ratingKey, positionMs, sessionId, quality, burnSubtitles,
            decision = true, deviceName = deviceName,
        )
        val request = serverRequest(active, clientId, url).newBuilder()
            .header("X-Plex-Session-Identifier", sessionId)
            .build()
        readPlaybackResponse(request, timeoutSeconds = 15) { response ->
            if (!response.isSuccessful) throw PlaybackRequestException(response.code)
            parseApprovedDecision(response.body?.byteStream() ?: ByteArrayInputStream(EMPTY_JSON_BYTES))
        }
    }

    internal suspend fun stopTranscode(server: SelectedServer, clientId: String, sessionId: String) {
        transcodeSessionRequest(server, clientId, sessionId, "stop", allowExpired = true)
    }

    internal suspend fun pingTranscode(server: SelectedServer, clientId: String, sessionId: String) {
        transcodeSessionRequest(server, clientId, sessionId, "ping")
    }

    private suspend fun transcodeSessionRequest(
        server: SelectedServer,
        clientId: String,
        sessionId: String,
        route: String,
        allowExpired: Boolean = false,
    ) = withServer(server, clientId) { active ->
        val url = active.endpoint("video/:/transcode/universal/$route")
            .addQueryParameter("session", sessionId)
            .build()
        val request = serverRequest(active, clientId, url).newBuilder()
            .header("X-Plex-Session-Identifier", sessionId)
            .build()
        sendPlaybackRequest(request, allowExpired = allowExpired)
    }

    private suspend fun sendPlaybackRequest(
        request: Request,
        timeoutSeconds: Long = 5,
        allowExpired: Boolean = false,
    ) = readPlaybackResponse(request, timeoutSeconds) { response ->
        if (!response.isSuccessful && !(allowExpired && response.code in listOf(404, 410))) {
            throw PlaybackRequestException(response.code)
        }
    }

    private suspend fun <T> readPlaybackResponse(
        request: Request,
        timeoutSeconds: Long,
        read: (Response) -> T,
    ): T = httpClient.executeCancellable(request, callTimeoutMs = timeoutSeconds * 1_000, parse = read)

    internal suspend fun currentServerFor(server: SelectedServer): SelectedServer =
        connectionManager?.currentServerFor(server) ?: server

    internal suspend fun requestOnlineSubtitles(
        server: SelectedServer,
        clientId: String,
        ratingKey: String,
        language: String? = null,
        subtitleKey: String? = null,
    ): String = withServer(server, clientId) { active ->
        val url = active.endpoint("library/metadata").addPathSegment(ratingKey).addPathSegment("subtitles")
        if (language != null) {
            url.addQueryParameter("language", language)
                .addQueryParameter("hearingImpaired", "0").addQueryParameter("forced", "0")
        }
        if (subtitleKey != null) url.addQueryParameter("key", subtitleKey)
        val request = serverRequest(active, clientId, url.build()).newBuilder().apply {
            if (subtitleKey != null) put(ByteArray(0).toRequestBody())
        }.build()
        readPlaybackResponse(request, timeoutSeconds = 12) { response ->
            if (!response.isSuccessful) throw PlaybackRequestException(response.code)
            if (subtitleKey == null) response.body?.string().orEmpty() else ""
        }
    }

    private suspend fun <T> withServer(
        server: SelectedServer,
        clientId: String,
        block: suspend (SelectedServer) -> T,
    ): T {
        val manager = connectionManager
        if (manager != null) {
            return manager.executeWithFailover(server, clientId, block)
        }
        return try {
            block(server)
        } catch (e: PlexHttpException) {
            if (e.statusCode == 401 && e.target == ApiTarget.SERVER && authRecovery != null) {
                val refreshed = authRecovery.handleServerUnauthorized(server, clientId)
                if (refreshed != null) {
                    return block(refreshed)
                }
            }
            throw e
        }
    }

    private suspend fun fetchContainer(
        server: SelectedServer,
        clientId: String,
        path: String,
        allowNotFound: Boolean,
        callTimeoutMs: Long? = null,
    ): List<MediaItem> {
        val url = "${server.baseUrl.trimEnd('/')}$path".toHttpUrl()
        return fetchAndParse(server, clientId, url, allowNotFound, callTimeoutMs) { body ->
            parseMediaContainer(body)
        }
    }

    private suspend fun <T> fetchAndParse(
        server: SelectedServer,
        clientId: String,
        url: HttpUrl,
        allowNotFound: Boolean = false,
        callTimeoutMs: Long? = DEFAULT_CALL_TIMEOUT_MS,
        headers: Map<String, String> = emptyMap(),
        parse: (InputStream) -> T,
    ): T = executeIdempotentGetWithRetry {
        val request = serverRequest(server, clientId, url).newBuilder().apply {
            headers.forEach { (name, value) -> header(name, value) }
        }.build()
        httpClient.executeCancellable(request, callTimeoutMs = callTimeoutMs) { response ->
            if (allowNotFound && response.code == 404) {
                return@executeCancellable parse(ByteArrayInputStream(EMPTY_JSON_BYTES))
            }
            if (!response.isSuccessful) {
                throw PlexHttpException(
                    statusCode = response.code,
                    target = ApiTarget.SERVER,
                    message = "Plex returned HTTP ${response.code} for ${url.encodedPath}",
                    path = url.encodedPath,
                    retryAfterSeconds = response.retryAfterSeconds(),
                )
            }
            val stream = response.body?.byteStream() ?: ByteArrayInputStream(EMPTY_JSON_BYTES)
            parse(stream)
        }
    }

    private fun serverRequest(server: SelectedServer, clientId: String, url: HttpUrl): Request =
        Request.Builder()
            .url(url)
            .addPlexHeaders(clientId = clientId, deviceName = deviceName, token = server.accessToken)
            .build()

    companion object {
        private val EMPTY_JSON_BYTES = "{}".toByteArray()
        const val ROW_CONTINUE_WATCHING = "continue_watching"
        const val ROW_ON_DECK = "on_deck"
        const val ROW_RECENTLY_ADDED = "recently_added"
        const val DEFAULT_SEARCH_LIMIT = 10
        const val HOME_HUB_PAGE_SIZE = 30
        const val FAST_CALL_TIMEOUT_MS = 10_000L
        const val DEFAULT_CALL_TIMEOUT_MS = 15_000L
        const val INDEX_CALL_TIMEOUT_MS = 25_000L

        const val INDEX_EXCLUDE_ELEMENTS =
            "Media,Genre,Director,Writer,Role,Country,Collection,Similar,Guid,UltraBlurColors,Image"
        const val INDEX_EXCLUDE_FIELDS =
            "summary,tagline,thumb,art,studio,contentRating,contentRatingAge,audienceRating," +
                "audienceRatingImage,rating,ratingImage,originallyAvailableAt,primaryExtraKey," +
                "chapterSource,slug,loudnessAnalysisVersion,mediaCount,mediaCountOptimized," +
                "duration,year,updatedAt"
    }
}

private val VIDEO_RECENTLY_ADDED_TYPES = setOf("movie", "show", "season", "episode")

internal fun filterVideoMediaItems(items: List<MediaItem>): List<MediaItem> =
    items.filter { it.type.lowercase() in VIDEO_RECENTLY_ADDED_TYPES }

internal fun assembleSeasonsFromLeaves(
    seasons: List<PlexMetadataDto>,
    allEpisodes: List<PlexMetadataDto>,
): List<PlexSeason> {
    val byParentKey = HashMap<String, MutableList<PlexMetadataDto>>()
    val byParentIndex = HashMap<Int, MutableList<PlexMetadataDto>>()
    for (episode in allEpisodes) {
        val parentKey = episode.parentRatingKey?.takeIf { it.isNotBlank() }
        if (parentKey != null) {
            byParentKey.getOrPut(parentKey) { ArrayList() }.add(episode)
        } else if (episode.parentIndex != null) {
            byParentIndex.getOrPut(episode.parentIndex) { ArrayList() }.add(episode)
        }
    }
    return seasons.map { season ->
        val raw = byParentKey[season.ratingKey]
            ?: season.index?.let { byParentIndex[it] }
            ?: emptyList()
        val episodes = raw
            .sortedBy { it.index ?: Int.MAX_VALUE }
            .map { episode ->
                if (episode.parentIndex != null) episode
                else episode.copy(parentIndex = season.index)
            }
        PlexSeason(season, episodes)
    }
}

private inline fun <T> runCatchingNonCancellation(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }

private fun entryForMetadata(metadata: PlexMetadataDto): TitleEntry? {
    val key = metadata.ratingKey
    val parent = metadata.parentRatingKey?.takeIf { it.isNotBlank() }
    return when (metadata.type) {
        "episode" -> metadata.grandparentRatingKey?.takeIf { it.isNotBlank() }?.let { TitleEntry(it, parent, key) }
        "season" -> parent?.let { TitleEntry(it, seasonKey = key) }
        else -> TitleEntry(key)
    }
}

private fun HttpUrl.Builder.applyLibraryQuery(query: LibraryQuery): HttpUrl.Builder = apply {
    addQueryParameter("sort", query.sort.wireValue)
    if (query.unwatched) addQueryParameter("unwatched", "1")
    if (query.genreIds.isNotEmpty()) addQueryParameter("genre", query.genreIds.joinToString(","))
    query.actorId?.takeIf { it.isNotBlank() }?.let { addQueryParameter("actor", it) }
}
