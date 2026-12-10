package dev.wattz.plexui

import androidx.compose.ui.unit.dp
import coil3.decode.DataSource
import coil3.size.Scale
import dev.wattz.plexui.data.CardStyle
import dev.wattz.plexui.data.HomeArt
import dev.wattz.plexui.data.HomeSnapshot
import dev.wattz.plexui.data.HomeSnapshotStore
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.MediaRow
import dev.wattz.plexui.data.PlexServerApi
import dev.wattz.plexui.ui.components.MainTab
import dev.wattz.plexui.ui.home.HomeArtRole
import dev.wattz.plexui.ui.home.HomeBackdropHeight
import dev.wattz.plexui.ui.home.HomeBackdropWidth
import dev.wattz.plexui.ui.home.HomeContinueImageHeight
import dev.wattz.plexui.ui.home.HomeContinueImageWidth
import dev.wattz.plexui.ui.home.HomeLogoHeight
import dev.wattz.plexui.ui.home.HomeLogoWidth
import dev.wattz.plexui.ui.home.HomeStartupPaint
import dev.wattz.plexui.ui.home.homeArtRole
import dev.wattz.plexui.ui.home.homeCardPixelSize
import dev.wattz.plexui.ui.home.planStartupWarmArtwork
import dev.wattz.plexui.ui.home.shouldPreserveHomeTabFocus
import dev.wattz.plexui.ui.home.startupHomeArtwork
import dev.wattz.plexui.ui.home.visibleHomeContinueCards
import dev.wattz.plexui.ui.player.PlayerControlHeight
import dev.wattz.plexui.ui.player.PlayerTransportSize
import dev.wattz.plexui.ui.player.PlayerUpNextWidth
import dev.wattz.plexui.ui.resolveDebugRoute
import dev.wattz.plexui.ui.wantsHomeOnStartup
import dev.wattz.plexui.ui.watchlist.WatchlistSort
import dev.wattz.plexui.ui.watchlist.ShelfPosterHeight
import dev.wattz.plexui.ui.watchlist.ShelfPosterWidth
import dev.wattz.plexui.ui.watchlist.watchlistSortChipLabel
import dev.wattz.plexui.ui.watchlist.watchlistSortOptionLabel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class R3AKitHomeWatchlistTest {
    @Test
    fun debugRouteResolvesDetailRouteTabsAndSignInOnlyInDebug() {
        val dune = resolveDebugRoute("detail/3791", isDebug = true, signedIn = true, hasServer = true)
        assertEquals("detail/3791", dune.destination)
        assertNull(dune.tab)

        val leadingSlash = resolveDebugRoute("/detail/3791?details=true", isDebug = true, signedIn = true, hasServer = true)
        assertEquals("detail/3791?details=true", leadingSlash.destination)

        val episodeDeep = resolveDebugRoute(
            "detail/19517?season=19518&episode=19520&details=true",
            isDebug = true,
            signedIn = true,
            hasServer = true,
        )
        assertEquals("detail/19517?season=19518&episode=19520&details=true", episodeDeep.destination)

        val search = resolveDebugRoute("search?q=avatar+day", isDebug = true, signedIn = true, hasServer = true)
        assertEquals(MainTab.Search, search.tab)
        assertEquals("avatar day", search.searchQuery)
        assertNull(search.destination)

        val watchlist = resolveDebugRoute("watchlist", isDebug = true, signedIn = true, hasServer = true)
        assertEquals(MainTab.Watchlist, watchlist.tab)

        val signIn = resolveDebugRoute("sign_in", isDebug = true, signedIn = true, hasServer = true)
        assertEquals("sign_in_preview", signIn.destination)

        val kit = resolveDebugRoute("kit", isDebug = true, signedIn = false, hasServer = false)
        assertEquals("kit", kit.destination)

        // Server-dependent routes stay ignored when no server is selected.
        val unauthenticated = resolveDebugRoute("detail/3791", isDebug = true, signedIn = false, hasServer = false)
        assertNull(unauthenticated.destination)

        // Release builds never honor debug routes.
        val release = resolveDebugRoute("detail/3791", isDebug = false, signedIn = true, hasServer = true)
        assertNull(release.destination)
        assertNull(release.tab)

        // Preload skips Home snapshot/artwork when launching into a non-Home debug route.
        assertTrue(wantsHomeOnStartup(null, isDebug = true))
        assertTrue(wantsHomeOnStartup("home", isDebug = true))
        assertFalse(wantsHomeOnStartup("detail/3791", isDebug = true))
        assertTrue(wantsHomeOnStartup("detail/3791", isDebug = false))
    }

    @Test
    fun homeArtworkHelpersMatchCardSizingAndIncludeHeroLogoInStartupWarmup() = runTest {
        assertEquals(400 to 225, homeCardPixelSize(2.0f))
        assertEquals(266 to 150, homeCardPixelSize(1.33125f))
        assertEquals(4, visibleHomeContinueCards(960f))

        val cwItem = MediaItem(
            ratingKey = "3791",
            type = "movie",
            title = "Dune: Part Two",
            showTitle = null,
            summary = "Paul Atreides",
            year = 2024,
            contentRating = "PG-13",
            seasonNumber = null,
            episodeNumber = null,
            durationMs = 10_000_000L,
            viewOffsetMs = 199_000L,
            artPath = "/library/metadata/3791/art/1",
            landscapePath = "/library/metadata/3791/art/1",
            posterPath = "/library/metadata/3791/thumb/1",
            clearLogoPath = "/library/metadata/3791/clearLogo/1",
        )
        val snapshot = HomeSnapshot(
            serverId = "srv-1",
            savedAtMs = 1_000L,
            libraryRows = listOf(
                MediaRow(PlexServerApi.ROW_CONTINUE_WATCHING, "Continue Watching", CardStyle.LANDSCAPE_16_9, listOf(cwItem)),
            ),
            heroArt = HomeArt("/library/metadata/3791/art/1", HomeBackdropWidth, HomeBackdropHeight),
            heroLogo = HomeArt("/library/metadata/3791/clearLogo/1", HomeLogoWidth, HomeLogoHeight),
            continueArt = listOf(HomeArt("/library/metadata/3791/art/1", HomeContinueImageWidth, HomeContinueImageHeight)),
        )

        val warm = startupHomeArtwork(snapshot)
        assertEquals(3, warm.size)
        assertEquals(HomeBackdropWidth, warm[0].width)
        assertEquals(HomeLogoWidth, warm[1].width)
        assertEquals(HomeContinueImageWidth, warm[2].width)

        // Logo (420x126) and Continue Watching cards (420x236) share width=420 and must keep distinct roles, sizes, and scales.
        val multiCardArt = listOf(
            HomeArt("/library/metadata/3791/art/1", HomeBackdropWidth, HomeBackdropHeight),
            HomeArt("/library/metadata/3791/clearLogo/1", HomeLogoWidth, HomeLogoHeight),
            HomeArt("/library/metadata/1/art/1", HomeContinueImageWidth, HomeContinueImageHeight),
            HomeArt("/library/metadata/2/art/1", HomeContinueImageWidth, HomeContinueImageHeight),
            HomeArt("/library/metadata/3/art/1", HomeContinueImageWidth, HomeContinueImageHeight),
            HomeArt("/library/metadata/4/art/1", HomeContinueImageWidth, HomeContinueImageHeight),
        )
        assertEquals(HomeArtRole.Backdrop, homeArtRole(multiCardArt[0]))
        assertEquals(HomeArtRole.Logo, homeArtRole(multiCardArt[1]))
        assertEquals(HomeArtRole.ContinueCard, homeArtRole(multiCardArt[2]))
        val planned = planStartupWarmArtwork(multiCardArt, viewportWidthDp = 960f, density = 1.33125f)
        assertEquals(6, planned.size)
        assertEquals(HomeArtRole.Backdrop to Scale.FILL, planned[0].role to planned[0].scale)
        assertEquals(1280 to 720, planned[0].targetWidthPx to planned[0].targetHeightPx)
        assertEquals(HomeArtRole.Logo to Scale.FIT, planned[1].role to planned[1].scale)
        assertEquals(420 to 126, planned[1].targetWidthPx to planned[1].targetHeightPx)
        assertEquals(4, planned.count { it.role == HomeArtRole.ContinueCard })
        assertTrue(planned.drop(2).all { it.scale == Scale.FILL && it.targetWidthPx == 266 && it.targetHeightPx == 150 })

        // Legacy snapshots without heroLogo still fall back to the first Spotlight item's clearLogoPath.
        val legacyWarm = startupHomeArtwork(snapshot.copy(heroLogo = null))
        assertEquals(3, legacyWarm.size)
        assertEquals("/library/metadata/3791/clearLogo/1", legacyWarm[1].path)

        // Persisting and reloading HomeSnapshot keeps heroLogo intact.
        val dir = Files.createTempDirectory("r3a-home-snap").toFile()
        try {
            val store = HomeSnapshotStore(dir)
            store.save(snapshot, "tok-1")
            val loaded = store.load("srv-1", "tok-1")
            assertEquals(snapshot.heroLogo, loaded?.heroLogo)
            assertEquals(snapshot.heroArt, loaded?.heroArt)
            assertEquals(snapshot.continueArt, loaded?.continueArt)
        } finally {
            dir.deleteRecursively()
        }

        val paint = HomeStartupPaint()
        assertFalse(paint.firstArtworkReady)
        paint.recordArtworkLoaded(DataSource.DISK)
        assertTrue(paint.firstArtworkReady)
        assertEquals(DataSource.DISK, paint.firstArtworkSource)
        // First source is preserved once recorded.
        paint.recordArtworkLoaded(DataSource.NETWORK)
        assertEquals(DataSource.DISK, paint.firstArtworkSource)
    }

    @Test
    fun playerHudTransportAndWatchlistEmptySafeAreaFitTvBudgets() {
        assertEquals(48.dp, PlayerTransportSize)
        assertEquals(38.dp, PlayerControlHeight)
        assertTrue(PlayerUpNextWidth >= 420.dp)

        // At 1920x1080 density 320 (540 dp tall), MainShell reserves 84 dp for TopTabs and 27 dp for bottom safe area.
        // W12 WatchlistEmptyState: top(12) + title(42) + gap(10) + line(52) + gap(10) + Browse(44) + gap(10)
        // + heading(24) + gap(10) + row pad(6) + poster(170) + caption(28) + row pad(6) = 424 dp.
        val posterHeightDp = ShelfPosterHeight.value
        assertEquals(169.5f, posterHeightDp, 0.5f)
        assertEquals(113f, ShelfPosterWidth.value, 0.5f)
        val estimatedTotalDp = 12f + 42f + 10f + 52f + 10f + 44f + 10f + 24f + 10f + 6f + posterHeightDp + 28f + 6f
        val availableAboveSafeEdge = 540f - 84f - 27f
        assertTrue("Expected empty state ($estimatedTotalDp dp) <= safe budget ($availableAboveSafeEdge dp)",
            estimatedTotalDp <= availableAboveSafeEdge)

        assertEquals("Sort: Saved order", watchlistSortChipLabel(WatchlistSort.Saved, hasTimestamps = false))
        assertEquals("Sort: Title", watchlistSortChipLabel(WatchlistSort.Title, hasTimestamps = false))
        assertEquals("Sort: Newest saved", watchlistSortChipLabel(WatchlistSort.Saved, hasTimestamps = true))
        assertEquals("Saved order", watchlistSortOptionLabel(WatchlistSort.Saved, hasTimestamps = false))
    }

    @Test
    fun homeTabFocusIsPreservedOnlyAfterDeliberateTabNavigation() {
        // Cold start / first entry where Android's default window focus lands on TopTabs must NOT keep tab focus.
        assertFalse(shouldPreserveHomeTabFocus(tabsHaveFocus = true, userFocusedTabs = false))
        assertFalse(shouldPreserveHomeTabFocus(tabsHaveFocus = false, userFocusedTabs = false))

        // Deliberate user focus on TopTabs (Up/Back/tab switch) preserves tab focus when Home composes/resumes.
        assertTrue(shouldPreserveHomeTabFocus(tabsHaveFocus = true, userFocusedTabs = true))
        // Returning from Account/Settings while the shell restores tab/account focus preserves tab focus.
        assertTrue(shouldPreserveHomeTabFocus(tabsHaveFocus = false, userFocusedTabs = false, restoringTabFocus = true))
        // Returning from a pushed content route when focus left TopTabs restores Home content focus.
        assertFalse(shouldPreserveHomeTabFocus(tabsHaveFocus = false, userFocusedTabs = true, restoringTabFocus = false))
    }
}
