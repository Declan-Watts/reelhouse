package dev.wattz.plexui

import dev.wattz.plexui.data.MediaAvailability
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.watchnext.StoredProgram
import dev.wattz.plexui.data.watchnext.WATCH_NEXT_MAX
import dev.wattz.plexui.data.watchnext.decodeStoredProgram
import dev.wattz.plexui.data.watchnext.encodeStoredProgram
import dev.wattz.plexui.data.watchnext.isWatchNextArtName
import dev.wattz.plexui.data.watchnext.planWatchNext
import dev.wattz.plexui.data.watchnext.toWatchNextEntry
import dev.wattz.plexui.data.watchnext.watchNextEntries
import dev.wattz.plexui.ui.GMS_SEARCH_ACTION
import dev.wattz.plexui.ui.components.MainTab
import dev.wattz.plexui.ui.TitleEntry
import dev.wattz.plexui.ui.appLinkRoute
import dev.wattz.plexui.ui.resolveDebugRoute
import dev.wattz.plexui.ui.titleLink
import dev.wattz.plexui.ui.search.SEARCH_KEY_ROWS
import dev.wattz.plexui.ui.search.SEARCH_QUERY_MAX
import dev.wattz.plexui.ui.search.SEARCH_VOICE_KEY
import dev.wattz.plexui.ui.search.applySearchKey
import dev.wattz.plexui.ui.search.isLastSearchKeyColumn
import dev.wattz.plexui.ui.search.visibleSearchKeyRows
import dev.wattz.plexui.ui.search.voiceSearchQuery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** R4 GTV: Watch Next mapping and sync plan, app links, voice search. Pure rules only. */
class R4GtvTest {

    private fun item(
        key: String,
        type: String = "movie",
        title: String = "Dune",
        show: String? = null,
        showKey: String? = null,
        season: Int? = null,
        episode: Int? = null,
        offset: Long = 600_000,
        landscape: String? = "/library/metadata/$key/art/1",
        poster: String? = "/library/metadata/$key/thumb/1",
        inLibrary: Boolean = true,
    ) = MediaItem(
        ratingKey = key,
        type = type,
        title = title,
        showTitle = show,
        summary = "A summary",
        year = 2021,
        contentRating = null,
        seasonNumber = season,
        episodeNumber = episode,
        durationMs = 9_000_000,
        viewOffsetMs = offset,
        artPath = null,
        landscapePath = landscape,
        posterPath = poster,
        grandparentRatingKey = showKey,
        availability = if (inLibrary) MediaAvailability.InLibrary(key) else MediaAvailability.NotInLibrary,
    )

    // Watch Next mapping

    @Test
    fun movieMapsToContinueWithWideArtAndTitleLink() {
        val entry = item("3791").toWatchNextEntry("srv")!!
        assertEquals("3791", entry.key)
        assertEquals("Dune", entry.title)
        assertFalse(entry.episode)
        assertFalse(entry.next)
        assertEquals(600_000L, entry.positionMs)
        assertEquals(9_000_000L, entry.durationMs)
        assertEquals("reelhouse://detail/3791", entry.link)
        assertEquals("/library/metadata/3791/art/1", entry.artPath)
        assertTrue(entry.artWide)
        assertEquals("A summary", entry.description)
    }

    @Test
    fun episodeUsesShowTitleAndEpisodeLineAndOpensTheShow() {
        val entry = item("501", type = "episode", title = "Pilot", show = "Severance", showKey = "77", season = 1, episode = 4, offset = 0)
            .toWatchNextEntry("srv")!!
        assertEquals("Severance", entry.title)
        assertEquals("Pilot", entry.episodeTitle)
        assertEquals("S1 E4 · Pilot", entry.description)
        assertEquals(1, entry.seasonNumber)
        assertEquals(4, entry.episodeNumber)
        assertTrue("not started: next episode", entry.next)
        assertEquals("reelhouse://detail/77?episode=501", entry.link)
    }

    @Test
    fun posterArtIsTheFallbackAndOddItemsAreSkipped() {
        val poster = item("9", landscape = null).toWatchNextEntry("srv")!!
        assertEquals("/library/metadata/9/thumb/1", poster.artPath)
        assertFalse(poster.artWide)
        assertNull(item("9", landscape = null, poster = null).toWatchNextEntry("srv")!!.artPath)
        assertNull("not in the library", item("9", inLibrary = false).toWatchNextEntry("srv"))
        assertNull("only movies and episodes", item("9", type = "season").toWatchNextEntry("srv"))
        assertNull("key the link parser would refuse", item("9/../x").toWatchNextEntry("srv"))
    }

    @Test
    fun entriesAreDedupedAndCapped() {
        val items = (1..15).map { item("$it") } + item("1")
        val entries = watchNextEntries(items, "srv")
        assertEquals(WATCH_NEXT_MAX, entries.size)
        assertEquals(entries.map { it.key }.distinct(), entries.map { it.key })
    }

    @Test
    fun fingerprintFollowsWhatTheLauncherShows() {
        val a = item("1").toWatchNextEntry("srv")!!
        assertEquals(a.fingerprint, item("1").toWatchNextEntry("srv")!!.fingerprint)
        assertNotEquals(a.fingerprint, item("1", offset = 700_000).toWatchNextEntry("srv")!!.fingerprint)
        assertNotEquals("other server", a.fingerprint, item("1").toWatchNextEntry("other")!!.fingerprint)
    }

    @Test
    fun artNamesChangeWithTheArtAndOnlyOurNamesAreServed() {
        val a = item("1").toWatchNextEntry("srv")!!
        val b = item("1", landscape = "/library/metadata/1/art/2").toWatchNextEntry("srv")!!
        assertNotEquals(a.artName, b.artName)
        assertTrue(isWatchNextArtName(a.artName))
        assertFalse(isWatchNextArtName("../x-1"))
        assertFalse(isWatchNextArtName("1-1.jpg"))
        assertFalse(isWatchNextArtName(null))
    }

    // Sync plan

    @Test
    fun planInsertsNewUpdatesChangedAndDeletesGone() {
        val kept = item("1").toWatchNextEntry("srv")!!
        val changed = item("2", offset = 900_000).toWatchNextEntry("srv")!!
        val fresh = item("3").toWatchNextEntry("srv")!!
        val stored = mapOf(
            "1" to StoredProgram(11, kept.fingerprint),
            "2" to StoredProgram(12, "stale"),
            "4" to StoredProgram(14, "gone"),
        )
        val plan = planWatchNext(stored, listOf(kept, changed, fresh))
        assertEquals(listOf(fresh), plan.inserts)
        assertEquals(listOf(12L to changed), plan.updates)
        assertEquals(listOf(14L), plan.deletes)
    }

    @Test
    fun emptyListDeletesEverythingOurs() {
        val plan = planWatchNext(mapOf("1" to StoredProgram(1, "a"), "2" to StoredProgram(2, "b")), emptyList())
        assertTrue(plan.inserts.isEmpty() && plan.updates.isEmpty())
        assertEquals(setOf(1L, 2L), plan.deletes.toSet())
    }

    @Test
    fun storedProgramRoundTrips() {
        val program = StoredProgram(42, "a1b2")
        assertEquals(program, decodeStoredProgram(encodeStoredProgram(program)))
        assertNull(decodeStoredProgram("x:1"))
        assertNull(decodeStoredProgram(null))
    }

    // App links

    @Test
    fun titleLinksRoundTripToDetailRoutes() {
        val movie = titleLink(TitleEntry("3791"))
        val episode = titleLink(TitleEntry("77", episodeKey = "501"))
        assertEquals("detail/3791", appLinkRoute(VIEW, movie, null))
        assertEquals("detail/77?episode=501", appLinkRoute(VIEW, episode, null))
        assertNull("seasons are not linked", titleLink(TitleEntry("77", seasonKey = "8")))
    }

    @Test
    fun badTitleLinksOpenHome() {
        listOf(
            null,
            "https://example.com/detail/1",
            "reelhouse://detail/",
            "reelhouse://detail/12/34",
            "reelhouse://detail/12%2F..",
            "reelhouse://detail/12?season=3",
            "reelhouse://detail/12?episode=",
            "reelhouse://detail/12?episode=3&x=1",
            "reelhouse://player/12",
            "reelhouse://detail/" + "1".repeat(41),
        ).forEach { assertNull(it, appLinkRoute(VIEW, it, null)) }
        assertNull("unknown action", appLinkRoute("android.intent.action.MAIN", "reelhouse://detail/1", null))
    }

    @Test
    fun searchIntentsOpenSearchWithTheQuery() {
        assertEquals("search?q=the+bear", appLinkRoute(SEARCH, null, "  the bear "))
        assertEquals("search?q=dune", appLinkRoute(GMS_SEARCH_ACTION, null, "dune"))
        assertEquals("search", appLinkRoute(SEARCH, null, null))
        assertEquals("search", appLinkRoute(SEARCH, null, "\n\t "))
        val long = appLinkRoute(SEARCH, null, "a".repeat(250))!!
        assertEquals("search?q=" + "a".repeat(100), long)
    }

    @Test
    fun linkRoutesResolveThroughTheRoutePlumbing() {
        val search = resolveDebugRoute(appLinkRoute(SEARCH, null, "Avatar & co?"), isDebug = true, signedIn = true, hasServer = true)
        assertEquals(MainTab.Search, search.tab)
        assertEquals("Avatar & co?", search.searchQuery)
        val detail = resolveDebugRoute(appLinkRoute(VIEW, "reelhouse://detail/77?episode=501", null), isDebug = true, signedIn = true, hasServer = true)
        assertEquals("detail/77?episode=501", detail.destination)
        val signedOut = resolveDebugRoute("detail/77", isDebug = true, signedIn = false, hasServer = false)
        assertNull("signed out: Home handles sign in", signedOut.destination)
    }

    // Voice search

    @Test
    fun voiceRowOnlyWhenARecognizerExists() {
        assertEquals(SEARCH_KEY_ROWS, visibleSearchKeyRows(voiceAvailable = false))
        val withVoice = visibleSearchKeyRows(voiceAvailable = true)
        assertEquals(listOf(SEARCH_VOICE_KEY), withVoice.last())
        assertTrue("Right from Voice goes to the results", isLastSearchKeyColumn(SEARCH_VOICE_KEY))
        assertEquals("voice key never edits the query", "dune", applySearchKey("dune", SEARCH_VOICE_KEY))
    }

    @Test
    fun voiceResultBecomesTheQuery() {
        assertEquals("the bear", voiceSearchQuery(listOf("  ", " the bear ", "the beer")))
        assertNull(voiceSearchQuery(null))
        assertNull(voiceSearchQuery(emptyList()))
        assertEquals(SEARCH_QUERY_MAX, voiceSearchQuery(listOf("x".repeat(200)))!!.length)
    }

    private companion object {
        const val VIEW = "android.intent.action.VIEW"
        const val SEARCH = "android.intent.action.SEARCH"
    }
}
