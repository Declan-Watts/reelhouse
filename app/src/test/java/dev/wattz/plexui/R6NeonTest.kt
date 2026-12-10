package dev.wattz.plexui

import dev.wattz.plexui.data.MediaAvailability
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.PlexSeason
import dev.wattz.plexui.data.parseMetadataContainer
import dev.wattz.plexui.ui.PlayRequest
import dev.wattz.plexui.ui.components.DpadHoldWindowMs
import dev.wattz.plexui.ui.components.isDpadHeldAt
import dev.wattz.plexui.ui.kit.ToastController
import dev.wattz.plexui.ui.kit.Vocabulary
import dev.wattz.plexui.ui.watchlist.suggestionMaybeOnServer
import dev.wattz.plexui.ui.watchlist.suggestionSavedToast
import dev.wattz.plexui.ui.watchlist.toastReturnFocusKey
import dev.wattz.plexui.ui.watchlist.watchlistNeedsEpisode
import dev.wattz.plexui.ui.watchlist.watchlistShowPlayRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class R6NeonTest {
    @Test
    fun watchlistShowPlayResolvesTheNextEpisode() {
        val season = parseMetadataContainer("""{"MediaContainer":{"Metadata":[{"ratingKey":"s1","type":"season","index":1}]}}""").single()
        val episodes = parseMetadataContainer(
            """{"MediaContainer":{"Metadata":[
                {"ratingKey":"e1","type":"episode","parentIndex":1,"index":1,"viewCount":1},
                {"ratingKey":"e2","type":"episode","parentIndex":1,"index":2}
            ]}}""",
        )
        assertEquals(PlayRequest("e2"), watchlistShowPlayRequest(listOf(PlexSeason(season, episodes))))

        val allWatched = episodes.map { it.copy(viewCount = 1) }
        assertEquals(PlayRequest("e1", fromStart = true), watchlistShowPlayRequest(listOf(PlexSeason(season, allWatched))))
        assertNull(watchlistShowPlayRequest(emptyList()))

        assertTrue(watchlistNeedsEpisode(item("show", MediaAvailability.InLibrary("9"))))
        assertFalse(watchlistNeedsEpisode(item("movie", MediaAvailability.InLibrary("9"))))
    }

    @Test
    fun suggestionsOnlySayDownloadWhenConfirmedOffServer() {
        val missing = item("movie", MediaAvailability.NotInLibrary)
        val unknown = item("movie", MediaAvailability.Unknown)
        assertFalse(suggestionMaybeOnServer(missing))
        assertTrue(suggestionMaybeOnServer(unknown))
        assertEquals(Vocabulary.TOAST_DOWNLOAD_SAVED, suggestionSavedToast(missing))
        assertEquals(Vocabulary.TOAST_WATCHLIST_SAVED, suggestionSavedToast(unknown))
    }

    @Test
    fun focusedToastHandsFocusBackToTheNearestCard() {
        assertEquals("b", toastReturnFocusKey("b", listOf("a", "b", "c")))
        assertEquals("a", toastReturnFocusKey("gone", listOf("a", "c")))
        assertEquals("", toastReturnFocusKey("gone", emptyList()))
    }

    @Test
    fun toastReleasesFocusOnlyWhenItsFocusedActionLeaves() {
        val controller = ToastController()
        val id = controller.show("Removed", actionLabel = "Undo", onAction = {}, takeFocus = true)
        assertTrue(controller.current!!.takeFocus)
        assertNull(controller.takeFocusRelease())

        controller.onActionFocusChanged(id, focused = true)
        assertNull(controller.takeFocusRelease()) // still showing
        controller.dismiss(id) // Back or timeout
        assertEquals(false, controller.takeFocusRelease())
        assertNull(controller.takeFocusRelease())

        var undone = false
        val undoId = controller.show("Removed", actionLabel = "Undo", onAction = { undone = true }, takeFocus = true)
        controller.onActionFocusChanged(undoId, focused = true)
        controller.runAction(controller.current!!)
        assertTrue(undone)
        assertEquals(true, controller.takeFocusRelease())

        // Focus moved away by the user while the toast still shows: nothing to hand back.
        val movedId = controller.show("Removed", actionLabel = "Undo", onAction = {}, takeFocus = true)
        controller.onActionFocusChanged(movedId, focused = true)
        controller.onActionFocusChanged(movedId, focused = false)
        controller.dismiss(movedId)
        assertNull(controller.takeFocusRelease())

        // Only actionable toasts can take focus.
        controller.show("Info", takeFocus = true)
        assertFalse(controller.current!!.takeFocus)
    }

    @Test
    fun dpadHoldCoversOnlyRecentRepeats() {
        assertFalse(isDpadHeldAt(Long.MIN_VALUE, 1_000L))
        assertTrue(isDpadHeldAt(1_000L, 1_000L + DpadHoldWindowMs - 1))
        assertFalse(isDpadHeldAt(1_000L, 1_000L + DpadHoldWindowMs))
    }

    private fun item(type: String, availability: MediaAvailability) = MediaItem(
        ratingKey = "d1",
        type = type,
        title = "Title",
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
        guid = "plex://$type/d1",
        availability = availability,
        onWatchlist = false,
    )
}
