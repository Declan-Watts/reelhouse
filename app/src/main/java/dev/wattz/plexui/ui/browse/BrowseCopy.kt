package dev.wattz.plexui.ui.browse

import dev.wattz.plexui.ui.kit.formatCount

/** Round 2 Browse strings (B2 detail line, B3 genre grid). */
internal object BrowseCopy {
    const val MOST_TITLES_FIRST = "most titles first"
    const val FROM_DISCOVER = "from Plex Discover"
    const val FROM_TMDB = "from TMDB"
    const val MORE_ON_DISCOVER = "more on Plex Discover"
    const val LETTER_RAIL = "Jump to letter"

    fun genresHeader(total: Int, counted: Boolean): String {
        val base = formatCount(total, "genre", "genres")
        return if (counted) "$base, $MOST_TITLES_FIRST" else base
    }

    fun discoverExtra(count: Int): String? = if (count > 0) "+$count $FROM_DISCOVER" else null

    fun onYourServer(count: Int?, tmdbOnly: Boolean): String {
        val source = if (tmdbOnly) FROM_TMDB else MORE_ON_DISCOVER
        return if (count != null && count > 0) "$count on your server · $source" else source.replaceFirstChar { it.uppercase() }
    }

    fun letterCount(label: String, count: Int, singular: String, plural: String): String =
        "$label · ${formatCount(count, singular, plural)}"
}
