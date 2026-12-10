package dev.wattz.plexui.data

import androidx.compose.runtime.Immutable

@Immutable
internal data class PlexSeason(
    val metadata: PlexMetadataDto,
    val episodes: List<PlexMetadataDto>,
) {
    val total: Int get() = metadata.leafCount ?: episodes.size
    val watched: Int get() = metadata.viewedLeafCount ?: episodes.count { it.isWatched }
}

@Immutable
internal data class PlexDetail(
    val metadata: PlexMetadataDto,
    val seasons: List<PlexSeason> = emptyList(),
    val onDeckEpisode: PlexMetadataDto? = null,
) {
    val total: Int get() = metadata.leafCount ?: seasons.sumOf { it.total }
    val watched: Int get() = metadata.viewedLeafCount ?: seasons.sumOf { it.watched }
    val isWatched: Boolean
        get() = if (metadata.isShow) total > 0 && watched >= total else metadata.isWatched
}

@Immutable
internal data class ContinueEpisode(val episode: PlexMetadataDto, val restartingShow: Boolean)

internal fun selectContinueEpisode(
    episodes: List<PlexMetadataDto>,
    onDeckEpisode: PlexMetadataDto? = null,
): ContinueEpisode? {
    if (onDeckEpisode != null && onDeckEpisode.isEpisode) {
        val matched = episodes.firstOrNull { it.ratingKey == onDeckEpisode.ratingKey } ?: onDeckEpisode
        return ContinueEpisode(matched, restartingShow = false)
    }
    if (episodes.isEmpty()) return null

    // Skip Specials (season 0) unless a show only has Specials.
    val candidates = episodes.filter { it.parentIndex != 0 }.ifEmpty { episodes }

    val inProgress = candidates.firstOrNull { (it.viewOffset ?: 0L) > 0L }
    if (inProgress != null) return ContinueEpisode(inProgress, restartingShow = false)

    // Prefer the next unwatched episode after the latest watched episode so old skipped ones don't win.
    val lastWatchedIdx = candidates.indexOfLast { it.isWatched }
    val nextAfterWatched = if (lastWatchedIdx >= 0) {
        candidates.drop(lastWatchedIdx + 1).firstOrNull { !it.isWatched }
    } else {
        null
    }
    val unwatched = nextAfterWatched ?: candidates.firstOrNull { !it.isWatched }
    if (unwatched != null) return ContinueEpisode(unwatched, restartingShow = false)

    val first = candidates.firstOrNull { it.parentIndex == 1 && it.index == 1 }
        ?: candidates.firstOrNull()
    return first?.let { ContinueEpisode(it, restartingShow = true) }
}
