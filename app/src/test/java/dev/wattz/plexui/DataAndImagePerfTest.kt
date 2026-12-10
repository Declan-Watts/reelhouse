package dev.wattz.plexui

import dev.wattz.plexui.data.CardStyle
import dev.wattz.plexui.data.CatalogRepository
import dev.wattz.plexui.data.CatalogSession
import dev.wattz.plexui.data.DiscoverGenreShelf
import dev.wattz.plexui.data.DiskLibraryIndexCache
import dev.wattz.plexui.data.DownloadArtwork
import dev.wattz.plexui.data.DownloadItem
import dev.wattz.plexui.data.DownloadKind
import dev.wattz.plexui.data.DownloadState
import dev.wattz.plexui.data.DownloadViewer
import dev.wattz.plexui.data.HomeSnapshot
import dev.wattz.plexui.data.HomeSnapshotStore
import dev.wattz.plexui.data.LibraryIndexEntry
import dev.wattz.plexui.data.MediaAvailability
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.MediaRow
import dev.wattz.plexui.data.PersistedLibraryIndex
import dev.wattz.plexui.data.PersistedSectionIndex
import dev.wattz.plexui.data.PlexAuthApi
import dev.wattz.plexui.data.PlexDiscoverApi
import dev.wattz.plexui.data.PlexIdentity
import dev.wattz.plexui.data.PlexServerApi
import dev.wattz.plexui.data.SelectedServer
import dev.wattz.plexui.data.TranscodeDecisionException
import dev.wattz.plexui.data.TranscodeStreamDecision
import dev.wattz.plexui.data.buildTranscodePhotoUrl
import dev.wattz.plexui.data.parseApprovedDecision
import dev.wattz.plexui.data.parseDiscoverGenreShelf
import dev.wattz.plexui.data.parseMetadataContainer
import dev.wattz.plexui.data.parseWatchHistory
import dev.wattz.plexui.data.plexArtworkCacheKey
import dev.wattz.plexui.data.tmdb.TmdbApi
import dev.wattz.plexui.data.tmdb.TmdbFilter
import dev.wattz.plexui.data.tmdb.TmdbKind
import dev.wattz.plexui.data.tmdb.TmdbSort
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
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
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class DataAndImagePerfTest {

    private val server = SelectedServer(
        id = "srv-perf",
        name = "Perf Plex",
        baseUrl = "https://server.example.test:32400",
        accessToken = "srv-token",
    )

    private val session = CatalogSession(
        authToken = "acct-token",
        server = server,
        clientId = "client-perf",
    )

    @Test
    fun downloadViewerUsesPreIndexedWatchlistMatchingWithExactSemantics() {
        val watchlist = buildList {
            repeat(200) { idx ->
                add(mediaItem(key = "wl-$idx", type = "movie", title = "Noise Film $idx", year = 2000 + (idx % 25)))
            }
            add(mediaItem(key = "wl-amp", type = "movie", title = "Fast & Furious", year = 2009))
            add(mediaItem(key = "wl-undated", type = "show", title = "Severance", year = null))
            add(mediaItem(key = "wl-ep", type = "episode", title = "Pilot", showTitle = "The Bear", year = 2022))
        }
        val viewer = DownloadViewer.of(PlexIdentity(username = "Alice", title = "Alice TV"), watchlist)

        // Requested-by ownership (case-insensitive)
        assertTrue(viewer.owns(download("1", DownloadKind.MOVIE, "Unrelated", requestedBy = "ALICE")))
        // Ampersand & punctuation normalization + +/-1 year window
        assertTrue(viewer.owns(download("2", DownloadKind.MOVIE, "Fast and Furious!", year = 2010)))
        assertTrue(viewer.owns(download("3", DownloadKind.MOVIE, "Fast & Furious", year = 2008)))
        assertFalse(viewer.owns(download("4", DownloadKind.MOVIE, "Fast & Furious", year = 2011)))
        // Movie vs show kind isolation
        assertFalse(viewer.owns(download("5", DownloadKind.SEASON, "Fast & Furious", year = 2009)))
        // Undated watchlist entry matches any download year
        assertTrue(viewer.owns(download("6", DownloadKind.EPISODE, "Severance", year = 2025)))
        // Undated download matches dated watchlist entry
        assertTrue(viewer.owns(download("7", DownloadKind.MOVIE, "Fast & Furious", year = null)))
        // Episode in watchlist indexes by showTitle
        assertTrue(viewer.owns(download("8", DownloadKind.SEASON, "The Bear", year = 2023)))
        // Non-match stays false
        assertFalse(viewer.owns(download("9", DownloadKind.MOVIE, "Not On Watchlist", year = 2024)))
    }

    @Test
    fun enrichAvailabilityBatchesIndexAndSessionIntoSingleLookup() = runTest {
        val sessionCalls = AtomicInteger(0)
        val indexCalls = AtomicInteger(0)

        val client = fakeHttpClient { req ->
            when (req.url.encodedPath) {
                "/library/sections" -> jsonResponse(
                    req,
                    """{"MediaContainer":{"Directory":[
                        {"key":"1","type":"movie","title":"Movies","hidden":0,"contentChangedAt":10}
                    ]}}""",
                )
                "/library/sections/1/all" -> {
                    indexCalls.incrementAndGet()
                    jsonResponse(
                        req,
                        """{"MediaContainer":{"size":2,"totalSize":2,"Metadata":[
                            {"ratingKey":"lib-1","guid":"plex://movie/m1","addedAt":1700000001},
                            {"ratingKey":"lib-2","guid":"plex://movie/m2","addedAt":1700000002}
                        ]}}""",
                    )
                }
                else -> error("Unexpected ${req.url}")
            }
        }

        val repo = CatalogRepository(
            serverApi = PlexServerApi(client, "Test TV"),
            discoverApi = PlexDiscoverApi(client, "Test TV", discoverBaseUrl = "https://discover.example.test"),
            sessionProvider = {
                sessionCalls.incrementAndGet()
                session
            },
        )

        val batch = (1..30).map { i ->
            mediaItem(
                key = "disc-$i",
                type = "movie",
                title = "Movie $i",
                guid = "plex://movie/m$i",
                availability = MediaAvailability.Unknown,
            )
        }
        val enriched = repo.enrichAvailability(batch)

        assertEquals(30, enriched.size)
        assertEquals(1, sessionCalls.get())
        assertEquals(1, indexCalls.get())
        assertEquals(MediaAvailability.InLibrary("lib-1"), enriched[0].availability)
        assertEquals(1700000001L, enriched[0].libraryAddedAt)
        assertEquals(MediaAvailability.InLibrary("lib-2"), enriched[1].availability)
        assertEquals(MediaAvailability.NotInLibrary, enriched[2].availability)
        assertTrue(enriched.drop(2).all { it.availability == MediaAvailability.NotInLibrary })

        // Empty list short-circuits without touching session or network.
        assertEquals(emptyList<MediaItem>(), repo.enrichAvailability(emptyList()))
        assertEquals(1, sessionCalls.get())
    }

    @Test
    fun singlePassParsersHandleWatchHistoryDiscoverShelfAndApprovedDecision() {
        // 1. Watch history (String + InputStream)
        val historyJson = """{"MediaContainer":{"Metadata":[
            {"ratingKey":"7","type":"movie","title":"Dune","guid":"plex://movie/d","lastViewedAt":1796699611,"Genre":[{"tag":"Sci-Fi"}]},
            {"ratingKey":"9","type":"show","title":"Severance","guid":"plex://show/s","Genre":[{"tag":"Drama"}]}
        ]}}"""
        val fromString = parseWatchHistory(historyJson)
        val fromStream = parseWatchHistory(ByteArrayInputStream(historyJson.toByteArray()))
        assertEquals(fromString, fromStream)
        assertEquals(listOf("7" to 1_796_699_611L, "9" to 0L), fromStream.map { it.key to it.lastViewedAt })

        // 2. Discover genre shelf (String + InputStream)
        val shelfJson = """{"MediaContainer":{"title":"Trending in Sci-Fi","Metadata":[
            {"ratingKey":"m1","guid":"plex://movie/m1","type":"movie","title":"Arrival"},
            {"ratingKey":"ep1","type":"episode","title":"Skip Me"}
        ]}}"""
        val shelfString = parseDiscoverGenreShelf(shelfJson, DiscoverGenreShelf.Trending)
        val shelfStream = parseDiscoverGenreShelf(ByteArrayInputStream(shelfJson.toByteArray()), DiscoverGenreShelf.Trending)
        assertEquals(shelfString, shelfStream)
        assertEquals("Trending in Sci-Fi", shelfStream.title)
        assertEquals(listOf("m1"), shelfStream.items.map { it.ratingKey })
        assertEquals(
            "Fan favorites",
            parseDiscoverGenreShelf("""{"MediaContainer":{"title":"null","Metadata":[]}}""", DiscoverGenreShelf.FanFavorites).title,
        )

        // 3. Approved decision: both single-object and array shapes + stringified numbers
        val decisionObjectShape = """{"MediaContainer":{"transcodeDecisionCode":"1001","directPlayDecisionCode":2000,
            "transcodeDecisionText":"Approved","Metadata":{"Media":{"width":"1920","height":"1080",
            "Part":{"decision":"transcode","Stream":{"streamType":"1","decision":"transcode","codec":"h264"}}}}}}"""
        val parsedObj = parseApprovedDecision(decisionObjectShape)
        val parsedStream = parseApprovedDecision(ByteArrayInputStream(decisionObjectShape.toByteArray()))
        assertEquals(parsedObj, parsedStream)
        assertEquals(1001, parsedObj.transcodeDecisionCode)
        assertEquals(1920, parsedObj.width)
        assertEquals(1080, parsedObj.height)
        assertEquals("transcode", parsedObj.containerDecision)
        assertEquals(listOf(TranscodeStreamDecision(1, "transcode", "h264")), parsedObj.streams)

        // Rejected or malformed decision still throws TranscodeDecisionException
        assertThrows(TranscodeDecisionException::class.java) {
            parseApprovedDecision("""{"MediaContainer":{"generalDecisionCode":2000}}""")
        }
        assertThrows(TranscodeDecisionException::class.java) {
            parseApprovedDecision("not json")
        }
    }

    @Test
    fun plexAuthApiCachesAndDeduplicatesIdentityPerTokenWithTtl() = runTest {
        var nowMs = 1_000_000L
        val calls = AtomicInteger(0)
        val gate = CountDownLatch(1)
        var userStatus = 200

        val client = fakeHttpClient { req ->
            when (req.url.encodedPath) {
                "/api/v2/user" -> {
                    if (req.header("X-Plex-Token") == "token-a" && calls.get() == 0) {
                        gate.await(2, TimeUnit.SECONDS)
                    }
                    calls.incrementAndGet()
                    val user = if (req.header("X-Plex-Token") == "token-b") "bob" else "alice"
                    jsonResponse(req, """{"username":"$user","title":"$user"}""", code = userStatus)
                }
                else -> error("Unexpected ${req.url}")
            }
        }
        val api = PlexAuthApi(
            httpClient = client,
            deviceName = "Test TV",
            baseUrl = "https://plex.tv",
            clock = { nowMs },
            identityCacheTtlMs = 5 * 60_000L,
        )

        // Concurrent calls with the same token share a single request.
        val first = async { api.fetchIdentity("c1", "token-a") }
        val second = async { api.fetchIdentity("c1", "token-a") }
        gate.countDown()
        val results = awaitAll(first, second)
        assertEquals("alice", results[0].username)
        assertEquals("alice", results[1].username)
        assertEquals(1, calls.get())

        // Subsequent call within TTL hits memory cache.
        nowMs += 60_000L
        assertEquals("alice", api.fetchIdentity("c1", "token-a").username)
        assertEquals(1, calls.get())

        // Different token fetches fresh identity.
        assertEquals("bob", api.fetchIdentity("c1", "token-b").username)
        assertEquals(2, calls.get())

        // Expired TTL refetches.
        nowMs += 6 * 60_000L
        assertEquals("bob", api.fetchIdentity("c1", "token-b").username)
        assertEquals(3, calls.get())

        // HTTP 401 on verifyToken invalidates cached identity for that token.
        userStatus = 401
        assertFalse(api.verifyToken("c1", "token-b"))
        userStatus = 200
        assertEquals("bob", api.fetchIdentity("c1", "token-b").username)
        assertEquals(5, calls.get())
    }

    @Test
    fun homeSnapshotStoreAndIndexCacheStreamRoundTripAndCapCandidates() = runTest {
        val dir = Files.createTempDirectory("perf-stream-test").toFile()
        try {
            val store = HomeSnapshotStore(dir)
            val thirty = (1..30).map { mediaItem(key = "k$it", type = "movie", title = "Item $it") }
            val snapshot = HomeSnapshot(
                serverId = "srv-1",
                savedAtMs = 42_000L,
                libraryRows = listOf(MediaRow("recent", "Recently Added", CardStyle.POSTER_2_3, thirty)),
                topPickSeeds = listOf(MediaRow("seed", "Seed", CardStyle.POSTER_2_3, thirty)),
                genreRows = listOf(MediaRow("genre", "Action", CardStyle.POSTER_2_3, thirty)),
            )
            store.save(snapshot, "tok-a")

            var onReadCalled = false
            val loaded = requireNotNull(store.load("srv-1", "tok-a", onRead = { onReadCalled = true }))
            assertTrue(onReadCalled)
            assertEquals(HomeSnapshotStore.MAX_ITEMS_PER_ROW, loaded.libraryRows.single().items.size)
            assertEquals(HomeSnapshotStore.MAX_SAVED_CANDIDATES, loaded.topPickSeeds.single().items.size)
            assertEquals(HomeSnapshotStore.MAX_SAVED_CANDIDATES, loaded.genreRows.single().items.size)
            assertEquals(20, HomeSnapshotStore.MAX_SAVED_CANDIDATES)

            val indexCache = DiskLibraryIndexCache(dir)
            val persisted = PersistedLibraryIndex(
                serverId = "srv-1",
                savedAtMs = 99_000L,
                sections = mapOf(
                    "1" to PersistedSectionIndex(
                        changeStamp = "100:10:20",
                        entries = mapOf("plex://movie/a" to LibraryIndexEntry("101", 1700L)),
                        complete = true,
                    ),
                ),
                accountScope = "scope-1",
            )
            indexCache.save(persisted)
            assertEquals(persisted, indexCache.load("srv-1"))
            indexCache.clear("srv-1")
            assertNull(indexCache.load("srv-1"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun artworkKeyFastPathMemoizesSignedUrlsAndTmdbUsesW185Tier() {
        assertNull(plexArtworkCacheKey("https://image.tmdb.org/t/p/w342/poster.jpg"))
        assertNull(plexArtworkCacheKey("https://images.plex.tv/photo?size=medium-360&scale=1&url=foo"))

        val signedUrl = "https://192-168-1-10.plex.direct:32400/photo/:/transcode?width=280&height=420&X-Plex-Token=tok-1"
        val key1 = requireNotNull(plexArtworkCacheKey(signedUrl))
        val key2 = requireNotNull(plexArtworkCacheKey(signedUrl))
        assertEquals(key1, key2)
        assertFalse(key1.contains("tok-1"))
        assertNotEquals(key1, plexArtworkCacheKey(signedUrl.replace("tok-1", "tok-2")))

        assertEquals(
            "https://image.tmdb.org/t/p/w185/cast.jpg",
            buildTranscodePhotoUrl("", "https://image.tmdb.org/t/p/original/cast.jpg", "t", 160, 160),
        )
        assertEquals(
            "https://image.tmdb.org/t/p/w342/poster.jpg",
            buildTranscodePhotoUrl("", "https://image.tmdb.org/t/p/original/poster.jpg", "t", 280, 420),
        )

        // onDeckEpisode is memoized on PlexMetadataDto so repeated reads return the same decoded object.
        val show = parseMetadataContainer(
            """{"MediaContainer":{"Metadata":[{"ratingKey":"10","type":"show","title":"Show",
                "OnDeck":{"Metadata":{"ratingKey":"11","type":"episode","title":"Ep 1"}}}]}}""",
        ).single()
        val firstOnDeck = requireNotNull(show.onDeckEpisode)
        assertSame(firstOnDeck, show.onDeckEpisode)
    }

    @Test
    fun trimMemoryClearsSecondaryCachesAcrossApisAndRepositories() = runTest {
        val tmdbCalls = AtomicInteger(0)
        val client = fakeHttpClient { req ->
            when {
                req.url.host == "api.themoviedb.org" -> {
                    tmdbCalls.incrementAndGet()
                    jsonResponse(
                        req,
                        """{"page":1,"total_pages":1,"results":[{"id":42,"title":"Film","release_date":"2024-01-01","poster_path":"/p.jpg"}]}""",
                    )
                }
                else -> jsonResponse(req, """{"MediaContainer":{"Metadata":[]}}""")
            }
        }
        val tmdbApi = TmdbApi(client, token = "fake-tmdb")
        val today = LocalDate.of(2026, 12, 9)
        tmdbApi.discover(TmdbKind.Movie, TmdbFilter(genres = "28"), TmdbSort.Popular, 1, today)
        tmdbApi.discover(TmdbKind.Movie, TmdbFilter(genres = "28"), TmdbSort.Popular, 1, today)
        assertEquals(1, tmdbCalls.get())

        tmdbApi.trimMemory()
        tmdbApi.discover(TmdbKind.Movie, TmdbFilter(genres = "28"), TmdbSort.Popular, 1, today)
        assertEquals(2, tmdbCalls.get())

        val discoverApi = PlexDiscoverApi(client, "Test TV")
        val repo = CatalogRepository(PlexServerApi(client, "Test TV"), discoverApi, { session })
        val artwork = DownloadArtwork(repo)
        val dl = download("m-1", DownloadKind.MOVIE, "Film", year = 2024)
        val wl = listOf(mediaItem("1", "movie", "Film", year = 2024))
        assertNotNull(artwork.resolve("srv-1", dl, wl))
        assertNotNull(artwork.peek("srv-1", dl))

        artwork.trimMemory()
        assertNull(artwork.peek("srv-1", dl))
        repo.trimMemory()
        discoverApi.trimMemory()
    }

    private fun download(
        id: String,
        kind: DownloadKind,
        title: String,
        year: Int? = null,
        requestedBy: String? = null,
    ) = DownloadItem(
        id = id,
        kind = kind,
        title = title,
        state = DownloadState.DOWNLOADING,
        year = year,
        requestedBy = requestedBy,
    )

    private fun mediaItem(
        key: String,
        type: String,
        title: String,
        showTitle: String? = null,
        year: Int? = 2024,
        guid: String? = "plex://$type/$key",
        availability: MediaAvailability = MediaAvailability.InLibrary(key),
    ) = MediaItem(
        ratingKey = key,
        type = type,
        title = title,
        showTitle = showTitle,
        summary = "",
        year = year,
        contentRating = null,
        seasonNumber = null,
        episodeNumber = null,
        durationMs = 0L,
        viewOffsetMs = 0L,
        artPath = null,
        landscapePath = null,
        posterPath = "/thumb/$key",
        guid = guid,
        availability = availability,
    )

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
