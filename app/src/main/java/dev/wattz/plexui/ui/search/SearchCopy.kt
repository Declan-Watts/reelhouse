package dev.wattz.plexui.ui.search

/** User-facing Search copy (S1). Kept in the package, not in Vocabulary. */
internal object SearchCopy {
    const val FIELD_HINT = "Movies and shows"
    const val RECENT = "Recent searches"
    const val CLEAR = "Clear"
    const val TRENDING = "Trending"
    const val UPDATING = "Updating"
    const val SPACE = "Space"
    const val DELETE = "Delete"
    const val VOICE = "Voice"
    const val VOICE_PROMPT = "Say a movie or show"
    const val BEST_ON_SERVER = "Best match · On your server"
    const val BEST_NOT_ON_SERVER = "Best match · Not on your server"
    const val EPISODES = "Episodes"
    const val DETAILS = "Details"
    const val START_OVER = "Start over"
    const val SERVER_FAILED = "Couldn't search your server"
    const val CATALOG_FAILED = "Couldn't search the catalog"
    const val TRENDING_FAILED = "Couldn't load trending"
    const val NO_MATCHES_LINE = "Not on your server and not in the catalog."
    const val DID_YOU_MEAN = "Did you mean"
    const val BROWSE_GENRES = "Browse genres"
    const val SHOW_ALL = "Show all"

    fun noMatches(query: String, scope: SearchScope): String =
        if (scope == SearchScope.All) "No matches for \"$query\""
        else "No ${scope.label.lowercase()} matches for \"$query\""

    fun capNote(limit: Int): String = "Showing $limit. Add a word to narrow it."
}
