package dev.wattz.plexui

import coil3.size.Scale
import dev.wattz.plexui.data.CardStyle
import dev.wattz.plexui.data.HomeArt
import dev.wattz.plexui.data.HomeSnapshot
import dev.wattz.plexui.data.MediaAvailability
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.MediaRow
import dev.wattz.plexui.data.PlexServerApi
import dev.wattz.plexui.ui.TitleEntry
import dev.wattz.plexui.ui.home.BandCard
import dev.wattz.plexui.ui.home.BandFocusState
import dev.wattz.plexui.ui.home.HOME_DOWNLOADS_START_DELAY_MS
import dev.wattz.plexui.ui.home.HomeArtRole
import dev.wattz.plexui.ui.home.HomeBackdropHeight
import dev.wattz.plexui.ui.home.HomeBackdropWidth
import dev.wattz.plexui.ui.home.HomeContinueImageHeight
import dev.wattz.plexui.ui.home.HomeContinueImageWidth
import dev.wattz.plexui.ui.home.HomeFocusAnchor
import dev.wattz.plexui.ui.home.HomeGenre
import dev.wattz.plexui.ui.home.HomeLogoHeight
import dev.wattz.plexui.ui.home.HomeLogoWarmDebounceMs
import dev.wattz.plexui.ui.home.HomeLogoWidth
import dev.wattz.plexui.ui.home.HomeMediaRowKind
import dev.wattz.plexui.ui.home.HomeRow
import dev.wattz.plexui.ui.home.HomeRowScrollLowSpecMs
import dev.wattz.plexui.ui.home.HomeSpotlightRow
import dev.wattz.plexui.ui.home.SECONDARY_PUBLISH_COALESCE_MS
import dev.wattz.plexui.ui.home.SNAPSHOT_PERSIST_DEBOUNCE_MS
import dev.wattz.plexui.ui.home.TonightBand
import dev.wattz.plexui.ui.home.homeArtRole
import dev.wattz.plexui.ui.home.homeHeroForAnchor
import dev.wattz.plexui.ui.home.homeHorizontalNestedPrefetchCount
import dev.wattz.plexui.ui.home.homeLogoWarmPaths
import dev.wattz.plexui.ui.home.homeRowItemKeys
import dev.wattz.plexui.ui.home.homeVerticalNestedPrefetchCount
import dev.wattz.plexui.ui.home.homeVerticalRowScrollDurationMs
import dev.wattz.plexui.ui.home.orderHomeGenres
import dev.wattz.plexui.ui.home.planStartupWarmArtwork
import dev.wattz.plexui.ui.home.resolveHomeRowItemIndex
import dev.wattz.plexui.ui.home.startupHomeArtwork
import dev.wattz.plexui.ui.home.watchNextSignature
import dev.wattz.plexui.ui.theme.PlexMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomePerfOptimizationTest {

    private fun sampleItem(
        key: String,
        title: String = "Title $key",
        art: String? = "/library/metadata/$key/art/1",
        landscape: String? = "/library/metadata/$key/thumb/land/$key",
        poster: String? = "/library/metadata/$key/thumb/poster/$key",
        logo: String? = "/library/metadata/$key/clearLogo/1",
        viewOffsetMs: Long = 0L,
        durationMs: Long = 3_600_000L,
    ) = MediaItem(
        ratingKey = key,
        type = "movie",
        title = title,
        showTitle = null,
        summary = "Summary $key",
        year = 2025,
        contentRating = null,
        seasonNumber = null,
        episodeNumber = null,
        durationMs = durationMs,
        viewOffsetMs = viewOffsetMs,
        artPath = art,
        landscapePath = landscape,
        posterPath = poster,
        clearLogoPath = logo,
        availability = MediaAvailability.InLibrary(key),
    )

    @Test
    fun startupWarmArtworkAdaptsBackdropDimensionsForLowSpecTv() {
        val artwork = listOf(
            HomeArt("/library/metadata/1/art/1", HomeBackdropWidth, HomeBackdropHeight),
            HomeArt("/library/metadata/1/clearLogo/1", HomeLogoWidth, HomeLogoHeight),
            HomeArt("/library/metadata/1/art/1", HomeContinueImageWidth, HomeContinueImageHeight),
        )

        val standard = planStartupWarmArtwork(artwork, viewportWidthDp = 960f, density = 2.0f, lowSpec = false)
        assertEquals(HomeArtRole.Backdrop, standard[0].role)
        assertEquals(1280 to 720, standard[0].targetWidthPx to standard[0].targetHeightPx)
        assertEquals(1280 to 720, standard[0].art.width to standard[0].art.height)
        assertEquals(Scale.FILL, standard[0].scale)

        val lowSpec = planStartupWarmArtwork(artwork, viewportWidthDp = 960f, density = 1.33125f, lowSpec = true)
        assertEquals(HomeArtRole.Backdrop, lowSpec[0].role)
        assertEquals(960 to 540, lowSpec[0].targetWidthPx to lowSpec[0].targetHeightPx)
        assertEquals(960 to 540, lowSpec[0].art.width to lowSpec[0].art.height)
        assertEquals(HomeArtRole.Backdrop, homeArtRole(lowSpec[0].art))
        assertEquals(HomeArtRole.Logo, lowSpec[1].role)
        assertEquals(HomeLogoWidth to HomeLogoHeight, lowSpec[1].targetWidthPx to lowSpec[1].targetHeightPx)
        assertEquals(Scale.FIT, lowSpec[1].scale)
        assertEquals(HomeArtRole.ContinueCard, lowSpec[2].role)
        assertEquals(266 to 150, lowSpec[2].targetWidthPx to lowSpec[2].targetHeightPx)
    }

    @Test
    fun startupHomeArtworkFallsBackToArtPathForContinueCardWhenLandscapeMissing() {
        val item = sampleItem("42", art = "/art/42", landscape = null, logo = "/logo/42")
        val snapshot = HomeSnapshot(
            serverId = "srv-1",
            savedAtMs = 1_000L,
            libraryRows = listOf(
                MediaRow(PlexServerApi.ROW_CONTINUE_WATCHING, "Continue Watching", CardStyle.LANDSCAPE_16_9, listOf(item)),
            ),
        )
        val warm = startupHomeArtwork(snapshot)
        assertEquals(3, warm.size)
        assertEquals(HomeArt("/art/42", HomeContinueImageWidth, HomeContinueImageHeight), warm[2])
    }

    @Test
    fun resolveHomeRowItemIndexAndHeroAnchorSupportFastPathAndShiftedFallback() {
        val items = listOf(sampleItem("a"), sampleItem("b"), sampleItem("a"), sampleItem("c"))
        val keys = homeRowItemKeys("row1", items)
        assertEquals(listOf("row1_a", "row1_b", "row1_a#2", "row1_c"), keys)

        // O(1) fast path matches exact index and disambiguated duplicate key.
        assertEquals(1, resolveHomeRowItemIndex("row1", items, HomeFocusAnchor("row1", "row1_b", itemIndex = 1)))
        assertEquals(2, resolveHomeRowItemIndex("row1", items, HomeFocusAnchor("row1", "row1_a#2", itemIndex = 2)))
        // Stale index after insertion falls back cleanly to key scan.
        assertEquals(3, resolveHomeRowItemIndex("row1", items, HomeFocusAnchor("row1", "row1_c", itemIndex = 1)))
        // Unset index (-1) falls back cleanly.
        assertEquals(2, resolveHomeRowItemIndex("row1", items, HomeFocusAnchor("row1", "row1_a#2")))

        val row = HomeRow.Media(MediaRow("row1", "Top Picks", CardStyle.POSTER_2_3, items), HomeMediaRowKind.TOP_PICKS)
        val band = TonightBand(listOf(BandCard(sampleItem("band1"), null, TitleEntry("band1"), "Pick", resume = false)))
        val hero = homeHeroForAnchor(HomeFocusAnchor("row1", "row1_c", itemIndex = 3), band, listOf(row), HomeSpotlightRow) { null }
        assertNotNull(hero)
        assertEquals("c", hero?.item?.ratingKey)
        assertEquals("Top Picks", hero?.reason)

        val pathsWithIndex = homeLogoWarmPaths(band, listOf(row), HomeFocusAnchor("row1", "row1_b", itemIndex = 1))
        val pathsWithoutIndex = homeLogoWarmPaths(band, listOf(row), HomeFocusAnchor("row1", "row1_b"))
        assertEquals(pathsWithoutIndex, pathsWithIndex)
    }

    @Test
    fun bandFocusStateTracksCardByIdWithoutRecompositionState() {
        val state = BandFocusState()
        assertEquals(-1, state.resolveTargetIndex(0))

        state.cardIds = listOf("resume", "pick-1", "pick-2", "pick-3")
        state.lastFocusedIndex = 2
        state.lastFocusedId = "pick-2"
        assertEquals(2, state.resolveTargetIndex(4))

        // If cards reorder, target follows the card id.
        state.cardIds = listOf("resume", "pick-2", "pick-1")
        assertEquals(1, state.resolveTargetIndex(3))

        // If the card disappears and list shrinks, index clamps safely.
        state.cardIds = listOf("resume", "pick-9")
        assertEquals(1, state.resolveTargetIndex(2))
    }

    @Test
    fun orderHomeGenresPrecomputesRanksAndKeepsStableTieOrder() {
        val genres = listOf(
            HomeGenre("1", "1", "Comedy"),
            HomeGenre("1", "2", "Sci-Fi"),
            HomeGenre("1", "3", "Animation"),
            HomeGenre("1", "4", "Drama"),
            HomeGenre("1", "5", "Science Fiction"),
        )
        val ordered = orderHomeGenres(genres, listOf("science-fiction", "drama"))
        assertEquals(
            listOf("Sci-Fi", "Science Fiction", "Drama", "Comedy", "Animation"),
            ordered.map { it.title },
        )
        val single = listOf(genres.first())
        assertTrue(orderHomeGenres(single, listOf("drama")) === single)
    }

    @Test
    fun watchNextSignatureDetectsContinueWatchingChangesAndDedupesIdenticalSnapshots() {
        val a = sampleItem("10", viewOffsetMs = 120_000L, durationMs = 3_600_000L)
        val b = sampleItem("20", viewOffsetMs = 60_000L, durationMs = 2_400_000L)

        val sig1 = watchNextSignature("srv-1", listOf(a, b))
        val sig2 = watchNextSignature("srv-1", listOf(a.copy(), b.copy()))
        assertEquals(sig1, sig2)

        // Offset change invalidates signature.
        val sigOffsetChanged = watchNextSignature("srv-1", listOf(a.copy(viewOffsetMs = 240_000L), b))
        assertNotEquals(sig1, sigOffsetChanged)

        // Order or item removal invalidates signature.
        val sigRemoved = watchNextSignature("srv-1", listOf(b))
        assertNotEquals(sig1, sigRemoved)

        // Server switch invalidates signature.
        val sigOtherServer = watchNextSignature("srv-2", listOf(a, b))
        assertNotEquals(sig1, sigOtherServer)
    }

    @Test
    fun homePerfTuningBudgetsMatchLowSpecAndStandardTargets() {
        assertEquals(1, homeVerticalNestedPrefetchCount(lowSpec = true))
        assertEquals(3, homeVerticalNestedPrefetchCount(lowSpec = false))
        assertEquals(2, homeHorizontalNestedPrefetchCount(lowSpec = true))
        assertEquals(4, homeHorizontalNestedPrefetchCount(lowSpec = false))
        assertEquals(HomeRowScrollLowSpecMs, homeVerticalRowScrollDurationMs(lowSpec = true))
        assertEquals(PlexMotion.Row, homeVerticalRowScrollDurationMs(lowSpec = false))
        assertEquals(150L, HomeLogoWarmDebounceMs)
        assertEquals(700L, HOME_DOWNLOADS_START_DELAY_MS)
        assertEquals(100L, SECONDARY_PUBLISH_COALESCE_MS)
        assertEquals(750L, SNAPSHOT_PERSIST_DEBOUNCE_MS)
    }
}
