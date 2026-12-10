package dev.wattz.plexui.ui.kit

import dev.wattz.plexui.data.LibraryMutation

/** Words for the shared Hold OK title sheet and its toasts (R5-HOLD). Matches web titleActionsCopy. */
internal object TitleActionsCopy {
    const val PLAY = "Play"
    const val RESUME = "Resume"
    const val OPEN = "Open"
    const val MARK_WATCHED = "Mark as watched"
    const val MARK_UNWATCHED = "Mark as unwatched"
    const val REMOVE_CONTINUE = "Remove from Continue Watching"
    const val ADD_WATCHLIST = "Add to watchlist"
    const val REMOVE_WATCHLIST = "Remove from watchlist"

    const val MARKED_WATCHED = "Marked as watched"
    const val MARKED_UNWATCHED = "Marked as unwatched"
    const val REMOVED_CONTINUE = "Removed from Continue Watching"
    const val ADDED_WATCHLIST = "Added to your watchlist"
    const val REMOVED_WATCHLIST = "Removed from your watchlist"

    fun done(action: TitleAction): String = when (action) {
        TitleAction.MarkWatched -> MARKED_WATCHED
        TitleAction.MarkUnwatched -> MARKED_UNWATCHED
        TitleAction.RemoveContinueWatching -> REMOVED_CONTINUE
        TitleAction.AddToWatchlist -> ADDED_WATCHLIST
        TitleAction.RemoveFromWatchlist -> REMOVED_WATCHLIST
        TitleAction.Play, TitleAction.Resume, TitleAction.Open -> ""
    }

    fun failed(action: TitleAction): String = when (action) {
        TitleAction.MarkWatched -> "Couldn't mark as watched"
        TitleAction.MarkUnwatched -> "Couldn't mark as unwatched"
        TitleAction.RemoveContinueWatching -> "Couldn't remove from Continue Watching"
        TitleAction.AddToWatchlist -> "Couldn't add to your watchlist"
        TitleAction.RemoveFromWatchlist -> "Couldn't remove from your watchlist"
        TitleAction.Play, TitleAction.Resume, TitleAction.Open -> "Something went wrong"
    }

    fun failed(mutation: LibraryMutation): String = when (mutation) {
        is LibraryMutation.Watched -> failed(if (mutation.watched) TitleAction.MarkWatched else TitleAction.MarkUnwatched)
        is LibraryMutation.RemoveContinueWatching -> failed(TitleAction.RemoveContinueWatching)
        is LibraryMutation.RemoveWatchlist -> failed(TitleAction.RemoveFromWatchlist)
    }
}
