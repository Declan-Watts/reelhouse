package dev.wattz.plexui

import dev.wattz.plexui.data.MediaAvailability
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.ui.home.groupRecentlyAdded
import org.junit.Assert.assertEquals
import org.junit.Test

class S4HomeSpotlightTest {
    @Test
    fun groupsSeasonsAndEpisodesAndKeepsNewestGroupDate() {
        fun related(key: String, type: String, show: String, added: Long, number: Int) =
            sampleItem(key, key, type = type, libraryAddedAt = added, episodeNumber = number).copy(
                parentRatingKey = show.takeIf { type == "season" },
                grandparentRatingKey = show,
            )
        val groups = groupRecentlyAdded(listOf(
            related("s1", "season", "one", 1, 1), related("s2", "season", "one", 4, 2),
            related("e1", "episode", "one", 12, 1), related("e2", "episode", "two", 7, 2),
            related("e3", "episode", "two", 8, 3), related("s3", "season", "three", 5, 1),
            related("e4", "episode", "four", 4, 4),
        ))
        assertEquals(listOf("s2", "e3", "s3", "e4"), groups.map { it.item.ratingKey })
        assertEquals(listOf(12L, 8L, 5L, 4L), groups.map { it.addedAt })
        assertEquals(listOf("2 new seasons", "2 new episodes", "Season 1 added", "New episode"), groups.map { it.label })
    }

    private fun sampleItem(
        ratingKey: String,
        title: String,
        type: String = "movie",
        seasonNumber: Int? = null,
        episodeNumber: Int? = null,
        durationMs: Long = 0L,
        viewOffsetMs: Long = 0L,
        libraryRatingKey: String = ratingKey,
        libraryAddedAt: Long? = null,
    ) = MediaItem(
        ratingKey = ratingKey,
        type = type,
        title = title,
        showTitle = null,
        summary = "",
        year = 2024,
        contentRating = null,
        seasonNumber = seasonNumber,
        episodeNumber = episodeNumber,
        durationMs = durationMs,
        viewOffsetMs = viewOffsetMs,
        artPath = null,
        landscapePath = null,
        posterPath = null,
        guid = "plex://$type/$ratingKey",
        availability = MediaAvailability.InLibrary(libraryRatingKey),
        libraryAddedAt = libraryAddedAt,
    )
}
