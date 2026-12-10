package dev.wattz.plexui

import dev.wattz.plexui.data.MediaAvailability
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.ui.components.CardBadge
import dev.wattz.plexui.ui.components.cardBadge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class CardBadgeTest {
    private val today = LocalDate.of(2026, 11, 30)

    private fun item(inLibrary: Boolean, onWatchlist: Boolean = false, released: String? = null) = MediaItem(
        ratingKey = "k", type = "movie", title = "T", showTitle = null, summary = "", year = null,
        contentRating = null, seasonNumber = null, episodeNumber = null, durationMs = 0, viewOffsetMs = 0,
        artPath = null, landscapePath = null, posterPath = null,
        availability = if (inLibrary) MediaAvailability.InLibrary("k") else MediaAvailability.NotInLibrary,
        onWatchlist = onWatchlist, originallyAvailableAt = released,
    )

    @Test
    fun badges() {
        assertNull(item(inLibrary = true).cardBadge(today))
        assertEquals(CardBadge.NotDownloaded, item(inLibrary = false, released = "2024-03-01").cardBadge(today))
        assertEquals(CardBadge.ComingSoon, item(inLibrary = false, released = "2026-12-18").cardBadge(today))
        assertEquals(CardBadge.Requested, item(inLibrary = false, onWatchlist = true, released = "2026-12-18").cardBadge(today))
        assertEquals(CardBadge.NotDownloaded, item(inLibrary = false, released = "soon").cardBadge(today))
    }
}
