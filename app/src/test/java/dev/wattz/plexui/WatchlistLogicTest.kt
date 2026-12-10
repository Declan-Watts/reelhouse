package dev.wattz.plexui

import dev.wattz.plexui.data.MediaAvailability
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.splitWatchlist
import dev.wattz.plexui.ui.home.HomeMediaRowKind
import dev.wattz.plexui.ui.home.NEW_WATCHLIST_WINDOW_SECONDS
import dev.wattz.plexui.ui.home.homeBadgeLabel
import dev.wattz.plexui.ui.home.isAddedWithinLast7Days
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchlistLogicTest {
    @Test
    fun splitsWatchlistIntoReadyNewestFirstAndRequestedPreservingOrder() {
        val olderReady = sampleItem(
            ratingKey = "d1",
            title = "Dune",
            inLibrary = true,
            libraryRatingKey = "100",
            onWatchlist = true,
            libraryAddedAt = 1_700_000_000L,
        )
        val requestedFirst = sampleItem(
            ratingKey = "d2",
            title = "Dune: Part Two",
            inLibrary = false,
            onWatchlist = true,
        )
        val newestReady = sampleItem(
            ratingKey = "d3",
            title = "Arrival",
            inLibrary = true,
            libraryRatingKey = "200",
            onWatchlist = true,
            libraryAddedAt = 1_800_000_000L,
        )
        val unknownDateReady = sampleItem(
            ratingKey = "d4",
            title = "Blade Runner",
            inLibrary = true,
            libraryRatingKey = "300",
            onWatchlist = true,
            libraryAddedAt = null,
        )
        val requestedSecond = sampleItem(
            ratingKey = "d5",
            title = "Interstellar",
            inLibrary = false,
            onWatchlist = true,
        )

        val split = splitWatchlist(listOf(olderReady, requestedFirst, newestReady, unknownDateReady, requestedSecond))
        assertEquals(listOf("Arrival", "Dune", "Blade Runner"), split.ready.map { it.title })
        assertEquals(listOf("Dune: Part Two", "Interstellar"), split.requested.map { it.title })
    }

    @Test
    fun newBadgeRuleRespectsSevenDayWindowAndNullAddedAt() {
        val now = 1_800_000_000L
        assertFalse(isAddedWithinLast7Days(null, now))
        assertFalse(isAddedWithinLast7Days(0L, now))
        assertTrue(isAddedWithinLast7Days(now - 3600L, now))
        assertTrue(isAddedWithinLast7Days(now - NEW_WATCHLIST_WINDOW_SECONDS, now))
        assertFalse(isAddedWithinLast7Days(now - NEW_WATCHLIST_WINDOW_SECONDS - 1L, now))

        val freshReady = sampleItem(
            ratingKey = "1",
            title = "Fresh",
            inLibrary = true,
            onWatchlist = true,
            libraryAddedAt = now - 86_400L,
        )
        val staleReady = sampleItem(
            ratingKey = "2",
            title = "Stale",
            inLibrary = true,
            onWatchlist = true,
            libraryAddedAt = now - NEW_WATCHLIST_WINDOW_SECONDS - 10L,
        )
        val requested = sampleItem(
            ratingKey = "3",
            title = "Waiting",
            inLibrary = false,
            onWatchlist = true,
        )
        val notDownloaded = sampleItem(
            ratingKey = "4",
            title = "Missing",
            inLibrary = false,
            onWatchlist = false,
        )

        assertEquals("New", homeBadgeLabel(freshReady, HomeMediaRowKind.WATCHLIST, now))
        assertNull(homeBadgeLabel(staleReady, HomeMediaRowKind.WATCHLIST, now))
        assertNull(homeBadgeLabel(requested, HomeMediaRowKind.WATCHLIST, now))
        assertNull(homeBadgeLabel(notDownloaded, HomeMediaRowKind.DISCOVER, now))
        assertNull(homeBadgeLabel(freshReady, HomeMediaRowKind.RECENTLY_ADDED, now))
        assertEquals("On your server", homeBadgeLabel(staleReady, HomeMediaRowKind.GENRE_FOR_YOU, now))
        assertNull(homeBadgeLabel(notDownloaded, HomeMediaRowKind.GENRE_FOR_YOU, now))
        val unreleased = requested.copy(originallyAvailableAt = "2999-01-01")
        assertEquals("Coming soon", homeBadgeLabel(unreleased, HomeMediaRowKind.WATCHLIST, now))
    }

    private fun sampleItem(
        ratingKey: String,
        title: String,
        inLibrary: Boolean,
        libraryRatingKey: String = ratingKey,
        onWatchlist: Boolean,
        libraryAddedAt: Long? = null,
    ) = MediaItem(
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
        guid = "plex://movie/$ratingKey",
        availability = if (inLibrary) MediaAvailability.InLibrary(libraryRatingKey) else MediaAvailability.NotInLibrary,
        onWatchlist = onWatchlist,
        libraryAddedAt = libraryAddedAt,
    )
}
