package dev.wattz.plexui

import dev.wattz.plexui.data.ApiTarget
import dev.wattz.plexui.data.AuthRecoveryCoordinator
import dev.wattz.plexui.data.AuthSessionActions
import dev.wattz.plexui.data.CardStyle
import dev.wattz.plexui.data.CatalogRepository
import dev.wattz.plexui.data.CatalogSession
import dev.wattz.plexui.data.ConnectionKind
import dev.wattz.plexui.data.DiskLibraryIndexCache
import dev.wattz.plexui.data.HomeSnapshot
import dev.wattz.plexui.data.HomeSnapshotStore
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.MediaRow
import dev.wattz.plexui.data.PlexAuthApi
import dev.wattz.plexui.data.PlexConnectionDto
import dev.wattz.plexui.data.PlexDiscoverApi
import dev.wattz.plexui.data.PlexErrorKind
import dev.wattz.plexui.data.PlexHttpException
import dev.wattz.plexui.data.PlexServer
import dev.wattz.plexui.data.PlexServerApi
import dev.wattz.plexui.data.SavedHomeGenre
import dev.wattz.plexui.data.SelectedServer
import dev.wattz.plexui.data.ServerConnectionManager
import dev.wattz.plexui.data.ServerDiscovery
import dev.wattz.plexui.data.classifyPlexError
import dev.wattz.plexui.data.executeCancellable
import dev.wattz.plexui.data.parseLibraryGuidIndex
import dev.wattz.plexui.data.parseMetadataContainer
import dev.wattz.plexui.data.selectContinueEpisode
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class DataLayerRobustnessTest {

    private val server = SelectedServer(
        id = "srv-1",
        name = "Home Plex",
        baseUrl = "https://server.example.test:32400",
        accessToken = "srv-token",
    )

    private val session = CatalogSession(
        authToken = "acct-token",
        server = server,
        clientId = "client-1",
    )

    @Test
    fun parsesJsonOffCallingThreadViaExecuteCancellable() = runBlocking {
        val callerThread = Thread.currentThread()
        var parseThread: Thread? = null
        val client = fakeHttpClient { req -> jsonResponse(req, """{"MediaContainer":{"Metadata":[]}}""") }
        val request = Request.Builder().url("https://server.example.test:32400/library/sections").build()
        client.executeCancellable(request) { response ->
            parseThread = Thread.currentThread()
            response.body?.string().orEmpty()
        }
        assertNotNull(parseThread)
        assertNotEquals(callerThread, parseThread)
    }

    @Test
    fun singleFlightCachesDeduplicateHomeFanOutAndPaginateWatchlist() = runTest {
        val counts = ConcurrentHashMap<String, AtomicInteger>()
        val client = fakeHttpClient { req ->
            val path = req.url.encodedPath
            counts.computeIfAbsent(path) { AtomicInteger(0) }.incrementAndGet()
            when {
                path == "/library/sections" -> jsonResponse(
                    req,
                    """{"MediaContainer":{"Directory":[
                        {"key":"1","type":"movie","title":"Movies","hidden":0,"contentChangedAt":100,"updatedAt":10,"scannedAt":20}
                    ]}}""",
                )
                path == "/library/sections/1/genre" -> jsonResponse(
                    req,
                    """{"MediaContainer":{"Directory":[{"key":"10","title":"Action"}]}}""",
                )
                path == "/library/sections/1/all" -> {
                    assertNotNull(req.url.queryParameter("excludeElements"))
                    assertNotNull(req.url.queryParameter("excludeFields"))
                    jsonResponse(
                        req,
                        """{"MediaContainer":{"Metadata":[
                            {"ratingKey":"101","guid":"plex://movie/aaa","addedAt":1700000000}
                        ]}}""",
                    )
                }
                path == "/library/sections/watchlist/all" -> {
                    val start = req.url.queryParameter("X-Plex-Container-Start")?.toIntOrNull() ?: 0
                    if (start == 0) {
                        jsonResponse(
                            req,
                            """{"MediaContainer":{"size":1,"totalSize":2,"Metadata":[
                                {"ratingKey":"aaa","guid":"plex://movie/aaa","type":"movie","title":"Dune"}
                            ]}}""",
                        )
                    } else {
                        jsonResponse(
                            req,
                            """{"MediaContainer":{"size":1,"totalSize":2,"Metadata":[
                                {"ratingKey":"bbb","guid":"plex://movie/bbb","type":"movie","title":"Arrival"}
                            ]}}""",
                        )
                    }
                }
                path == "/hubs/sections/home" -> jsonResponse(
                    req,
                    """{"MediaContainer":{"Hub":[
                        {"title":"Trending on Plex","hubIdentifier":"home.trending-plex","key":"/hubs/sections/home/trending-plex"}
                    ]}}""",
                )
                path == "/hubs/sections/home/trending-plex" -> jsonResponse(
                    req,
                    """{"MediaContainer":{"Metadata":[
                        {"ratingKey":"aaa","guid":"plex://movie/aaa","type":"movie","title":"Dune"}
                    ]}}""",
                )
                else -> error("Unexpected path: $path")
            }
        }

        val repo = CatalogRepository(
            serverApi = PlexServerApi(client, "Test TV"),
            discoverApi = PlexDiscoverApi(client, "Test TV", discoverBaseUrl = "https://discover.example.test"),
            sessionProvider = { session },
        )

        // Concurrent cold-start fan-out: watchlist + discoverRows + sections + genres
        val results = listOf(
            async { repo.watchlist() },
            async { repo.discoverRows() },
            async { repo.sections() },
            async { repo.genres("1") },
            async { repo.genres("1") },
        ).awaitAll()

        @Suppress("UNCHECKED_CAST")
        val watchlistItems = results[0] as List<MediaItem>
        assertEquals(listOf("Dune", "Arrival"), watchlistItems.map { it.title })
        assertTrue(repo.isOnWatchlist("bbb"))
        assertFalse(repo.isOnWatchlist("zzz"))

        // Warm trending reuses discoverRows cache (0 extra calls)
        val trending = repo.trending()
        assertEquals(listOf("Dune"), trending.map { it.title })

        // Sections fetched only once, genres once, watchlist paginated once (2 pages), trending hub once
        assertEquals(1, counts["/library/sections"]?.get())
        assertEquals(1, counts["/library/sections/1/genre"]?.get())
        assertEquals(2, counts["/library/sections/watchlist/all"]?.get())
        assertEquals(1, counts["/hubs/sections/home/trending-plex"]?.get())
    }

    @Test
    fun libraryIndexPersistsToDiskAndRefreshesOnlyChangedSections() = runTest {
        val tempDir = Files.createTempDirectory("plex-index-test").toFile()
        try {
            val cache = DiskLibraryIndexCache(tempDir)
            var stamp1 = 1000L
            var stamp2 = 2000L
            var nowMs = 10_000L
            val allCalls = ConcurrentHashMap<String, AtomicInteger>()

            val client = fakeHttpClient { req ->
                val path = req.url.encodedPath
                when (path) {
                    "/library/sections" -> jsonResponse(
                        req,
                        """{"MediaContainer":{"Directory":[
                            {"key":"1","type":"movie","title":"Movies","hidden":0,"contentChangedAt":$stamp1},
                            {"key":"2","type":"show","title":"Shows","hidden":0,"contentChangedAt":$stamp2}
                        ]}}""",
                    )
                    "/library/sections/1/all" -> {
                        allCalls.computeIfAbsent("1") { AtomicInteger(0) }.incrementAndGet()
                        jsonResponse(
                            req,
                            """{"MediaContainer":{"Metadata":[{"ratingKey":"11","guid":"plex://movie/m1","addedAt":100}]}}""",
                        )
                    }
                    "/library/sections/2/all" -> {
                        allCalls.computeIfAbsent("2") { AtomicInteger(0) }.incrementAndGet()
                        jsonResponse(
                            req,
                            """{"MediaContainer":{"Metadata":[{"ratingKey":"22","guid":"plex://show/s1","addedAt":200}]}}""",
                        )
                    }
                    "/library/sections/watchlist/all" -> jsonResponse(
                        req,
                        """{"MediaContainer":{"size":1,"totalSize":1,"Metadata":[
                            {"ratingKey":"m1","guid":"plex://movie/m1","type":"movie","title":"Movie 1"}
                        ]}}""",
                    )
                    else -> error("Unexpected $path")
                }
            }

            fun makeRepo() = CatalogRepository(
                serverApi = PlexServerApi(client, "Test TV"),
                discoverApi = PlexDiscoverApi(client, "Test TV", discoverBaseUrl = "https://discover.example.test"),
                sessionProvider = { session },
                indexTtlMs = 60_000L,
                clock = { nowMs },
                indexCache = cache,
            )

            // Launch 1: builds index and writes to disk
            val repo1 = makeRepo()
            assertEquals(1, repo1.readyFromWatchlist().size)
            assertEquals(1, allCalls["1"]?.get())
            assertEquals(1, allCalls["2"]?.get())

            // Launch 2 (fresh repo instance, same disk cache): stamps unchanged -> 0 /all fetches!
            nowMs += 120_000L
            val repo2 = makeRepo()
            assertEquals(1, repo2.readyFromWatchlist().size)
            assertEquals(1, allCalls["1"]?.get())
            assertEquals(1, allCalls["2"]?.get())

            // Only section 2 changes stamp -> only section 2 refetched!
            stamp2 = 2001L
            nowMs += 120_000L
            assertEquals(1, repo2.readyFromWatchlist().size)
            assertEquals(1, allCalls["1"]?.get())
            assertEquals(2, allCalls["2"]?.get())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun streamParsesLibraryGuidIndex() {
        val json = """{"MediaContainer":{"Metadata":[{"ratingKey":"42","guid":"plex://movie/xyz","addedAt":999}]}}"""
        val parsed = parseLibraryGuidIndex(ByteArrayInputStream(json.toByteArray()))
        assertEquals(1, parsed.size)
        assertEquals("42", parsed["plex://movie/xyz"]?.ratingKey)
        assertEquals(999L, parsed["plex://movie/xyz"]?.addedAt)
    }

    @Test
    fun homeSnapshotStoreSavesTrimsAndClears() = runTest {
        val tempDir = Files.createTempDirectory("home-snap-test").toFile()
        try {
            val store = HomeSnapshotStore(tempDir)
            val items = (1..25).map { idx ->
                MediaItem(
                    ratingKey = idx.toString(),
                    type = "movie",
                    title = "Movie $idx",
                    showTitle = null,
                    summary = "Summary $idx",
                    year = 2025,
                    contentRating = "PG",
                    seasonNumber = null,
                    episodeNumber = null,
                    durationMs = 6_000_000L,
                    viewOffsetMs = 0L,
                    artPath = "/art/$idx",
                    landscapePath = "/art/$idx",
                    posterPath = "/thumb/$idx",
                )
            }
            store.save(
                HomeSnapshot(
                    serverId = "srv-1",
                    savedAtMs = 1234L,
                    libraryRows = listOf(MediaRow("recently_added", "Recently Added", CardStyle.POSTER_2_3, items)),
                    genres = listOf(SavedHomeGenre("1", "10", "Action")),
                ),
            )
            val loaded = requireNotNull(store.load("srv-1"))
            assertEquals(20, loaded.libraryRows.single().items.size)
            assertEquals("Action", loaded.genres.single().title)
            store.clear("srv-1")
            assertNull(store.load("srv-1"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun fetchDetailUsesAllLeavesAndParsesOnDeckObjectAndFiltersRecentlyAddedToVideo() = runTest {
        val paths = mutableListOf<String>()
        val client = fakeHttpClient { req ->
            paths.add(req.url.encodedPath)
            when (req.url.encodedPath) {
                "/hubs/continueWatching" -> jsonResponse(
                    req,
                    """{"MediaContainer":{"Metadata":[
                        {"ratingKey":"1","type":"movie","title":"Dune"}
                    ]}}""",
                )
                "/library/recentlyAdded" -> jsonResponse(
                    req,
                    """{"MediaContainer":{"Metadata":[
                        {"ratingKey":"10","type":"movie","title":"Dune"},
                        {"ratingKey":"11","type":"album","title":"Soundtrack"},
                        {"ratingKey":"12","type":"photo","title":"Vacation"},
                        {"ratingKey":"13","type":"season","title":"Season 1","parentTitle":"Severance"}
                    ]}}""",
                )
                "/library/metadata/100" -> {
                    assertEquals("1", req.url.queryParameter("includeOnDeck"))
                    jsonResponse(
                        req,
                        """{"MediaContainer":{"Metadata":[{
                            "ratingKey":"100","type":"show","title":"Test Show",
                            "OnDeck":{"Metadata":{"ratingKey":"205","type":"episode","title":"Ep 5","parentIndex":2,"index":1,"parentRatingKey":"120"}}
                        }]}}""",
                    )
                }
                "/library/metadata/100/children" -> jsonResponse(
                    req,
                    """{"MediaContainer":{"Metadata":[
                        {"ratingKey":"110","type":"season","title":"Season 1","index":1},
                        {"ratingKey":"120","type":"season","title":"Season 2","index":2}
                    ]}}""",
                )
                "/library/metadata/100/allLeaves" -> jsonResponse(
                    req,
                    """{"MediaContainer":{"Metadata":[
                        {"ratingKey":"201","type":"episode","title":"S1E1","parentRatingKey":"110","parentIndex":1,"index":1,"viewCount":1},
                        {"ratingKey":"205","type":"episode","title":"S2E1","parentRatingKey":"120","parentIndex":2,"index":1}
                    ]}}""",
                )
                else -> error("Unexpected ${req.url}")
            }
        }

        val api = PlexServerApi(client, "Test TV")
        val homeRows = api.fetchHomeRows(server, "client-1")
        val recent = homeRows.first { it.id == PlexServerApi.ROW_RECENTLY_ADDED }
        assertEquals(listOf("10", "13"), recent.items.map { it.ratingKey })
        // /library/onDeck was skipped because /hubs/continueWatching was non-empty
        assertFalse("/library/onDeck" in paths)

        val detail = api.fetchDetail(server, "client-1", "100")
        assertEquals(2, detail.seasons.size)
        assertEquals("201", detail.seasons[0].episodes.single().ratingKey)
        assertEquals("205", detail.seasons[1].episodes.single().ratingKey)
        assertEquals("205", detail.onDeckEpisode?.ratingKey)
        // Per-season children endpoints were NOT called because /allLeaves succeeded
        assertFalse("/library/metadata/110/children" in paths)
        assertFalse("/library/metadata/120/children" in paths)
    }

    @Test
    fun selectContinueEpisodeSkipsSpecialsAndOldSkippedEpisodesAndPrefersOnDeck() {
        val episodes = parseMetadataContainer(
            """{"MediaContainer":{"Metadata":[
                {"ratingKey":"s0e1","type":"episode","title":"Special","parentIndex":0,"index":1},
                {"ratingKey":"s1e1","type":"episode","title":"Pilot","parentIndex":1,"index":1,"viewCount":1},
                {"ratingKey":"s1e2","type":"episode","title":"Skipped","parentIndex":1,"index":2},
                {"ratingKey":"s1e3","type":"episode","title":"Watched Later","parentIndex":1,"index":3,"viewCount":1},
                {"ratingKey":"s1e4","type":"episode","title":"Next Up","parentIndex":1,"index":4}
            ]}}""",
        )

        // Without OnDeck: skips S0E1 and skipped S1E2, picks S1E4 after watched S1E3
        val selected = requireNotNull(selectContinueEpisode(episodes))
        assertEquals("s1e4", selected.episode.ratingKey)
        assertFalse(selected.restartingShow)

        // When nothing is watched yet, skips S0E1 and picks S1E1
        val unwatchedOnly = episodes.map { it.copy(viewCount = null) }
        assertEquals("s1e1", selectContinueEpisode(unwatchedOnly)?.episode?.ratingKey)

        // With OnDeck from PMS, picks OnDeck episode directly
        val onDeck = episodes[2]
        assertEquals("s1e2", selectContinueEpisode(episodes, onDeckEpisode = onDeck)?.episode?.ratingKey)
    }

    @Test
    fun serverDiscoveryProbesConcurrentlyWithLocalGraceWindowAndRelayFallback() = runBlocking {
        val localUri = "https://local.example.test:32400"
        val remoteUri = "https://remote.example.test:32400"
        val relayUri = "https://relay.example.test:443"

        val plexServer = PlexServer(
            id = "srv-1",
            name = "Home Plex",
            accessToken = "tok",
            owned = true,
            connections = listOf(
                PlexConnectionDto(protocol = "https", uri = localUri, local = true, relay = false),
                PlexConnectionDto(protocol = "https", uri = remoteUri, local = false, relay = false),
                PlexConnectionDto(protocol = "https", uri = relayUri, local = false, relay = true),
            ),
        )

        // Case 1: remote responds immediately, local responds within grace window -> local wins
        val localWinsClient = fakeHttpClient { req ->
            when (req.url.host) {
                "local.example.test" -> {
                    Thread.sleep(60)
                    jsonResponse(req, "{}")
                }
                "remote.example.test" -> jsonResponse(req, "{}")
                else -> jsonResponse(req, "{}")
            }
        }
        val discovery1 = ServerDiscovery(localWinsClient, "Test TV", localGraceWindowMs = 300L, probeTimeoutMs = 2000L)
        val picked1 = requireNotNull(discovery1.resolveConnection(plexServer, "c1"))
        assertEquals(localUri, picked1.baseUrl)
        assertEquals(ConnectionKind.LOCAL, picked1.connectionKind)

        // Case 2: local fails slowly, remote succeeds fast -> remote wins after grace window
        val remoteWinsClient = fakeHttpClient { req ->
            when (req.url.host) {
                "local.example.test" -> {
                    Thread.sleep(400)
                    throw IOException("Unreachable")
                }
                "remote.example.test" -> jsonResponse(req, "{}")
                else -> jsonResponse(req, "{}")
            }
        }
        val discovery2 = ServerDiscovery(remoteWinsClient, "Test TV", localGraceWindowMs = 80L, probeTimeoutMs = 2000L)
        val picked2 = requireNotNull(discovery2.resolveConnection(plexServer, "c1"))
        assertEquals(remoteUri, picked2.baseUrl)
        assertEquals(ConnectionKind.REMOTE, picked2.connectionKind)

        // Case 3: only relay succeeds -> relay wins when allowRelay=true, null when allowRelay=false
        val relayOnlyClient = fakeHttpClient { req ->
            if (req.url.host == "relay.example.test") jsonResponse(req, "{}")
            else throw IOException("Unreachable")
        }
        val discovery3 = ServerDiscovery(relayOnlyClient, "Test TV", localGraceWindowMs = 50L, probeTimeoutMs = 1000L)
        val picked3 = requireNotNull(discovery3.resolveConnection(plexServer, "c1", allowRelay = true))
        assertEquals(relayUri, picked3.baseUrl)
        assertEquals(ConnectionKind.RELAY, picked3.connectionKind)
        assertNull(discovery3.resolveConnection(plexServer, "c1", allowRelay = false))
    }

    @Test
    fun authRecoveryAndFailoverHandleAccount401ServerTokenRotationAndRevocation() = runTest {
        assertEquals(PlexErrorKind.OFFLINE, classifyPlexError(IOException("down"), isOnline = false))
        assertEquals(
            PlexErrorKind.AUTH_EXPIRED,
            classifyPlexError(PlexHttpException(401, ApiTarget.DISCOVER, "unauth"), isOnline = true),
        )
        assertEquals(
            PlexErrorKind.SERVER_ACCESS_REVOKED,
            classifyPlexError(PlexHttpException(401, ApiTarget.SERVER, "unauth"), isOnline = true),
        )

        var storedToken: String? = "acct-token"
        var storedServer: SelectedServer? = server.copy(
            baseUrl = "https://stale.example.test:32400",
            connectionKind = ConnectionKind.RELAY,
            resolvedAtMs = 0L,
        )
        var cachesInvalidated = 0
        val sessionActions = object : AuthSessionActions {
            override suspend fun currentAuthToken() = storedToken
            override suspend fun currentSelectedServer() = storedServer
            override suspend fun saveSelectedServer(server: SelectedServer) { storedServer = server }
            override suspend fun clearSelectedServer() { storedServer = null }
            override suspend fun signOut() { storedToken = null; storedServer = null }
        }

        var resourcesBody = """[{
            "name":"Home Plex","provides":"server","clientIdentifier":"srv-1","accessToken":"rotated-token","owned":false,
            "connections":[{"protocol":"https","uri":"https://fresh.example.test:32400","local":false,"relay":false}]
        }]"""
        var userStatus = 200
        var serverStatusForOldToken = 401

        val client = fakeHttpClient { req ->
            when {
                req.url.host == "plex.tv" && req.url.encodedPath == "/api/v2/user" ->
                    jsonResponse(req, "{}", code = userStatus)
                req.url.host == "plex.tv" && req.url.encodedPath == "/api/v2/resources" ->
                    jsonResponse(req, resourcesBody)
                req.url.host == "fresh.example.test" && req.url.encodedPath == "/identity" ->
                    jsonResponse(req, "{}")
                req.url.host == "stale.example.test" && req.url.encodedPath == "/library/sections" -> {
                    if (req.header("X-Plex-Token") == "srv-token") {
                        jsonResponse(req, "{}", code = serverStatusForOldToken)
                    } else {
                        jsonResponse(req, """{"MediaContainer":{"Directory":[{"key":"1","type":"movie","title":"Movies"}]}}""")
                    }
                }
                else -> error("Unexpected ${req.url}")
            }
        }

        val authApi = PlexAuthApi(client, "Test TV", baseUrl = "https://plex.tv")
        val discovery = ServerDiscovery(client, "Test TV", localGraceWindowMs = 50L)
        val recovery = AuthRecoveryCoordinator(authApi, sessionActions) { cachesInvalidated++ }
        val connManager = ServerConnectionManager(
            authApi = authApi,
            discovery = discovery,
            sessionActions = sessionActions,
            authRecovery = recovery,
            clock = { 100 * 60 * 1_000L },
        )
        val serverApi = PlexServerApi(client, "Test TV", connectionManager = connManager, authRecovery = recovery)

        // 1. Server 401 triggers token rotation and transparent retry
        val sections = serverApi.fetchSections(storedServer!!, "c1")
        assertEquals(1, sections.size)
        assertEquals("rotated-token", storedServer?.accessToken)

        // 2. Relay reprobe upgrades off relay to direct URL
        val upgraded = connManager.reprobeIfRelay(storedServer!!, "c1")
        assertEquals("https://fresh.example.test:32400", upgraded?.baseUrl)
        assertEquals(ConnectionKind.REMOTE, upgraded?.connectionKind)

        // 3. Transient Discover 401 when /api/v2/user is 200 does NOT sign out
        assertFalse(recovery.handleAccountUnauthorized("c1", "acct-token"))
        assertNotNull(storedToken)

        // 4. Shared server removed from resources -> clears selectedServer + sets notice
        resourcesBody = "[]"
        assertNull(recovery.handleServerUnauthorized(storedServer!!, "c1"))
        assertNull(storedServer)
        assertTrue(recovery.consumeAuthNotice().orEmpty().contains("no longer available"))

        // 5. Real account 401 -> signs out + invalidates caches + sets notice
        userStatus = 401
        assertTrue(recovery.handleAccountUnauthorized("c1", "acct-token"))
        assertNull(storedToken)
        assertTrue(cachesInvalidated >= 2)
        assertTrue(recovery.consumeAuthNotice().orEmpty().contains("expired"))
    }

    private fun fakeHttpClient(handler: (Request) -> Response): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain -> handler(chain.request()) })
            .build()

    private fun jsonResponse(request: Request, body: String, code: Int = 200): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code == 200) "OK" else "Error")
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()
}
