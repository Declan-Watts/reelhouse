package dev.wattz.plexui

import dev.wattz.plexui.data.DownloadGroup
import dev.wattz.plexui.data.DownloadItem
import dev.wattz.plexui.data.DownloadKind
import dev.wattz.plexui.data.DownloadState
import dev.wattz.plexui.data.DownloadViewer
import dev.wattz.plexui.data.DownloadsRepository
import dev.wattz.plexui.data.DownloadsResult
import dev.wattz.plexui.data.DownloadsSnapshot
import dev.wattz.plexui.data.MediaAvailability
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.MediaRow
import dev.wattz.plexui.data.CardStyle
import dev.wattz.plexui.data.PlexIdentity
import dev.wattz.plexui.data.PlexServerApi
import dev.wattz.plexui.data.bestDownloadMatch
import dev.wattz.plexui.data.downloadSections
import dev.wattz.plexui.data.homeDownloads
import dev.wattz.plexui.data.parseDownloads
import dev.wattz.plexui.data.parseIsoMs
import dev.wattz.plexui.ui.components.MainTab
import dev.wattz.plexui.ui.downloads.DownloadsEntry
import dev.wattz.plexui.ui.downloads.downloadBadge
import dev.wattz.plexui.ui.downloads.downloadOpenTarget
import dev.wattz.plexui.ui.downloads.downloadProgressFraction
import dev.wattz.plexui.ui.downloads.downloadStateLine
import dev.wattz.plexui.ui.downloads.downloadsEntries
import dev.wattz.plexui.ui.downloads.downloadsMessage
import dev.wattz.plexui.ui.downloads.downloadsRowKeys
import dev.wattz.plexui.ui.home.HomeMediaRowKind
import dev.wattz.plexui.ui.home.HomeRow
import dev.wattz.plexui.ui.home.withDownloadsRow
import dev.wattz.plexui.ui.kit.Vocabulary
import dev.wattz.plexui.ui.resolveDebugRoute
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class R9DownloadsTest {
    private val now = parseIsoMs("2026-12-08T11:19:37.909Z")!!

    // Shapes as the live relay sends them (values changed; no keys or paths in the contract).
    private val body = """
        {"updatedAt":"2026-12-08T11:19:37.909Z","warnings":[],"items":[
          {"id":"movie:tmdb:1","kind":"movie","title":"Dune","year":2021,"guids":{"tmdb":1,"imdb":"tt1"},"state":"downloading","progress":42.4,"sizeBytes":100,"sizeLeftBytes":58,"etaSeconds":750,"updatedAt":"2026-12-08T11:19:37.909Z","requestedBy":"Viewer","requestedAt":"2026-12-07T10:00:00.000Z"},
          {"id":"episode:tvdb:9:3:7","kind":"episode","title":"The Apothecary Diaries","year":2023,"season":3,"episode":7,"episodeTitle":"The Bet","guids":{"tmdb":2,"tvdb":9},"state":"paused","progress":0,"updatedAt":"2026-12-08T11:19:37.909Z"},
          {"id":"movie:tmdb:3","kind":"movie","title":"Backrooms","year":2026,"guids":{"tmdb":3},"state":"importing","progress":100,"updatedAt":"2026-12-08T11:19:37.909Z"},
          {"id":"movie:tmdb:4","kind":"movie","title":"Sharknado 2","year":2014,"guids":{"tmdb":4},"state":"failed","message":"Could not move to Plex","updatedAt":"2026-12-08T11:19:37.909Z","requestedBy":"kim","requestedAt":"2026-11-03T00:54:02.000Z"},
          {"id":"movie:tmdb:5","kind":"movie","title":"Old Failure","guids":{"tmdb":5},"state":"failed","updatedAt":"2026-12-08T11:19:37.909Z"},
          {"id":"movie:tmdb:6","kind":"movie","title":"Drummer Boy","year":2026,"guids":{"tmdb":6},"state":"ready","updatedAt":"2026-12-08T08:07:25Z","requestedBy":"rob"},
          {"id":"season:tvdb:7:1","kind":"season","title":"Tomb Raider","season":1,"guids":{"tmdb":7,"tvdb":7},"state":"searching","requestedBy":"rob","requestedAt":"2026-12-08T03:45:13.000Z","updatedAt":"2026-12-08T03:45:13.000Z"},
          {"id":"movie:tmdb:8","kind":"movie","title":"Pending One","guids":{"tmdb":8},"state":"requested","requestedBy":"viewer","updatedAt":"2026-12-08T09:00:00Z"},
          {"id":"movie:tmdb:9","kind":"movie","title":"Queued One","guids":{"tmdb":9},"state":"queued","updatedAt":"2026-12-08T11:19:37.909Z"},
          {"id":"movie:tmdb:10","kind":"movie","title":"Recent Failure","guids":{"tmdb":10},"state":"failed","message":"Download failed","updatedAt":"2026-12-08T10:00:00Z"},
          {"id":"x","kind":"movie","title":"Unknown state","guids":{},"state":"exploded","updatedAt":"2026-12-08T10:00:00Z"},
          {"id":"movie:tmdb:1","kind":"movie","title":"Dune duplicate","guids":{"tmdb":1},"state":"queued"}
        ]}
    """.trimIndent()

    private val snapshot = parseDownloads(body)
    private val viewer = DownloadViewer.of(PlexIdentity(username = "viewer", title = "The Viewer"), emptyList())

    private fun item(id: String) = snapshot.items.first { it.id == id }

    private fun media(title: String, type: String, year: Int?, inLibrary: Boolean, guid: String? = null) = MediaItem(
        ratingKey = if (inLibrary) "lib-$title" else "disc-$title",
        type = type,
        title = title,
        showTitle = null,
        summary = "",
        year = year,
        contentRating = null,
        seasonNumber = null,
        episodeNumber = null,
        durationMs = 0,
        viewOffsetMs = 0,
        artPath = null,
        landscapePath = null,
        posterPath = "/poster",
        guid = guid,
        availability = if (inLibrary) MediaAvailability.InLibrary("lib-$title") else MediaAvailability.NotInLibrary,
    )

    @Test
    fun parsesTheRelayContractLeniently() {
        assertEquals(10, snapshot.items.size) // unknown state dropped, duplicate id dropped
        val dune = item("movie:tmdb:1")
        assertEquals(DownloadKind.MOVIE, dune.kind)
        assertEquals(DownloadState.DOWNLOADING, dune.state)
        assertEquals(42, dune.progress)
        assertEquals(750L, dune.etaSeconds)
        assertEquals(1L, dune.tmdb)
        assertEquals("tt1", dune.imdb)
        val episode = item("episode:tvdb:9:3:7")
        assertEquals(3, episode.season)
        assertEquals(7, episode.episode)
        assertEquals(9L, episode.tvdb)
        assertEquals(now, snapshot.updatedAtMs)
    }

    @Test
    fun stateLinesReadNaturally() {
        assertEquals("Downloading 42%, about 12 min left", downloadStateLine(item("movie:tmdb:1")))
        assertEquals("Paused at 0%", downloadStateLine(item("episode:tvdb:9:3:7")))
        assertEquals("Moving to Plex", downloadStateLine(item("movie:tmdb:3")))
        assertEquals("Failed: Could not move to Plex", downloadStateLine(item("movie:tmdb:4")))
        assertEquals("Failed", downloadStateLine(item("movie:tmdb:5")))
        assertEquals("Ready to watch", downloadStateLine(item("movie:tmdb:6")))
        assertEquals("Searching", downloadStateLine(item("season:tvdb:7:1")))
        assertEquals("Waiting for approval", downloadStateLine(item("movie:tmdb:8")))
        assertEquals("In the queue", downloadStateLine(item("movie:tmdb:9")))
        val base = item("movie:tmdb:1")
        assertEquals("Downloading 42%", downloadStateLine(base.copy(etaSeconds = null)))
        assertEquals("Downloading 42%, less than 1 min left", downloadStateLine(base.copy(etaSeconds = 30)))
        assertEquals("Downloading 42%, about 1h 5m left", downloadStateLine(base.copy(etaSeconds = 3_900)))
        assertEquals("Stalled at 42%", downloadStateLine(base.copy(message = "Download is stalled")))
        val allLines = snapshot.items.map(::downloadStateLine) + listOf(
            Vocabulary.DOWNLOADS_HOME_NETWORK, Vocabulary.DOWNLOADS_NOT_ALLOWED, Vocabulary.DOWNLOADS_UNAVAILABLE,
            Vocabulary.DOWNLOADS_EMPTY, Vocabulary.DOWNLOADS_NOT_FOUND,
        )
        assertTrue(allLines.none { it.contains('—') })
    }

    @Test
    fun badgesAndProgress() {
        assertEquals("S3 E7", downloadBadge(item("episode:tvdb:9:3:7")))
        assertEquals("Season 1", downloadBadge(item("season:tvdb:7:1")))
        assertNull(downloadBadge(item("movie:tmdb:1")))
        assertEquals(0.42f, downloadProgressFraction(item("movie:tmdb:1")), 0.001f)
        assertEquals(0f, downloadProgressFraction(item("movie:tmdb:3")), 0f)
    }

    @Test
    fun homeRowShowsOnlyYoursInStateOrder() {
        // Yours: Dune (downloading, requestedBy "Viewer"), Pending One (waiting for approval, "viewer").
        assertEquals(listOf("movie:tmdb:1", "movie:tmdb:8"), homeDownloads(snapshot, viewer::owns, now).map { it.id })

        // Someone else's downloading, paused, queued, moving, ready and failed titles are never on Home.
        val nobody = DownloadViewer.of(PlexIdentity(username = "nobody", title = "Nobody"), emptyList())
        assertTrue(homeDownloads(snapshot, nobody::owns, now).isEmpty())
        val ids = homeDownloads(snapshot, viewer::owns, now).map { it.id }
        assertFalse("episode:tvdb:9:3:7" in ids)
        assertFalse("movie:tmdb:9" in ids)

        // Every state of the viewer's own: downloading, paused, queued, moving, ready (48 h),
        // searching or waiting for approval, then failed (48 h). Older ready and failed stay off.
        val all = homeDownloads(snapshot, { true }, now).map { it.id }
        assertEquals(
            listOf(
                "movie:tmdb:1", "episode:tvdb:9:3:7", "movie:tmdb:9", // downloading, paused, queued
                "movie:tmdb:3", // moving to Plex
                "movie:tmdb:6", // ready
                "season:tvdb:7:1", "movie:tmdb:8", // searching, waiting for approval
                "movie:tmdb:10", // failed in the last 48 h
            ),
            all,
        )
        assertFalse("movie:tmdb:4" in all) // failed weeks ago
        assertFalse("movie:tmdb:5" in all) // failed with no real timestamp
        // Two days later the ready title has dropped off.
        assertFalse("movie:tmdb:6" in homeDownloads(snapshot, { true }, now + 49L * 3_600_000L).map { it.id })
    }

    @Test
    fun homeRowCountsWatchlistTitlesAsYours() {
        val watcher = DownloadViewer.of(null, listOf(media("Queued One", "movie", null, inLibrary = false)))
        assertEquals(listOf("movie:tmdb:9"), homeDownloads(snapshot, watcher::owns, now).map { it.id })
    }

    @Test
    fun downloadsTabSitsRightAfterWatchlist() {
        assertEquals(listOf("Home", "Browse", "Search", "Watchlist", "Downloads"), MainTab.entries.map { it.label })
        // Builds without reelhouse.relayUrl hide the tab, so its debug route opens nothing.
        val shown = DownloadsRepository.enabled
        assertEquals(shown, MainTab.Downloads in MainTab.shown)
        val route = resolveDebugRoute("downloads", isDebug = true, signedIn = true, hasServer = true)
        assertEquals(if (shown) MainTab.Downloads else null, route.tab)
        assertNull(route.destination)
    }

    @Test
    fun screenSectionsPutYoursFirstAndCollapseStillLooking() {
        val sections = downloadSections(snapshot, viewer::owns, now)
        assertEquals(listOf(true, false), sections.map { it.yours })
        val yours = sections[0]
        assertEquals(listOf(DownloadGroup.ACTIVE, DownloadGroup.LOOKING), yours.groups.map { it.group })
        assertEquals(listOf("movie:tmdb:1"), yours.groups[0].items.map { it.id })
        assertEquals(listOf("movie:tmdb:8"), yours.groups[1].items.map { it.id }) // requestedBy matches case-insensitively
        val others = sections[1]
        assertEquals(
            listOf(DownloadGroup.ACTIVE, DownloadGroup.MOVING, DownloadGroup.READY, DownloadGroup.FAILED, DownloadGroup.LOOKING),
            others.groups.map { it.group },
        )
        assertEquals(listOf("episode:tvdb:9:3:7", "movie:tmdb:9"), others.groups[0].items.map { it.id })
        // Failed: newest first, undated last.
        assertEquals(listOf("movie:tmdb:10", "movie:tmdb:4", "movie:tmdb:5"), others.groups[3].items.map { it.id })

        // W12: everyone else's searching and requested titles sit under one collapsed "Still looking" line.
        val collapsed = downloadsEntries(sections, emptyList(), emptySet(), lookingExpanded = false)
        val looking = collapsed.filterIsInstance<DownloadsEntry.Looking>()
        assertEquals(listOf(1), looking.map { it.count })
        assertFalse(collapsed.any { it is DownloadsEntry.Row && it.row.lead.state == DownloadState.SEARCHING })
        // Yours shows its own waiting request inline.
        assertTrue(collapsed.any { it is DownloadsEntry.Row && it.row.lead.id == "movie:tmdb:8" })
        val expanded = downloadsEntries(sections, emptyList(), emptySet(), lookingExpanded = true)
        assertTrue(expanded.any { it is DownloadsEntry.Row && it.row.lead.id == "season:tvdb:7:1" })
        assertEquals(expanded.size, expanded.map { it.key }.toSet().size)
    }

    @Test
    fun watchlistTitlesCountAsYours() {
        val watchlistViewer = DownloadViewer.of(null, listOf(media("Backrooms", "movie", 2025, inLibrary = false)))
        assertTrue(watchlistViewer.owns(item("movie:tmdb:3")))
        assertFalse(watchlistViewer.owns(item("movie:tmdb:9")))
        val showViewer = DownloadViewer.of(null, listOf(media("Tomb Raider", "show", null, inLibrary = false)))
        assertTrue(showViewer.owns(item("season:tvdb:7:1")))
    }

    @Test
    fun matchingAndOpenTargets() {
        val library = media("Drummer Boy", "movie", 2026, inLibrary = true, guid = "plex://movie/abc")
        val discover = media("Drummer Boy", "movie", 2026, inLibrary = false, guid = "plex://movie/abc")
        val wrongKind = media("Drummer Boy", "show", 2026, inLibrary = false)
        assertSame(library, bestDownloadMatch(item("movie:tmdb:6"), listOf(wrongKind, discover, library)))
        assertNull(bestDownloadMatch(item("movie:tmdb:6"), listOf(wrongKind)))
        // Ready opens the server title; anything else opens the title page.
        assertSame(library, downloadOpenTarget(item("movie:tmdb:6"), library))
        val queued = downloadOpenTarget(item("movie:tmdb:9"), library)!!
        assertEquals(MediaAvailability.NotInLibrary, queued.availability)
        assertNull(downloadOpenTarget(item("movie:tmdb:9"), null))
    }

    @Test
    fun homeRowSitsRightAfterContinueWatching() {
        val continueRow = HomeRow.Media(MediaRow(PlexServerApi.ROW_CONTINUE_WATCHING, "Continue Watching", CardStyle.LANDSCAPE_16_9, emptyList()), HomeMediaRowKind.CONTINUE_WATCHING)
        val other = HomeRow.Media(MediaRow("recent", "Recently added", CardStyle.POSTER_2_3, emptyList()), HomeMediaRowKind.RECENTLY_ADDED)
        val downloads = HomeRow.Downloads(listOf(item("movie:tmdb:1")))
        assertEquals(listOf(continueRow, downloads, other), withDownloadsRow(listOf(continueRow, other), downloads))
        assertEquals(listOf(downloads, other), withDownloadsRow(listOf(other), downloads))
        assertEquals(listOf(other), withDownloadsRow(listOf(other), null))
        assertEquals(
            listOf("downloads_movie:tmdb:1", "downloads_see_all"),
            downloadsRowKeys(downloads.id, downloads.items),
        )
    }

    @Test
    fun homeNetworkFallbackAndMessages() {
        assertEquals(Vocabulary.DOWNLOADS_HOME_NETWORK, downloadsMessage(DownloadsResult.Away, hasItems = false))
        assertEquals(Vocabulary.DOWNLOADS_NOT_ALLOWED, downloadsMessage(DownloadsResult.Unauthorized, hasItems = false))
        assertEquals(Vocabulary.DOWNLOADS_EMPTY, downloadsMessage(DownloadsResult.Loaded(DownloadsSnapshot(now, emptyList())), hasItems = false))
        assertNull(downloadsMessage(DownloadsResult.Loaded(snapshot), hasItems = true))
        assertNull(downloadsMessage(null, hasItems = false))
    }

    private class Fake(var respond: (okhttp3.Request) -> Response) : Interceptor {
        val requests = mutableListOf<okhttp3.Request>()
        override fun intercept(chain: Interceptor.Chain): Response {
            requests += chain.request()
            return respond(chain.request())
        }
    }

    private fun reply(request: okhttp3.Request, code: Int, json: String = "{}") = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message("x")
        .body(json.toResponseBody("application/json".toMediaType()))
        .build()

    private fun repository(fake: Fake) = DownloadsRepository(
        OkHttpClient.Builder().addInterceptor(fake).build(),
        "http://relay.test:8790/",
    )

    @Test
    fun repositorySendsTheTokenOnlyInTheHeader() = runTest {
        val fake = Fake { reply(it, 200, body) }
        val result = repository(fake).refresh("secret-token")
        assertTrue(result is DownloadsResult.Loaded)
        val request = fake.requests.single()
        assertEquals("http://relay.test:8790/v1/downloads", request.url.toString())
        assertEquals("secret-token", request.header("X-Plex-Token"))
        assertFalse(request.url.toString().contains("secret"))
    }

    @Test
    fun repositoryFallsBackToTheHomeNetworkMessage() = runTest {
        val fake = Fake { throw IOException("unreachable") }
        val repo = repository(fake)
        assertEquals(DownloadsResult.Away, repo.refresh("t"))
        fake.respond = { reply(it, 502) }
        assertEquals(DownloadsResult.Away, repo.refresh("t"))
        fake.respond = { reply(it, 401) }
        assertEquals(DownloadsResult.Unauthorized, repo.refresh("t"))
        fake.respond = { reply(it, 200, "not json") }
        assertEquals(DownloadsResult.Unavailable, repo.refresh("t"))
    }

    @Test
    fun oneBlipKeepsTheLastListAndTheSecondShowsTheMessage() = runTest {
        val fake = Fake { reply(it, 200, body) }
        val repo = repository(fake)
        val loaded = repo.refresh("t")
        fake.respond = { throw IOException("blip") }
        assertSame(loaded, repo.refresh("t"))
        assertEquals(DownloadsResult.Away, repo.refresh("t"))
    }

    @Test
    fun itemDefaults() {
        val bare = DownloadItem(id = "a", kind = DownloadKind.MOVIE, title = "A", state = DownloadState.QUEUED)
        assertEquals("In the queue", downloadStateLine(bare))
    }
}
