package dev.wattz.plexui.ui.browse

import androidx.compose.runtime.Immutable
import dev.wattz.plexui.data.FirstCharacter
import dev.wattz.plexui.data.GenreGroup
import dev.wattz.plexui.data.MediaAvailability
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.WatchState
import dev.wattz.plexui.data.tmdb.TmdbAvailability
import dev.wattz.plexui.data.tmdb.TmdbCard
import dev.wattz.plexui.ui.kit.Vocabulary
import dev.wattz.plexui.ui.kit.formatCount
import dev.wattz.plexui.ui.kit.formatRating
import dev.wattz.plexui.ui.kit.formatRuntime
import dev.wattz.plexui.ui.kit.formatTimeLeft
import dev.wattz.plexui.ui.kit.showProgressLabel

/**
 * B2 detail line: the fixed strip above a grid that names the focused title.
 * [meta] is year, runtime, rating, genres and scores; [status] is watched state or availability.
 */
@Immutable
internal data class BrowseDetailLine(
    val key: String,
    val title: String,
    val meta: List<String> = emptyList(),
    val status: String? = null,
) {
    val metaText: String = meta.joinToString("   ")
}

private const val DETAIL_GENRES = 2

internal fun browseDetailLine(item: MediaItem): BrowseDetailLine {
    if (item.type.equals("collection", ignoreCase = true)) {
        return BrowseDetailLine(
            key = item.ratingKey,
            title = item.title,
            meta = listOfNotNull(item.childCount?.takeIf { it > 0 }?.let { formatCount(it, "title", "titles") }),
        )
    }
    val isShow = item.type.equals("show", ignoreCase = true)
    val scores = listOfNotNull(
        formatRating(item.ratingImage, item.rating)?.valueText,
        formatRating(item.audienceRatingImage, item.audienceRating)?.valueText,
    ).distinct()
    val meta = listOfNotNull(
        item.year?.takeIf { it > 0 }?.toString(),
        if (isShow) item.childCount?.takeIf { it > 0 }?.let { formatCount(it, "season", "seasons") }
        else formatRuntime(item.durationMs),
        item.contentRating?.takeIf { it.isNotBlank() },
        item.genres.take(DETAIL_GENRES).joinToString(", ").ifBlank { null },
    ) + scores
    return BrowseDetailLine(key = item.ratingKey, title = item.primaryTitle, meta = meta, status = browseStatus(item))
}

private fun browseStatus(item: MediaItem): String? {
    if (item.availability == MediaAvailability.NotInLibrary) return Vocabulary.NOT_ON_YOUR_SERVER
    if (item.type.equals("show", ignoreCase = true)) {
        val sp = item.showProgress ?: return null
        return showProgressLabel(sp.viewed, sp.total).takeIf { sp.viewed > 0 }
    }
    return when (val ws = item.watchState) {
        WatchState.Watched -> Vocabulary.WATCHED
        is WatchState.InProgress -> ws.duration?.let { formatTimeLeft((it - ws.offset).coerceAtLeast(0L)) }
        WatchState.Unwatched -> null
    }
}

internal fun browseDetailLine(card: TmdbCard): BrowseDetailLine = BrowseDetailLine(
    key = card.title.key,
    title = card.title.title,
    meta = listOfNotNull(card.title.year?.toString()),
    status = when (card.availability) {
        is TmdbAvailability.OnServer -> Vocabulary.ON_YOUR_SERVER
        TmdbAvailability.NotOnServer -> Vocabulary.NOT_ON_YOUR_SERVER
        else -> null
    },
)

/**
 * B3: server genres ordered by how many titles they hold (most first, then by name).
 * Genres without a count (Plex Discover only) keep their order after the counted ones.
 */
internal fun orderGenresByCount(groups: List<GenreGroup>, counts: Map<String, Int>): List<GenreGroup> {
    val (counted, rest) = groups.partition { (counts[it.slug] ?: 0) > 0 }
    return counted.sortedWith(
        compareByDescending<GenreGroup> { counts[it.slug] ?: 0 }.thenBy { it.label.lowercase() },
    ) + rest
}

/** The bucket a grid position belongs to (positions count from the start of the whole list). */
internal fun letterBucketFor(buckets: List<FirstCharacter>, position: Int): FirstCharacter? =
    buckets.lastOrNull { it.offset <= position } ?: buckets.firstOrNull()

/** Right at the last column (or the last item) is the rail's entry point. */
internal fun isRightEdge(index: Int, total: Int, columns: Int): Boolean =
    index % columns == columns - 1 || index == total - 1
