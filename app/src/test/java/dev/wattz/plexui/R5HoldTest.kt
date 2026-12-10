package dev.wattz.plexui

import dev.wattz.plexui.data.LibraryMutation
import dev.wattz.plexui.data.MediaAvailability
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.Membership
import dev.wattz.plexui.data.MutationState
import dev.wattz.plexui.data.WatchState
import dev.wattz.plexui.data.applyMutationOverlay
import dev.wattz.plexui.ui.PlayRequest
import dev.wattz.plexui.ui.kit.KeyUpReleaseGuard
import dev.wattz.plexui.ui.kit.OptionItem
import dev.wattz.plexui.ui.kit.TitleAction
import dev.wattz.plexui.ui.kit.TitleAction.AddToWatchlist
import dev.wattz.plexui.ui.kit.TitleAction.MarkUnwatched
import dev.wattz.plexui.ui.kit.TitleAction.MarkWatched
import dev.wattz.plexui.ui.kit.TitleAction.Open
import dev.wattz.plexui.ui.kit.TitleAction.Play
import dev.wattz.plexui.ui.kit.TitleAction.RemoveContinueWatching
import dev.wattz.plexui.ui.kit.TitleAction.RemoveFromWatchlist
import dev.wattz.plexui.ui.kit.TitleAction.Resume
import dev.wattz.plexui.ui.kit.TitleActionEffect
import dev.wattz.plexui.ui.kit.TitleActionsCopy
import dev.wattz.plexui.ui.kit.titleActionEffect
import dev.wattz.plexui.ui.kit.titleActionOptions
import dev.wattz.plexui.ui.kit.titleActions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class R5HoldTest {
    @Test
    fun movieOnServerOffersPlayOpenWatchedAndWatchlist() {
        val movie = item("movie")
        assertEquals(listOf(Play, Open, MarkWatched, AddToWatchlist), titleActions(movie, Membership.NotMember))
        assertEquals(TitleActionEffect.Play(PlayRequest("lib1")), titleActionEffect(Play, movie))
        assertEquals(
            TitleActionEffect.Mutate(LibraryMutation.Watched("lib1", true)),
            titleActionEffect(MarkWatched, movie),
        )
        assertEquals(TitleActionEffect.AddToWatchlist, titleActionEffect(AddToWatchlist, movie))
    }

    @Test
    fun inProgressMovieResumesAndWatchedMovieOffersUnwatched() {
        assertEquals(Resume, titleActions(item("movie", offset = 60_000), Membership.NotMember).first())
        val watched = item("movie", viewCount = 1)
        assertTrue(watched.watchState is WatchState.Watched)
        assertTrue(MarkUnwatched in titleActions(watched, Membership.NotMember))
        assertEquals(
            TitleActionEffect.Mutate(LibraryMutation.Watched("lib1", false)),
            titleActionEffect(MarkUnwatched, watched),
        )
    }

    @Test
    fun movieNotOnServerOnlyOpensAndSaves() {
        val missing = item("movie", availability = MediaAvailability.NotInLibrary)
        assertEquals(listOf(Open, AddToWatchlist), titleActions(missing, Membership.NotMember))
        assertEquals(listOf(Open, RemoveFromWatchlist), titleActions(missing, Membership.Member))
        assertEquals(
            TitleActionEffect.Mutate(LibraryMutation.RemoveWatchlist(missing)),
            titleActionEffect(RemoveFromWatchlist, missing),
        )
    }

    @Test
    fun episodePlaysAndMarksButIsNeverWatchlisted() {
        val episode = item("episode")
        assertEquals(listOf(Play, Open, MarkWatched), titleActions(episode, Membership.Unknown))
    }

    @Test
    fun showMarksTheWholeShowAndHasNoPlayRow() {
        val show = item("show", leafCount = 10, viewedLeafCount = 10)
        assertEquals(listOf(Open, MarkUnwatched, RemoveFromWatchlist), titleActions(show, Membership.Member))
        assertEquals(
            TitleActionEffect.Mutate(LibraryMutation.Watched("lib1", false)),
            titleActionEffect(MarkUnwatched, show),
        )
    }

    @Test
    fun continueWatchingItemCanBeRemoved() {
        val episode = item("episode", offset = 1_000)
        val actions = titleActions(episode, Membership.Unknown, continueWatching = true)
        assertEquals(listOf(Resume, Open, MarkWatched, RemoveContinueWatching), actions)
        assertEquals(
            TitleActionEffect.Mutate(LibraryMutation.RemoveContinueWatching("lib1")),
            titleActionEffect(RemoveContinueWatching, episode),
        )
    }

    @Test
    fun watchlistedItemUsesStoreMembershipThenItsOwnFlag() {
        val saved = item("movie", onWatchlist = true)
        assertTrue(RemoveFromWatchlist in titleActions(saved, Membership.Unknown))
        assertTrue(AddToWatchlist in titleActions(saved, Membership.NotMember))
        assertTrue(RemoveFromWatchlist in titleActions(item("movie"), Membership.Member))
    }

    @Test
    fun sheetWithoutPlayerDropsPlay() {
        assertFalse(Play in titleActions(item("movie"), Membership.NotMember, canPlay = false))
    }

    @Test
    fun sheetRowsUseOwnerWordsAndKeepScreenExtrasAfterPlayAndOpen() {
        val actions = titleActions(item("movie", offset = 5), Membership.Member, continueWatching = true)
        val extra = OptionItem("start-over", "Start over") {}
        val rows = titleActionOptions(actions, onAction = {}, extras = listOf(extra))
        assertEquals(
            listOf("Resume", "Open", "Start over", "Mark as watched", "Remove from Continue Watching", "Remove from watchlist"),
            rows.map { it.label },
        )
        assertTrue(rows.last().destructive)
        TitleAction.entries.forEach { assertFalse(it.label.contains('—')) }
        assertEquals("Removed from your watchlist", TitleActionsCopy.done(RemoveFromWatchlist))
        assertEquals("Marked as watched", TitleActionsCopy.done(MarkWatched))
    }

    @Test
    fun watchedOverlayFlipsShowsAtOnce() {
        val show = item("show", leafCount = 4, viewedLeafCount = 1)
        val state = MutationState(pending = LibraryMutation.Watched("lib1", true))
        assertTrue(applyMutationOverlay(listOf(show), state).single().watchState is WatchState.Watched)
        val unwatch = MutationState(pending = LibraryMutation.Watched("lib1", false))
        assertTrue(applyMutationOverlay(listOf(show), unwatch).single().watchState is WatchState.Unwatched)
    }

    @Test
    fun holdReleaseStillCannotClickTheFirstRow() {
        val guard = KeyUpReleaseGuard(consumeInitialUp = true)
        assertTrue(guard.shouldConsume(isConfirmKey = true, isKeyDown = false, isKeyUp = true))
        assertFalse(guard.shouldConsume(isConfirmKey = true, isKeyDown = true, isKeyUp = false))
        assertFalse(guard.shouldConsume(isConfirmKey = true, isKeyDown = false, isKeyUp = true))
    }

    private fun item(
        type: String,
        offset: Long = 0,
        viewCount: Int? = null,
        leafCount: Int? = null,
        viewedLeafCount: Int? = null,
        onWatchlist: Boolean = false,
        availability: MediaAvailability = MediaAvailability.InLibrary("lib1"),
    ) = MediaItem(
        ratingKey = "lib1",
        type = type,
        title = "Title",
        showTitle = null,
        summary = "",
        year = 2024,
        contentRating = null,
        seasonNumber = null,
        episodeNumber = null,
        durationMs = 100_000,
        viewOffsetMs = offset,
        artPath = null,
        landscapePath = null,
        posterPath = null,
        guid = "plex://$type/d1".takeIf { type == "movie" || type == "show" },
        availability = availability,
        onWatchlist = onWatchlist,
        viewCount = viewCount,
        leafCount = leafCount,
        viewedLeafCount = viewedLeafCount,
    )
}
