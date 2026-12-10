package dev.wattz.plexui.ui.detail

/** User-facing words for the Round 2 Title page (T2 fixed hero, switching pane; T3 episode list). */
internal object TitleCopy {
    const val TRAILER = "Trailer"
    const val ADD_TO_WATCHLIST = "Add to watchlist"
    const val SAVED = "Saved"
    const val MORE = "More"
    const val DOWNLOAD = "Download"
    const val CHECK_SERVER_AGAIN = "Check server again"
    const val WATCHED = "Watched"
    const val UP_NEXT = "Up next"
    const val EPISODE_HINT = "OK plays. Hold OK or Menu for details."

    const val RELEASED = "Released"
    const val RUNTIME = "Runtime"
    const val RATING = "Rating"
    const val GENRES = "Genres"
    const val STUDIO = "Studio"
    const val DIRECTOR = "Director"
    const val DIRECTORS = "Directors"
    const val WRITERS = "Writers"
    const val VIDEO = "Video"
    const val AUDIO_SUBS = "Audio and subtitles"
    const val WHERE = "Where"
    const val NOT_ON_SERVER_WHERE = "Not on your server. Download asks for it."

    const val LOOKING = "Looking on your server"

    fun moreWith(name: String): String = "More with $name"
    fun nothingMoreWith(name: String): String = "Nothing else with $name on your server."
}
