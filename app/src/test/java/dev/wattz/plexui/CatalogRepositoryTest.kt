package dev.wattz.plexui

import dev.wattz.plexui.data.CatalogRepository
import dev.wattz.plexui.data.CatalogSession
import dev.wattz.plexui.data.LibraryIndexEntry
import dev.wattz.plexui.data.MediaAvailability
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.PlexDiscoverApi
import dev.wattz.plexui.data.PlexServerApi
import dev.wattz.plexui.data.SelectedServer
import dev.wattz.plexui.data.mergeSearchResults
import dev.wattz.plexui.data.selectReadyFromWatchlist
import dev.wattz.plexui.data.selectRequestedFromWatchlist
import kotlinx.coroutines.async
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
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

class CatalogRepositoryTest {

    private val server = SelectedServer(
        id = "srv-1",
        name = "Home Plex",
        baseUrl = "https://server.example.test:32400",
        accessToken = "server-secret-token",
    )

    private val session = CatalogSession(
        authToken = "account-secret-token",
        server = server,
        clientId = "client-123",
    )

    @Test
    fun mergeSearchDeduplicatesByGuidAndEnrichesFromLibraryIndexAndWatchlist() {
        val libraryDune = MediaItem(
            ratingKey = "9494",
            type = "movie",
            title = "Dune",
            showTitle = null,
            summary = "Library copy",
            year = 2021,
            contentRating = "PG-13",
            seasonNumber = null,
            episodeNumber = null,
            durationMs = 9_300_000L,
            viewOffsetMs = 0L,
            artPath = "/library/metadata/9494/art/1",
            landscapePath = "/library/metadata/9494/art/1",
            posterPath = "/library/metadata/9494/thumb/1",
            guid = "plex://movie/5d776cac47dd6e001f6ee059",
            availability = MediaAvailability.InLibrary("9494"),
        )
        val discoverDuneDup = libraryDune.copy(
            ratingKey = "5d776cac47dd6e001f6ee059",
            availability = MediaAvailability.NotInLibrary,
        )
        val discoverDuneTwo = libraryDune.copy(
            ratingKey = "5eb8f22237ccbe0041723253",
            title = "Dune: Part Two",
            year = 2024,
            guid = "plex://movie/5eb8f22237ccbe0041723253",
            availability = MediaAvailability.NotInLibrary,
        )
        val discoverDune1984InIndex = libraryDune.copy(
            ratingKey = "5d7768273c3c2a001fbcb51a",
            title = "Dune",
            year = 1984,
            guid = "plex://movie/5d7768273c3c2a001fbcb51a",
            availability = MediaAvailability.NotInLibrary,
        )

        val merged = mergeSearchResults(
            libraryItems = listOf(libraryDune),
            discoverItems = listOf(discoverDuneDup, discoverDuneTwo, discoverDune1984InIndex),
            libraryIndex = mapOf(
                "plex://movie/5d7768273c3c2a001fbcb51a" to LibraryIndexEntry("7777", 1700000000L),
            ),
            watchlistKeys = setOf("5eb8f22237ccbe0041723253"),
        )

        assertEquals(3, merged.size)
        // First item is library hit, deduplicated against discover hit
        assertEquals("9494", merged[0].ratingKey)
        assertEquals(MediaAvailability.InLibrary("9494"), merged[0].availability)
        assertFalse(merged[0].onWatchlist)
        // Second item is Discover-only, watchlisted
        assertEquals("Dune: Part Two", merged[1].title)
        assertEquals(MediaAvailability.NotInLibrary, merged[1].availability)
        assertTrue(merged[1].onWatchlist)
        // Third item missed library search limit, but matched in GUID index
        assertEquals(1984, merged[2].year)
        assertEquals(MediaAvailability.InLibrary("7777"), merged[2].availability)
        assertEquals("7777", merged[2].detailRatingKey)
    }

    @Test
    fun splitsWatchlistIntoReadyNewestFirstAndRequested() {
        val dune1 = discoverItem("5d776cac47dd6e001f6ee059", "Dune", "plex://movie/5d776cac47dd6e001f6ee059")
        val dune2 = discoverItem("5eb8f22237ccbe0041723253", "Dune: Part Two", "plex://movie/5eb8f22237ccbe0041723253")
        val arrival = discoverItem("5d776b385af944001f1f6689", "Arrival", "plex://movie/5d776b385af944001f1f6689")

        val index = mapOf(
            "plex://movie/5d776cac47dd6e001f6ee059" to LibraryIndexEntry(ratingKey = "9494", addedAt = 1700000100L),
            "plex://movie/5d776b385af944001f1f6689" to LibraryIndexEntry(ratingKey = "9800", addedAt = 1755238573L),
        )

        val ready = selectReadyFromWatchlist(listOf(dune1, dune2, arrival), index)
        assertEquals(listOf("Arrival", "Dune"), ready.map { it.title })
        assertEquals(
            listOf(MediaAvailability.InLibrary("9800"), MediaAvailability.InLibrary("9494")),
            ready.map { it.availability },
        )
        assertTrue(ready.all { it.onWatchlist })

        val requested = selectRequestedFromWatchlist(listOf(dune1, dune2, arrival), index)
        assertEquals(listOf("Dune: Part Two"), requested.map { it.title })
        assertEquals(MediaAvailability.NotInLibrary, requested.single().availability)
        assertTrue(requested.single().onWatchlist)
    }

    @Test
    fun repositoryEndToEndUsesCorrectTokensCachesGuidIndexAndSupportsFallback() = runTest {
        var nowMs = 1_000_000L
        val recordedRequests = mutableListOf<Request>()

        val client = fakeHttpClient { request ->
            synchronized(recordedRequests) { recordedRequests.add(request) }
            val host = request.url.host
            val path = request.url.encodedPath
            val query = request.url.encodedQuery.orEmpty()

            // Verify token isolation on every request
            val token = request.header("X-Plex-Token")
            when (host) {
                "server.example.test" -> assertEquals("server-secret-token", token)
                "discover.example.test", "metadata.example.test" -> assertEquals("account-secret-token", token)
                else -> error("Unexpected host: $host")
            }

            when {
                host == "server.example.test" && path == "/library/sections" -> jsonResponse(
                    request,
                    """{"MediaContainer":{"Directory":[
                        {"key":"1","type":"movie","title":"Movies","hidden":0},
                        {"key":"2","type":"show","title":"TV Shows","hidden":0},
                        {"key":"3","type":"artist","title":"Music","hidden":0}
                    ]}}""",
                )

                host == "server.example.test" && path == "/library/sections/1/genre" -> jsonResponse(
                    request,
                    """{"MediaContainer":{"Directory":[
                        {"key":"33","title":"Action"},
                        {"key":"18","title":"Science Fiction"}
                    ]}}""",
                )

                host == "server.example.test" && path == "/library/sections/1/all" && query.contains("genre=18") -> jsonResponse(
                    request,
                    """{"MediaContainer":{"Metadata":[
                        {"ratingKey":"9494","guid":"plex://movie/5d776cac47dd6e001f6ee059","type":"movie","title":"Dune","year":2021,"addedAt":1755238573}
                    ]}}""",
                )

                host == "server.example.test" && path == "/library/sections/1/all" -> jsonResponse(
                    request,
                    """{"MediaContainer":{"size":1,"Metadata":[
                        {"ratingKey":"9494","guid":"plex://movie/5d776cac47dd6e001f6ee059","type":"movie","title":"Dune","addedAt":1755238573}
                    ]}}""",
                )

                host == "server.example.test" && path == "/library/sections/2/all" -> jsonResponse(
                    request,
                    """{"MediaContainer":{"size":1,"Metadata":[
                        {"ratingKey":"19934","guid":"plex://show/5d9c086f2df347001e3b27b0","type":"show","title":"Arrested Development","addedAt":1790000000}
                    ]}}""",
                )

                host == "server.example.test" && path == "/hubs/search" -> jsonResponse(
                    request,
                    """{"MediaContainer":{"Hub":[
                        {"title":"Movies","type":"movie","Metadata":[
                            {"ratingKey":"9494","guid":"plex://movie/5d776cac47dd6e001f6ee059","type":"movie","title":"Dune","year":2021}
                        ]}
                    ]}}""",
                )

                host == "server.example.test" && path == "/library/all" -> {
                    val requestedGuid = request.url.queryParameter("guid")
                    if (requestedGuid == "plex://movie/999999999999999999999999") {
                        jsonResponse(
                            request,
                            """{"MediaContainer":{"Metadata":[
                                {"ratingKey":"4242","guid":"plex://movie/999999999999999999999999","type":"movie","title":"Newly Added","addedAt":1799999999}
                            ]}}""",
                        )
                    } else {
                        jsonResponse(request, """{"MediaContainer":{"size":0}}""")
                    }
                }

                host == "discover.example.test" && path == "/library/search" -> jsonResponse(
                    request,
                    """{"MediaContainer":{"SearchResults":[{"id":"external","SearchResult":[
                        {"score":0.93,"Metadata":{"ratingKey":"5d776cac47dd6e001f6ee059","guid":"plex://movie/5d776cac47dd6e001f6ee059","type":"movie","title":"Dune","year":2021,"thumb":"https://metadata-static.plex.tv/dune.jpg"}},
                        {"score":0.77,"Metadata":{"ratingKey":"5eb8f22237ccbe0041723253","guid":"plex://movie/5eb8f22237ccbe0041723253","type":"movie","title":"Dune: Part Two","year":2024,"thumb":"https://metadata-static.plex.tv/dune2.jpg"}}
                    ]}]}}""",
                )

                host == "discover.example.test" && path == "/hubs/sections/home" -> jsonResponse(
                    request,
                    """{"MediaContainer":{"Hub":[
                        {"title":"New Trailers","type":"clip","hubIdentifier":"home.trailers","key":"/hubs/sections/home/trailers"},
                        {"title":"Trending on Plex","type":"mixed","hubIdentifier":"home.trending-plex","key":"/hubs/sections/home/trending-plex"}
                    ]}}""",
                )

                host == "discover.example.test" && path == "/hubs/sections/home/trending-plex" -> jsonResponse(
                    request,
                    """{"MediaContainer":{"Metadata":[
                        {"ratingKey":"5d776cac47dd6e001f6ee059","guid":"plex://movie/5d776cac47dd6e001f6ee059","type":"movie","title":"Dune","year":2021,"thumb":"https://metadata-static.plex.tv/dune.jpg"},
                        {"ratingKey":"5eb8f22237ccbe0041723253","guid":"plex://movie/5eb8f22237ccbe0041723253","type":"movie","title":"Dune: Part Two","year":2024,"thumb":"https://metadata-static.plex.tv/dune2.jpg"}
                    ]}}""",
                )

                host == "discover.example.test" && path == "/library/sections/watchlist/all" -> jsonResponse(
                    request,
                    """{"MediaContainer":{"Metadata":[
                        {"ratingKey":"5d776cac47dd6e001f6ee059","guid":"plex://movie/5d776cac47dd6e001f6ee059","type":"movie","title":"Dune","year":2021},
                        {"ratingKey":"5eb8f22237ccbe0041723253","guid":"plex://movie/5eb8f22237ccbe0041723253","type":"movie","title":"Dune: Part Two","year":2024}
                    ]}}""",
                )

                host == "discover.example.test" && path == "/actions/addToWatchlist" -> {
                    assertEquals("PUT", request.method)
                    jsonResponse(request, """{"MediaContainer":{"size":0}}""")
                }

                host == "discover.example.test" && path == "/actions/removeFromWatchlist" -> {
                    assertEquals("PUT", request.method)
                    jsonResponse(request, """{"MediaContainer":{"size":0}}""")
                }

                host == "discover.example.test" && path == "/library/metadata/5d776cac47dd6e001f6ee059/more-from-credits" -> jsonResponse(
                    request,
                    """{"MediaContainer":{"Metadata":[
                        {"ratingKey":"5d776cac47dd6e001f6ee059","guid":"plex://movie/5d776cac47dd6e001f6ee059","type":"movie","title":"Dune","year":2021},
                        {"ratingKey":"5eb8f22237ccbe0041723253","guid":"plex://movie/5eb8f22237ccbe0041723253","type":"movie","title":"Dune: Part Two","year":2024}
                    ]}}""",
                )

                path == "/library/metadata/9494/similar" -> jsonResponse(request, """{"MediaContainer":{"size":0}}""")

                else -> error("Unhandled request: ${request.method} ${request.url}")
            }
        }

        val serverApi = PlexServerApi(client, "Test TV")
        val discoverApi = PlexDiscoverApi(
            httpClient = client,
            deviceName = "Test TV",
            discoverBaseUrl = "https://discover.example.test",
            metadataBaseUrl = "https://metadata.example.test",
        )
        val repo = CatalogRepository(
            serverApi = serverApi,
            discoverApi = discoverApi,
            sessionProvider = { session },
            indexTtlMs = 60_000L,
            clock = { nowMs },
        )

        // 1. Category browse
        val sections = repo.sections()
        assertEquals(listOf("Movies", "TV Shows"), sections.map { it.title })
        val genres = repo.genres("1")
        assertEquals(listOf("Action", "Science Fiction"), genres.map { it.title })
        val sciFi = repo.browse("1", "18")
        assertEquals(1, sciFi.size)
        assertTrue(sciFi.single().onWatchlist)

        // 2. Discover rows build the GUID index once (1 pass per video section)
        val rows = repo.discoverRows()
        assertEquals(1, rows.size)
        assertEquals("Trending on Plex", rows.single().title)
        assertEquals(MediaAvailability.InLibrary("9494"), rows.single().items[0].availability)
        assertEquals(MediaAvailability.NotInLibrary, rows.single().items[1].availability)
        assertTrue(rows.single().items[1].onWatchlist)

        // 3. Search merges library + discover, reuses cached GUID index
        val searchItems = repo.search("Dune")
        assertEquals(2, searchItems.size)
        assertEquals(MediaAvailability.InLibrary("9494"), searchItems[0].availability)
        assertEquals(MediaAvailability.NotInLibrary, searchItems[1].availability)
        assertTrue(repo.search("   ").isEmpty())

        // 4. Related uses cast & crew picks plus server similar titles and excludes the source item itself
        val related = repo.related(searchItems[0])
        assertEquals(listOf("Dune: Part Two"), related.map { it.title })
        assertEquals(MediaAvailability.NotInLibrary, related.single().availability)

        // 5. Watchlist, readyFromWatchlist, requested
        val allWatchlist = repo.watchlist()
        assertEquals(2, allWatchlist.size)
        assertEquals(1755238573L, allWatchlist[0].libraryAddedAt)
        assertEquals(null, allWatchlist[1].libraryAddedAt)
        val ready = repo.readyFromWatchlist()
        assertEquals(listOf("Dune"), ready.map { it.title })
        assertEquals(MediaAvailability.InLibrary("9494"), ready.single().availability)
        assertEquals(1755238573L, ready.single().libraryAddedAt)
        val requested = repo.requested()
        assertEquals(listOf("Dune: Part Two"), requested.map { it.title })

        // Verify GUID index was only built once (1 request to section 1 /all + 1 request to section 2 /all)
        val indexCalls = recordedRequests.count {
            it.url.host == "server.example.test" &&
                (it.url.encodedPath == "/library/sections/1/all" || it.url.encodedPath == "/library/sections/2/all") &&
                it.url.queryParameter("genre") == null
        }
        assertEquals(2, indexCalls)

        // 6. Single lookup: cache hit uses 0 calls; cache miss falls back to /library/all?guid=
        assertEquals(MediaAvailability.InLibrary("9494"), repo.lookupAvailability(searchItems[0]))
        val newlyAdded = discoverItem("999999999999999999999999", "Newly Added", "plex://movie/999999999999999999999999")
        assertEquals(MediaAvailability.InLibrary("4242"), repo.lookupAvailability(newlyAdded))
        val fallbackCalls = recordedRequests.count { it.url.encodedPath == "/library/all" }
        assertEquals(1, fallbackCalls)
        // Now cached in index: second lookup needs no extra network call
        assertEquals(MediaAvailability.InLibrary("4242"), repo.lookupAvailability(newlyAdded))
        assertEquals(1, recordedRequests.count { it.url.encodedPath == "/library/all" })

        // 7. Add and remove watchlist mutate cached state and send PUT with discover ratingKey
        val brandNew = discoverItem("abcdef1234567890abcdef12", "New Film", "plex://movie/abcdef1234567890abcdef12")
        repo.addToWatchlist(brandNew)
        assertTrue(
            recordedRequests.any {
                it.method == "PUT" &&
                    it.url.encodedPath == "/actions/addToWatchlist" &&
                    it.url.queryParameter("ratingKey") == "abcdef1234567890abcdef12"
            },
        )
        repo.removeFromWatchlist(searchItems[0]) // works on a Library item via its plex:// guid!
        assertTrue(
            recordedRequests.any {
                it.method == "PUT" &&
                    it.url.encodedPath == "/actions/removeFromWatchlist" &&
                    it.url.queryParameter("ratingKey") == "5d776cac47dd6e001f6ee059"
            },
        )

        // 8. TTL expiry rebuilds the GUID index on next batch call
        nowMs += 61_000L
        repo.readyFromWatchlist()
        val indexCallsAfterTtl = recordedRequests.count {
            it.url.host == "server.example.test" &&
                (it.url.encodedPath == "/library/sections/1/all" || it.url.encodedPath == "/library/sections/2/all") &&
                it.url.queryParameter("genre") == null
        }
        assertEquals(4, indexCallsAfterTtl)
    }

    @Test
    fun genreArtSharesTrendingResultsAndMissesAcrossAliasesAndUsesLibraryForUnknownGenres() = runTest {
        val calls = ConcurrentHashMap<String, Int>()
        val action = "/library/categories/action/trending-action"
        val family = "/library/categories/family/trending-family"
        val library = "/library/sections/1/all"
        val first = "https://metadata-static.plex.tv/first.jpg"
        val second = "https://image.tmdb.org/t/p/original/second.jpg"
        val fallback = "/library/metadata/5/art/1"
        val client = fakeHttpClient { request ->
            val path = request.url.encodedPath
            calls.merge(path, 1, Int::plus)
            assertEquals("0", request.url.queryParameter("X-Plex-Container-Start"))
            if (path == library) {
                assertTrue(request.header("X-Plex-Token") == server.accessToken)
                assertEquals("3", request.url.queryParameter("X-Plex-Container-Size"))
                assertEquals("5", request.url.queryParameter("genre"))
                assertEquals("audienceRating:desc", request.url.queryParameter("sort"))
                jsonResponse(request, """{"MediaContainer":{"Metadata":[{"ratingKey":"5","art":"$fallback"}]}}""")
            } else {
                assertEquals("discover.example.test", request.url.host)
                assertTrue(request.header("X-Plex-Token") == session.authToken)
                assertEquals("10", request.url.queryParameter("X-Plex-Container-Size"))
                when (path) {
                    action -> jsonResponse(request, """{"MediaContainer":{"Metadata":[
                        {"ratingKey":"1","title":"Poster only","type":"movie","thumb":"$first"},
                        {"ratingKey":"2","title":"First","type":"movie","art":"$first","year":"unknown"},
                        {"ratingKey":"3","title":"Second","type":"show","art":"$second"}
                    ]}}""")
                    family -> jsonResponse(request, "{}", code = 404)
                    else -> error("Unexpected genre endpoint $path")
                }
            }
        }
        val repo = CatalogRepository(
            serverApi = PlexServerApi(client, "Test TV"),
            discoverApi = PlexDiscoverApi(client, "Test TV", discoverBaseUrl = "https://discover.example.test"),
            sessionProvider = { session },
        )

        val actionArt = async { repo.genreArt(server, "1", "1", "Action") }
        val adventureArt = async { repo.genreArt(server, "2", "2", "Adventure") }
        assertEquals(listOf(first, second), actionArt.await())
        assertEquals(listOf(first, second), adventureArt.await())
        assertEquals(emptyList<String>(), repo.genreArt(server, "1", "3", "Family"))
        assertEquals(emptyList<String>(), repo.genreArt(server, "2", "4", "Kids"))
        assertEquals(listOf(fallback), repo.genreArt(server, "1", "5", "Film Noir"))
        assertEquals(mapOf(action to 1, family to 1, library to 1), calls)
    }

    @Test
    fun discoverApiRefusesNonRelativeHubKeyToProtectAccountToken() = runTest {
        val client = fakeHttpClient { error("Should not execute network call") }
        val discoverApi = PlexDiscoverApi(
            httpClient = client,
            deviceName = "Test TV",
            discoverBaseUrl = "https://discover.example.test",
            metadataBaseUrl = "https://metadata.example.test",
        )

        val absoluteFailed = runCatching {
            discoverApi.fetchHubItems("account-token", "client-1", "https://evil.example/steal")
        }.exceptionOrNull()
        assertTrue(absoluteFailed is IOException)

        val protocolRelativeFailed = runCatching {
            discoverApi.fetchHubItems("account-token", "client-1", "//evil.example/steal")
        }.exceptionOrNull()
        assertTrue(protocolRelativeFailed is IOException)
    }

    private fun discoverItem(ratingKey: String, title: String, guid: String) = MediaItem(
        ratingKey = ratingKey,
        type = "movie",
        title = title,
        showTitle = null,
        summary = "",
        year = 2024,
        contentRating = null,
        seasonNumber = null,
        episodeNumber = null,
        durationMs = 0L,
        viewOffsetMs = 0L,
        artPath = null,
        landscapePath = null,
        posterPath = null,
        guid = guid,
        availability = MediaAvailability.NotInLibrary,
        onWatchlist = true,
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
