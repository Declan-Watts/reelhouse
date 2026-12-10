package dev.wattz.plexui

import dev.wattz.plexui.data.*
import dev.wattz.plexui.ui.TitleEntry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class DCatalogTest {
    private val server = SelectedServer("one", "Test", "https://server.example.test", "fake-server")
    private val session = CatalogSession("fake-account", server, "client")

    @Test fun usesBrowseHeadersCharacterOffsetsAndCollectionOrder() = runBlocking {
        val api = PlexServerApi(client { request ->
            val url = request.url
            when (url.encodedPath) {
                "/library/sections/1/all" -> {
                    assertEquals("3", request.header("X-Plex-Container-Start"))
                    assertEquals("2", request.header("X-Plex-Container-Size"))
                    assertNull(url.queryParameter("X-Plex-Container-Start"))
                    assertEquals("2,7", url.queryParameter("genre"))
                    assertEquals("1", url.queryParameter("unwatched"))
                    assertEquals("titleSort", url.queryParameter("sort"))
                    response(request, """{"offset":3,"totalSize":11,"Metadata":[${movie("old")},${movie("new")}]}""")
                }
                "/library/sections/1/firstCharacter" -> {
                    assertEquals("2,7", url.queryParameter("genre"))
                    assertEquals("1", url.queryParameter("unwatched"))
                    response(request, """{"Directory":[{"title":"#","size":3},{"title":"A","size":8}]}""")
                }
                "/library/collections/8/children" -> {
                    assertNull(url.encodedQuery)
                    response(request, """{"offset":0,"totalSize":2,"Metadata":[${movie("z")},${movie("a")}]}""")
                }
                else -> error(url.encodedPath)
            }
        }, "Test")
        val query = LibraryQuery(unwatched = true, genreIds = listOf("2", "7"))
        val page = api.fetchLibraryPage(server, "client", "1", query, 3, 2, setOf("old"))
        assertEquals(listOf("new"), page.items.map { it.ratingKey })
        assertEquals(11, page.totalSize)
        assertEquals(5, page.nextOffset)
        val repeated = api.fetchLibraryPage(server, "client", "1", query, 3, 2, setOf("old", "new"))
        assertEquals(emptyList<MediaItem>(), repeated.items)
        assertNull(repeated.nextOffset)
        assertEquals(listOf(FirstCharacter("#", 3, 0), FirstCharacter("A", 8, 3)),
            api.fetchFirstCharacters(server, "client", "1", query))
        assertEquals(listOf("z", "a"), api.fetchCollectionPage(server, "client", "8").items.map { it.ratingKey })
        assertEquals(listOf(GenreGroup("Science Fiction", "science-fiction", listOf("2", "7"))),
            mergeGenreGroups(listOf(LibraryGenre("2", "Sci-Fi"), LibraryGenre("7", "Science Fiction"))))
    }

    @Test fun normalizesEntriesAndLoadsHeaderBeforeEpisodes() = runBlocking {
        val calls = Collections.synchronizedList(mutableListOf<String>())
        val episode = """{"ratingKey":"e","type":"episode","title":"Pilot","parentRatingKey":"s","grandparentRatingKey":"show"}"""
        val season = """{"ratingKey":"s","type":"season","title":"Season","index":1,"parentRatingKey":"show"}"""
        val api = PlexServerApi(client { request ->
            val url = request.url
            calls.add(url.encodedPath + (url.encodedQuery?.let { "?$it" } ?: ""))
            val metadata = when (url.pathSegments.last()) {
                "e", "allLeaves" -> episode
                "s", "children" -> season
                else -> """{"ratingKey":"show","type":"show","title":"Test","OnDeck":{"Metadata":$episode},
                    "Image":[{"type":"clearLogo","url":"/image/logo"}]}"""
            }
            response(request, """{"Metadata":[$metadata]}""")
        }, "Test")
        assertEquals(TitleEntry("show", "s", "e"), api.resolveEntry(server, "client", "e"))
        assertEquals(TitleEntry("show", seasonKey = "s"), api.resolveEntry(server, "client", "s"))
        calls.clear()
        val header = api.fetchShowHeader(server, "client", "show")
        assertEquals("/image/logo", header.onDeckEpisode?.clearLogoPath)
        assertEquals(listOf("/library/metadata/show?includeOnDeck=1"), calls)
        val seasonResult = api.fetchShowEpisodes(server, "client", "show").single()
        assertEquals("e", seasonResult.episodes.single().ratingKey)
        assertEquals(1, seasonResult.episodes.single().parentIndex)
        assertEquals(listOf("/library/metadata/show/allLeaves", "/library/metadata/show/children"), calls.drop(1).sorted())
    }

    @Test fun stagesSearchAndCancelsTheSupersededGeneration() = runBlocking {
        val releaseCatalog = CountDownLatch(1)
        val catalog = repository(client { request ->
            val url = request.url
            val query = url.queryParameter("query")
            when (url.encodedPath) {
                "/hubs/search" -> {
                    assertEquals("30", url.queryParameter("limit"))
                    val items = if (query == "Top Gun") {
                        listOf(movie("gear", "Top Gear"), movie("gun", "Top Gun Maverick"), movie("xx", "Something Else"))
                    } else emptyList()
                    response(request, """{"Hub":[{"type":"movie","Metadata":[${items.joinToString(",")}]}]}""")
                }
                "/library/search" -> {
                    if (query == "Top Gun") releaseCatalog.await(5, TimeUnit.SECONDS)
                    response(request, """{"SearchResults":[]}""")
                }
                else -> response(request, """{"Directory":[]}""")
            }
        })
        val stream = Channel<StagedSearch>(Channel.UNLIMITED)
        val first = launch { catalog.searchStaged("Top Gun").collect { stream.send(it) } }
        try {
            val pending = withTimeout(4_000) { stream.receive() }
            assertEquals(SearchSource.Pending, pending.server)
            val local = withTimeout(4_000) { stream.receive() }
            assertEquals(listOf("Top Gun Maverick", "Top Gear"), (local.server as SearchSource.Loaded).items.map { it.title })
            assertEquals(SearchSource.Pending, local.catalog)
            val stages = mutableListOf<StagedSearch>()
            withTimeout(4_000) { catalog.searchStaged("zzzzqq").collect { stages.add(it) } }
            assertEquals(2L, stages.last().generation)
            assertEquals(SearchSource.Loaded(emptyList()), stages.last().server)
            assertEquals(SearchSource.Loaded(emptyList()), stages.last().catalog)
            // Cancellation of the superseded search lands asynchronously; give it a moment.
            withTimeout(2_000) { while (first.isActive) delay(10) }
            assertFalse(first.isActive)
        } finally {
            releaseCatalog.countDown()
            first.cancel()
        }
    }

    @Test fun partialOrStaleIndexKeepsUnconfirmedAvailabilityUnknown() = runBlocking {
        val stamp = AtomicInteger(1)
        val mode = AtomicInteger(0)
        val catalog = repository(client { request ->
            if (request.url.encodedPath == "/library/sections") {
                response(request, """{"Directory":[{"key":"1","title":"Movies","type":"movie","contentChangedAt":${stamp.get()}}]}""")
            } else if (mode.get() == 2) {
                response(request, "{}", 500)
            } else {
                val total = if (mode.get() == 0) 2 else 1
                response(request, """{"size":1,"totalSize":$total,"Metadata":[${movie("available")}]}""")
            }
        })
        assertEquals(Availability.Unknown, catalog.availability(cloud("absent")))
        assertEquals(Availability.Available("available"), catalog.availability(cloud("available")))
        mode.set(1)
        assertEquals(Availability.Missing, catalog.availability(cloud("absent"), refresh = true))
        stamp.incrementAndGet()
        mode.set(2)
        assertEquals(Availability.Unknown, catalog.availability(cloud("absent"), refresh = true))
        assertEquals(Availability.Unknown, catalog.availability(cloud("available")))
    }

    @Test fun mergesOldWatchlistFetchUnderNewerWrite() = runBlocking {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val catalog = repository(client { request ->
            if (request.url.encodedPath == "/library/sections/watchlist/all") {
                started.countDown()
                check(release.await(4, TimeUnit.SECONDS))
                response(request, """{"size":2,"totalSize":2,"Metadata":[${movie("z")},${movie("a")}]}""")
            } else {
                assertEquals("PUT", request.method)
                assertEquals("/actions/addToWatchlist", request.url.encodedPath)
                response(request, "{}")
            }
        })
        val refresh = async { catalog.watchlistStore.refresh() }
        try {
            // The intercepted network call starts on OkHttp after the coroutine enters the service.
            val version = catalog.watchlistStore.state.value.version
            withContext(Dispatchers.IO) {
                assertTrue(started.await(3, TimeUnit.SECONDS))
            }
            catalog.watchlistStore.add(cloud("new"))
            val updated = catalog.watchlistStore.state.value.version
            assertTrue(updated > version)
            release.countDown()
            assertEquals(listOf("new", "z", "a"), refresh.await().items.map { it.ratingKey })
            assertEquals(Membership.Member, catalog.membership("new"))
            assertEquals(Membership.NotMember, catalog.membership("missing"))
        } finally {
            release.countDown()
        }
    }

    @Test fun sortsSavedTimestampsAndKeepsMissingInProviderOrder() = runBlocking {
        val items = listOf(
            movie("empty1"),
            movie("old").replace("}", ",\"watchlistedAt\":100}"),
            movie("empty2"),
            movie("recent").replace("}", ",\"UserState\":{\"watchlistedAt\":300}}"),
        )
        val api = PlexDiscoverApi(client { request ->
            response(request, """{"size":4,"totalSize":4,"Metadata":[${items.joinToString(",")}]}""")
        }, "Test")
        assertEquals(listOf("recent", "old", "empty1", "empty2"),
            api.fetchWatchlist(session.authToken, session.clientId).map { it.ratingKey })
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun queuesUndoExpiryFailureRetryAndScopeCancellation() = runTest {
        val writes = mutableListOf<String>()
        var fail = true
        var active = session
        var writeGate: CompletableDeferred<Unit>? = null
        val queue = MutationQueue(backgroundScope, { active }, { _, action ->
            writes.add(action.key)
            if (fail) error("Rejected")
            writeGate?.await()
        })
        val first = LibraryMutation.Watched("one", true)
        queue.enqueue(first)
        assertEquals(WatchState.Watched,
            applyMutationOverlay(listOf(cloud("one")), queue.state.value).single().watchState)
        advanceTimeBy(4_999)
        assertTrue(writes.isEmpty())
        assertTrue(queue.undo())
        advanceTimeBy(1)
        runCurrent()
        assertTrue(writes.isEmpty())
        queue.enqueue(first)
        queue.enqueue(LibraryMutation.Watched("two", true))
        runCurrent()
        assertEquals(listOf("one"), writes)
        assertEquals(first, queue.state.value.failure?.action)
        assertNull(queue.state.value.committed)
        fail = false
        assertTrue(queue.retry())
        assertTrue(queue.cancelWatched("two"))
        runCurrent()
        assertEquals(listOf("one", "one"), writes)
        assertEquals(MutationCommit(first, 1, server.id, 0), queue.state.value.committed)
        queue.enqueue(first)
        active = session.copy(server = server.copy(id = "two"))
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(listOf("one", "one"), writes)

        val gate = CompletableDeferred<Unit>()
        writeGate = gate
        queue.enqueue(first)
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(listOf(first), queue.state.value.inFlight)
        queue.reset()
        gate.complete(Unit)
        runCurrent()
        assertNull(queue.state.value.committed)

        queue.enqueue(first)
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(MutationCommit(first, 2, active.server.id, 1), queue.state.value.committed)
    }

    @Test fun interceptsContinueRemovalAndDryRunAndWritesBulkEpisodeKeys() = runBlocking {
        val dryRun = mutableListOf<String>()
        val requests = Collections.synchronizedList(mutableListOf<Pair<String, String?>>())
        val client = client { request ->
            val url = request.url
            requests.add(request.method to (url.queryParameter("ratingKey") ?: url.queryParameter("key")))
            response(request, "{}")
        }
        val serverApi = PlexServerApi(client, "Test", dryRunWrite = { method, path, key ->
            dryRun.add("$method $path key=$key")
            key == "dry"
        })
        serverApi.removeFromContinueWatching(server, "client", "dry")
        serverApi.removeFromContinueWatching(server, "client", "episode")
        val repo = CatalogRepository(serverApi, PlexDiscoverApi(client, "Test"), { session })
        val progress = mutableListOf<Pair<Int, Int>>()
        repo.markEpisodes(listOf(PlexMetadataDto(ratingKey = "e1", type = "episode"), PlexMetadataDto(ratingKey = "e2", type = "episode")), true) { done, total ->
            progress.add(done to total)
        }
        assertEquals("PUT /actions/removeFromContinueWatching key=dry", dryRun.first())
        assertEquals(listOf("PUT" to "episode", "GET" to "e1", "GET" to "e2"), requests)
        assertEquals(listOf(0 to 2, 1 to 2, 2 to 2), progress)
    }

    private fun cloud(key: String): MediaItem = PlexMetadataDto(
        ratingKey = key, title = key, type = "movie", guid = "plex://movie/$key",
    ).toMediaItem(availability = MediaAvailability.NotInLibrary)

    private fun movie(key: String, title: String = key): String =
        """{"ratingKey":"$key","title":"$title","type":"movie","guid":"plex://movie/$key"}"""

    private fun repository(client: OkHttpClient): CatalogRepository = CatalogRepository(
        PlexServerApi(client, "Test"), PlexDiscoverApi(client, "Test", discoverBaseUrl = "https://discover.example.test"),
        sessionProvider = { session },
    )

    private fun client(handler: (Request) -> Response): OkHttpClient =
        OkHttpClient.Builder().addInterceptor { handler(it.request()) }.build()

    private fun response(request: Request, container: String, code: Int = 200): Response = Response.Builder()
        .protocol(Protocol.HTTP_1_1).request(request).code(code).message("Fixture")
        .body("""{"MediaContainer":$container}""".toResponseBody()).build()
}
