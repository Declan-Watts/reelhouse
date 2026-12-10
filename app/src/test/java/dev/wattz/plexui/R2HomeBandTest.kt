package dev.wattz.plexui

import dev.wattz.plexui.data.CardStyle
import dev.wattz.plexui.data.MediaAvailability
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.MediaRow
import dev.wattz.plexui.data.PlexServerApi
import dev.wattz.plexui.ui.home.BandResumeFocusKey
import dev.wattz.plexui.ui.home.HomeCopy
import dev.wattz.plexui.ui.home.HomeRow
import dev.wattz.plexui.ui.home.assembleHomeRows
import dev.wattz.plexui.ui.home.HeroHint
import dev.wattz.plexui.ui.home.bandFocusKey
import dev.wattz.plexui.ui.home.heroGeometry
import dev.wattz.plexui.ui.home.homeHeroFor
import dev.wattz.plexui.ui.home.bandMetaLine
import dev.wattz.plexui.ui.home.bandResumeLine
import dev.wattz.plexui.ui.home.continueBadgeLabel
import dev.wattz.plexui.ui.home.homeEpisodeCode
import dev.wattz.plexui.ui.home.homeTimeLeft
import dev.wattz.plexui.ui.home.tonightBand
import dev.wattz.plexui.ui.home.withoutBandResume
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class R2HomeBandTest {
    private val now = 1_000_000L

    private fun item(
        key: String,
        type: String = "movie",
        art: String? = "/art/$key",
        added: Long? = null,
        inLibrary: Boolean = true,
        viewOffsetMs: Long = 0L,
        durationMs: Long = 0L,
        seasonNumber: Int? = null,
        episodeNumber: Int? = null,
    ) = MediaItem(
        ratingKey = key, type = type, title = key, showTitle = null, summary = "", year = 2025,
        contentRating = null, seasonNumber = seasonNumber, episodeNumber = episodeNumber,
        durationMs = durationMs, viewOffsetMs = viewOffsetMs, artPath = art, landscapePath = null,
        posterPath = null, guid = "plex://$type/$key",
        availability = if (inLibrary) MediaAvailability.InLibrary(key) else MediaAvailability.NotInLibrary,
        libraryAddedAt = added,
    )

    private fun rows(
        continueWatching: List<MediaItem> = emptyList(),
        recent: List<MediaItem> = emptyList(),
        watchlist: List<MediaItem> = emptyList(),
        trending: List<MediaItem> = emptyList(),
    ) = assembleHomeRows(
        libraryRows = listOf(
            MediaRow(PlexServerApi.ROW_CONTINUE_WATCHING, "Continue Watching", CardStyle.LANDSCAPE_16_9, continueWatching),
            MediaRow(PlexServerApi.ROW_RECENTLY_ADDED, "Recently Added", CardStyle.POSTER_2_3, recent),
        ),
        watchlist = watchlist,
        discoverRows = listOf(MediaRow("home.trending-plex", "Trending", CardStyle.POSTER_2_3, trending)),
    )

    @Test
    fun resumeCardFirstThenPicksWithReasonsInRankOrder() {
        val band = tonightBand(
            rows(
                continueWatching = listOf(item("dune", viewOffsetMs = 1_000, durationMs = 9_000_000)),
                recent = listOf(item("new1"), item("new2")),
                watchlist = listOf(item("arrived", added = now - 60)),
                trending = listOf(item("hot")),
            ),
            now,
        )
        // Five small cards (Google TV style row): resume, arrived, new on the server, then trending.
        assertEquals(listOf("dune", "arrived", "new1", "new2", "hot"), band.cards.map { it.item.ratingKey })
        assertTrue(band.cards[0].resume)
        assertEquals(HomeCopy.REASON_ARRIVED, band.cards[1].reason)
        assertEquals(HomeCopy.REASON_NEW, band.cards[2].reason)
    }

    @Test
    fun withoutResumeTheBandShowsThreePicksAndNeverTitlesOffTheServer() {
        val band = tonightBand(
            rows(
                recent = listOf(item("noart", art = null), item("new1")),
                trending = listOf(item("away", inLibrary = false), item("hot")),
                watchlist = listOf(item("old", added = now - 30L * 24 * 3600)),
            ),
            now,
        )
        assertNull(band.resume)
        assertEquals(listOf("new1", "hot"), band.cards.map { it.item.ratingKey })
        assertEquals(HomeCopy.REASON_TRENDING, band.cards[1].reason)
    }

    @Test
    fun continueWatchingRowLeavesOutTheResumeCardAndDropsWhenEmpty() {
        val two = rows(continueWatching = listOf(item("a", viewOffsetMs = 5), item("b", viewOffsetMs = 5)))
        val shown = withoutBandResume(two, tonightBand(two, now))
        val cw = shown.first { it.id == PlexServerApi.ROW_CONTINUE_WATCHING } as HomeRow.Media
        assertEquals(listOf("b"), cw.row.items.map { it.ratingKey })

        val one = rows(continueWatching = listOf(item("a", viewOffsetMs = 5)), recent = listOf(item("n")))
        val left = withoutBandResume(one, tonightBand(one, now))
        assertTrue(left.none { it.id == PlexServerApi.ROW_CONTINUE_WATCHING })
        // A pick from Recently added stays in its row: only the resume card is deduplicated.
        assertTrue(left.any { it.id == PlexServerApi.ROW_RECENTLY_ADDED })
    }

    @Test
    fun focusKeysAndLines() {
        val episode = item("ep4", type = "episode", seasonNumber = 1, episodeNumber = 4,
            durationMs = 60_000, viewOffsetMs = 40_000)
        val band = tonightBand(rows(continueWatching = listOf(episode), recent = listOf(item("m"))), now)
        assertEquals(BandResumeFocusKey, bandFocusKey(band.cards[0]))
        // One focus stop per pick: no separate Play/Details keys (owner feedback on 1.0.11).
        assertEquals("pick:${band.cards[1].id}", bandFocusKey(band.cards[1]))
        assertEquals("S1 E4", episode.homeEpisodeCode())
        assertEquals("Less than 1 min left", episode.homeTimeLeft())
        assertEquals("Resume S1 E4 · Less than 1 min left", bandResumeLine(episode))
        assertEquals("Play", bandResumeLine(item("fresh")))
        assertEquals("2025 · 2h 7m · 88%", bandMetaLine(2025, "2h 7m", "88%"))
        assertEquals("2025", bandMetaLine(2025, null, null))
        assertEquals("Resume S1 E4", continueBadgeLabel(episode))
        assertEquals("Resume", continueBadgeLabel(item("film")))
    }

    @Test
    fun heroHeaderLikeGoogleTv() {
        // 1920x1080 TV = 960x540 dp.
        val tv = heroGeometry(960f, 540f)
        // Art fills the top ~70%, right-aligned.
        assertEquals(378f, tv.artHeight, 0.01f)
        assertTrue(tv.artWidth < 960f)
        // 5 to 6 cards per screen: resume (1.25 picks) + 4 picks + 4 gaps fill 960 - 2 x 48 dp.
        assertEquals(864f, tv.resumeWidth + tv.pickWidth * 4 + 64f, 0.01f)
        assertEquals(16f / 9f, tv.pickWidth / tv.cardHeight, 0.01f)
        assertTrue(960f / tv.pickWidth in 5f..7f)
        // The band sits low in the art; the hero text ends above the band label; rows peek below.
        assertTrue(tv.cardTop + tv.cardHeight <= tv.artHeight + 60f)
        assertTrue(tv.textBottom < tv.bandLabelTop)
        assertTrue(540f - tv.headerHeight >= 80f)
        // In the rows, the focused row sits just under the lifted hero text.
        assertTrue(tv.textBottom - tv.textLift < tv.rowLine)
        assertEquals(tv.headerHeight - tv.rowLine, tv.rowScroll, 0.01f)
    }

    @Test
    fun heroFollowsBandAndRowCards() {
        val film = item("film", durationMs = 6_480_000).copy(summary = "  A lone gunfighter.  ")
        val built = rows(continueWatching = listOf(item("dune", viewOffsetMs = 1_000, durationMs = 9_000_000)),
            recent = listOf(item("new1"), film))
        val band = tonightBand(built, now)
        val shown = withoutBandResume(built, band)
        val pick = homeHeroFor("spotlight", bandFocusKey(band.cards[1]), band, shown, "spotlight") { null }!!
        assertEquals("new1", pick.item.ratingKey)
        assertEquals(HomeCopy.REASON_NEW, pick.reason)
        assertEquals(HeroHint.PICK, pick.hint)
        val resume = homeHeroFor("spotlight", BandResumeFocusKey, band, shown, "spotlight") { null }!!
        assertNull(resume.reason)
        assertEquals(HeroHint.RESUME, resume.hint)
        // A row card: the row title is the reason, the meta line has year and runtime, no hints.
        val row = homeHeroFor(PlexServerApi.ROW_RECENTLY_ADDED, "${PlexServerApi.ROW_RECENTLY_ADDED}_film", band, shown, "spotlight") { null }!!
        assertEquals("Recently Added", row.reason)
        assertEquals("2025 · 1h 48m", row.line)
        assertEquals("A lone gunfighter.", row.synopsis)
        assertNull(row.hint)
        assertNull(homeHeroFor("nope", "x", band, shown, "spotlight") { null })
    }
}
