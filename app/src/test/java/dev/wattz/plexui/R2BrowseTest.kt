package dev.wattz.plexui

import dev.wattz.plexui.data.FirstCharacter
import dev.wattz.plexui.data.GenreGroup
import dev.wattz.plexui.data.MediaAvailability
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.ui.browse.browseDetailLine
import dev.wattz.plexui.ui.browse.isRightEdge
import dev.wattz.plexui.ui.browse.letterBucketFor
import dev.wattz.plexui.ui.browse.orderGenresByCount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class R2BrowseTest {

    private fun genre(slug: String, label: String = slug.replaceFirstChar { it.uppercase() }) =
        GenreGroup(label = label, slug = slug, tagIds = listOf(slug))

    @Test
    fun genresOrderByCountThenNameAndKeepUncountedLast() {
        val groups = listOf(genre("comedy"), genre("action"), genre("biography"), genre("drama"), genre("adventure"))
        val counts = mapOf("comedy" to 172, "action" to 211, "drama" to 213, "adventure" to 211)
        val ordered = orderGenresByCount(groups, counts).map { it.slug }
        assertEquals(listOf("drama", "action", "adventure", "comedy", "biography"), ordered)
    }

    @Test
    fun genresWithoutCountsKeepTheirOrder() {
        val groups = listOf(genre("b"), genre("a"))
        assertEquals(listOf("b", "a"), orderGenresByCount(groups, emptyMap()).map { it.slug })
    }

    @Test
    fun letterBucketIsTheLastBucketAtOrBeforeThePosition() {
        val buckets = listOf(FirstCharacter("#", 3, 0), FirstCharacter("A", 10, 3), FirstCharacter("B", 5, 13))
        assertEquals("#", letterBucketFor(buckets, 0)?.label)
        assertEquals("A", letterBucketFor(buckets, 3)?.label)
        assertEquals("A", letterBucketFor(buckets, 12)?.label)
        assertEquals("B", letterBucketFor(buckets, 40)?.label)
        assertNull(letterBucketFor(emptyList(), 4))
    }

    @Test
    fun rightEdgeIsTheLastColumnOrTheLastItem() {
        assertTrue(isRightEdge(6, 30, 7))
        assertTrue(isRightEdge(13, 30, 7))
        assertFalse(isRightEdge(5, 30, 7))
        assertTrue(isRightEdge(9, 10, 7))
    }

    @Test
    fun detailLineNamesYearRuntimeRatingGenresScoresAndWatchedState() {
        val line = browseDetailLine(
            item().copy(
                durationMs = 95 * 60_000L,
                contentRating = "TV-MA",
                genres = listOf("Crime", "Drama", "Thriller"),
                rating = 9.0,
                ratingImage = "rottentomatoes://image.rating.ripe",
                viewCount = 1,
            ),
        )
        assertEquals("28 Days Later", line.title)
        assertEquals(listOf("2002", "1h 35m", "TV-MA", "Crime, Drama", "90%"), line.meta)
        assertEquals("Watched", line.status)
    }

    @Test
    fun detailLineMarksTitlesNotOnTheServer() {
        val line = browseDetailLine(item().copy(availability = MediaAvailability.NotInLibrary))
        assertEquals("Not on your server", line.status)
    }

    private fun item() = MediaItem(
        ratingKey = "k1",
        type = "movie",
        title = "28 Days Later",
        showTitle = null,
        summary = "",
        year = 2002,
        contentRating = null,
        seasonNumber = null,
        episodeNumber = null,
        durationMs = 0L,
        viewOffsetMs = 0L,
        artPath = null,
        landscapePath = null,
        posterPath = null,
    )
}
