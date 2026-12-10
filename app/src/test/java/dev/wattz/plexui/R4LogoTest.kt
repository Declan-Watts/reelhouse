package dev.wattz.plexui

import dev.wattz.plexui.data.CardStyle
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.MediaRow
import dev.wattz.plexui.data.PlexServerApi
import dev.wattz.plexui.ui.TitleEntry
import dev.wattz.plexui.ui.home.BandCard
import dev.wattz.plexui.ui.home.HomeFocusAnchor
import dev.wattz.plexui.ui.home.HomeLogoNeighbours
import dev.wattz.plexui.ui.home.HomeMediaRowKind
import dev.wattz.plexui.ui.home.HomeRow
import dev.wattz.plexui.ui.home.TonightBand
import dev.wattz.plexui.ui.home.homeLogoWarmPaths
import dev.wattz.plexui.ui.home.homeRowItemKeys
import dev.wattz.plexui.ui.kit.TitleArtEvent
import dev.wattz.plexui.ui.kit.TitleArtShown
import dev.wattz.plexui.ui.kit.TitleLogoTimeoutMs
import dev.wattz.plexui.ui.kit.initialTitleArt
import dev.wattz.plexui.ui.kit.nextTitleArt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class R4LogoTest {
    private fun item(key: String, logo: String? = "/library/metadata/$key/clearLogo/1") = MediaItem(
        ratingKey = key, type = "movie", title = "Title $key", showTitle = null, summary = "",
        year = null, contentRating = null, seasonNumber = null, episodeNumber = null,
        durationMs = 0, viewOffsetMs = 0, artPath = null, landscapePath = null, posterPath = null,
        clearLogoPath = logo,
    )

    @Test
    fun `no logo shows text at once, a logo or unknown metadata starts empty`() {
        assertEquals(TitleArtShown.Text, initialTitleArt(logoUrl = null, logoKnown = true))
        assertEquals(TitleArtShown.Text, initialTitleArt(logoUrl = " ", logoKnown = true))
        assertEquals(TitleArtShown.Nothing, initialTitleArt(logoUrl = "https://x/logo", logoKnown = true))
        assertEquals(TitleArtShown.Nothing, initialTitleArt(logoUrl = null, logoKnown = false))
        assertEquals(700L, TitleLogoTimeoutMs)
    }

    @Test
    fun `the first answer wins and never switches (no flicker)`() {
        val logo = nextTitleArt(TitleArtShown.Nothing, TitleArtEvent.LogoDecoded)
        assertEquals(TitleArtShown.Logo, logo)
        TitleArtEvent.entries.forEach { assertEquals(TitleArtShown.Logo, nextTitleArt(logo, it)) }

        listOf(TitleArtEvent.NoLogo, TitleArtEvent.LogoFailed, TitleArtEvent.TimedOut).forEach { first ->
            val text = nextTitleArt(TitleArtShown.Nothing, first)
            assertEquals(TitleArtShown.Text, text)
            // A logo that decodes after the timeout or after metadata said "no logo" never replaces the text.
            TitleArtEvent.entries.forEach { assertEquals(TitleArtShown.Text, nextTitleArt(text, it)) }
        }

        // Any order of events settles on whatever came first.
        val late = listOf(TitleArtEvent.TimedOut, TitleArtEvent.LogoDecoded)
            .fold(TitleArtShown.Nothing, ::nextTitleArt)
        assertEquals(TitleArtShown.Text, late)
    }

    @Test
    fun `home warms band, continue and focused row neighbour logos`() {
        val band = TonightBand(
            listOf(
                BandCard(item("b1"), null, TitleEntry("b1"), "Pick", resume = false),
                BandCard(item("b2", logo = null), null, TitleEntry("b2"), "Pick", resume = false),
            ),
        )
        val continueRow = HomeRow.Media(
            MediaRow(PlexServerApi.ROW_CONTINUE_WATCHING, "Continue", CardStyle.POSTER_2_3, (1..6).map { item("c$it") }),
            HomeMediaRowKind.CONTINUE_WATCHING,
        )
        val rowItems = (0 until 12).map { item("r$it") }
        val row = HomeRow.Media(MediaRow("row", "Row", CardStyle.POSTER_2_3, rowItems), HomeMediaRowKind.TOP_PICKS)
        val focusKey = homeRowItemKeys("row", rowItems)[6]

        val paths = homeLogoWarmPaths(band, listOf(continueRow, row), HomeFocusAnchor("row", focusKey))
        assertTrue(paths.contains("/library/metadata/b1/clearLogo/1"))
        assertEquals(4, paths.count { it.startsWith("/library/metadata/c") })
        val neighbours = (6 - HomeLogoNeighbours..6 + HomeLogoNeighbours).map { "/library/metadata/r$it/clearLogo/1" }
        assertTrue(paths.containsAll(neighbours))
        assertEquals(1 + 4 + neighbours.size, paths.size)

        // No focus: only the band and Continue Watching.
        assertEquals(5, homeLogoWarmPaths(band, listOf(continueRow, row), null).size)
    }
}
