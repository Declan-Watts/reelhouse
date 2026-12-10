package dev.wattz.plexui

import androidx.lifecycle.Lifecycle
import dev.wattz.plexui.data.ExpiringCache
import dev.wattz.plexui.data.LibraryIndexEntry
import dev.wattz.plexui.data.LibraryIndexView
import dev.wattz.plexui.data.MediaAvailability
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.enrichWithAvailability
import dev.wattz.plexui.ui.canNavigateFrom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class R6SolFixesTest {
    private val discoverMovie = MediaItem(
        ratingKey = "abc", type = "movie", title = "Dune", showTitle = null, summary = "", year = 2021,
        contentRating = null, seasonNumber = null, episodeNumber = null, durationMs = 0L, viewOffsetMs = 0L,
        artPath = null, landscapePath = null, posterPath = null, guid = "plex://movie/abc",
        availability = MediaAvailability.Unknown,
    )

    @Test
    fun n17FailedOrIncompleteIndexIsUnknown() {
        assertEquals(MediaAvailability.Unknown, enrichWithAvailability(listOf(discoverMovie), null).single().availability)
        val incomplete = LibraryIndexView(completeKinds = setOf("show"))
        assertEquals(MediaAvailability.Unknown, enrichWithAvailability(listOf(discoverMovie), incomplete).single().availability)
        val complete = LibraryIndexView(completeKinds = setOf("movie"))
        assertEquals(MediaAvailability.NotInLibrary, enrichWithAvailability(listOf(discoverMovie), complete).single().availability)
        val found = complete.copy(entries = mapOf("plex://movie/abc" to LibraryIndexEntry("9")))
        assertEquals(MediaAvailability.InLibrary("9"), enrichWithAvailability(listOf(discoverMovie), found).single().availability)
    }

    @Test
    fun n18GenreCacheExpiresAndClears() {
        var now = 0L
        val cache = ExpiringCache<String, Int>(ttlMs = 1_000L) { now }
        cache["a"] = 1
        now = 999L
        assertEquals(1, cache["a"])
        now = 1_000L
        assertNull(cache["a"])
        cache["b"] = 2
        cache.clear()
        assertNull(cache["b"])
    }

    @Test
    fun n12StoppedPlayerMayLeaveOnlyWhenAllowedAndStillCurrent() {
        assertTrue(canNavigateFrom("player", "player", Lifecycle.State.CREATED, allowStopped = true))
        assertFalse(canNavigateFrom("player", "player", Lifecycle.State.CREATED))
        // Already navigated to the next episode: the old entry's ON_STOP must not pop the new one.
        assertFalse(canNavigateFrom("next", "player", Lifecycle.State.CREATED, allowStopped = true))
        assertFalse(canNavigateFrom("player", "player", Lifecycle.State.DESTROYED, allowStopped = true))
    }
}
