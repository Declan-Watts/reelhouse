package dev.wattz.plexui.ui.watchlist

import androidx.compose.runtime.Immutable
import dev.wattz.plexui.data.MediaAvailability
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.PlexSeason
import dev.wattz.plexui.data.orderSavedTitles
import dev.wattz.plexui.data.selectContinueEpisode
import dev.wattz.plexui.ui.PlayRequest
import dev.wattz.plexui.ui.kit.Vocabulary
import java.util.Locale

enum class WatchlistSort(val id: String) {
    Saved("saved"),
    Title("title"),
}

internal fun watchlistSortOptionLabel(sort: WatchlistSort, hasTimestamps: Boolean): String = when (sort) {
    WatchlistSort.Title -> "Title"
    WatchlistSort.Saved -> if (hasTimestamps) "Newest saved" else "Saved order"
}

internal fun watchlistSortChipLabel(sort: WatchlistSort, hasTimestamps: Boolean): String =
    "Sort: ${watchlistSortOptionLabel(sort, hasTimestamps)}"

@Immutable
internal data class WatchlistGroups(
    val ready: List<MediaItem> = emptyList(),
    val waiting: List<MediaItem> = emptyList(),
    val unknown: List<MediaItem> = emptyList(),
    val hasTimestamps: Boolean = false,
) {
    val isEmpty: Boolean
        get() = ready.isEmpty() && waiting.isEmpty() && unknown.isEmpty()

    val orderedKeys: List<String>
        get() = buildList(ready.size + waiting.size + unknown.size) {
            ready.forEach { add(watchlistCardKey(it)) }
            waiting.forEach { add(watchlistCardKey(it)) }
            unknown.forEach { add(watchlistCardKey(it)) }
        }
}

internal fun watchlistCardKey(item: MediaItem): String =
    item.discoverRatingKey ?: item.ratingKey

internal fun groupWatchlistItems(
    items: List<MediaItem>,
    sort: WatchlistSort,
): WatchlistGroups {
    val hasTimestamps = items.any { it.watchlistedAt != null }
    val readyRaw = mutableListOf<MediaItem>()
    val waitingRaw = mutableListOf<MediaItem>()
    val unknownRaw = mutableListOf<MediaItem>()

    for (item in items) {
        when (item.availability) {
            is MediaAvailability.InLibrary -> readyRaw.add(item)
            MediaAvailability.NotInLibrary -> waitingRaw.add(item)
            MediaAvailability.Unknown -> unknownRaw.add(item)
        }
    }

    val byTitle = compareBy<MediaItem> { it.primaryTitle.lowercase(Locale.ROOT) }
    val ready = when (sort) {
        WatchlistSort.Title -> readyRaw.sortedWith(byTitle)
        WatchlistSort.Saved -> orderSavedTitles(readyRaw)
    }
    val waiting = when (sort) {
        WatchlistSort.Title -> waitingRaw.sortedWith(byTitle)
        WatchlistSort.Saved -> orderSavedTitles(waitingRaw)
    }
    val unknown = when (sort) {
        WatchlistSort.Title -> unknownRaw.sortedWith(byTitle)
        WatchlistSort.Saved -> orderSavedTitles(unknownRaw)
    }

    return WatchlistGroups(
        ready = ready,
        waiting = waiting,
        unknown = unknown,
        hasTimestamps = hasTimestamps,
    )
}

internal fun selectWatchlistSuggestions(
    trending: List<MediaItem>,
    limit: Int = 3,
): List<MediaItem> {
    if (limit <= 0 || trending.isEmpty()) return emptyList()
    val top = trending.take(limit)
    if (top.any { it.isInLibrary }) return top
    val firstOnServer = trending.firstOrNull { it.isInLibrary } ?: return top
    return listOf(firstOnServer) + top.take(limit - 1)
}

internal fun nextFocusKeyAfterRemoval(
    orderedKeys: List<String>,
    removedKey: String,
): String? {
    val index = orderedKeys.indexOf(removedKey)
    if (index < 0) return orderedKeys.firstOrNull()
    val remaining = orderedKeys.filterNot { it == removedKey }
    if (remaining.isEmpty()) return null
    return remaining[index.coerceAtMost(remaining.lastIndex)]
}

/** A show key has no media, so Play on a show starts the same next episode Home and Detail pick. */
internal fun watchlistNeedsEpisode(item: MediaItem): Boolean = item.type.equals("show", ignoreCase = true)

internal fun watchlistShowPlayRequest(seasons: List<PlexSeason>): PlayRequest? =
    selectContinueEpisode(seasons.flatMap { it.episodes })?.let {
        PlayRequest(it.episode.ratingKey, fromStart = it.restartingShow)
    }

/** Only a confirmed "not on your server" earns Download; an unchecked server keeps Watchlist. */
internal fun suggestionMaybeOnServer(item: MediaItem): Boolean = item.availability !is MediaAvailability.NotInLibrary

internal fun suggestionSavedToast(item: MediaItem): String =
    if (suggestionMaybeOnServer(item)) Vocabulary.TOAST_WATCHLIST_SAVED else Vocabulary.TOAST_DOWNLOAD_SAVED

/** Where focus goes when a focused toast leaves: the last card still listed, else the first, else "" (Browse). */
internal fun toastReturnFocusKey(lastFocusedKey: String?, orderedKeys: List<String>): String =
    lastFocusedKey?.takeIf { it in orderedKeys } ?: orderedKeys.firstOrNull() ?: ""
