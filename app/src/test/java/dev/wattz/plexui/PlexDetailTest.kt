package dev.wattz.plexui

import dev.wattz.plexui.data.PlexDetail
import dev.wattz.plexui.data.PlexSeason
import dev.wattz.plexui.data.parseMetadataContainer
import dev.wattz.plexui.data.selectContinueEpisode
import dev.wattz.plexui.data.toMediaItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlexDetailTest {
    private val episodes = parseMetadataContainer(
        """
        {
          "MediaContainer": {"Metadata": [
            {"type": "episode", "ratingKey": "111", "title": "Pilot", "index": 1, "parentIndex": 1,
             "viewCount": 1, "grandparentRatingKey": "100", "parentRatingKey": "110", "duration": 2520000},
            {"type": "episode", "ratingKey": "112", "title": "Second", "index": 2, "parentIndex": 1,
             "grandparentRatingKey": "100", "parentRatingKey": "110", "duration": 2520000},
            {"type": "episode", "ratingKey": "113", "title": "Third", "index": 3, "parentIndex": 1,
             "grandparentRatingKey": "100", "parentRatingKey": "110", "viewOffset": 630001, "duration": 2520000},
            {"type": "episode", "ratingKey": "114", "title": "Fourth", "index": 4, "parentIndex": 1,
             "grandparentRatingKey": "100", "parentRatingKey": "110", "viewOffset": 900000, "duration": 2520000}
          ]}
        }
        """.trimIndent(),
    )

    @Test
    fun parsesDetailFieldsAndSeasonProgressAndResolvesTheShowKey() {
        val show = parseMetadataContainer(
            """
            {"MediaContainer": {"Metadata": [{
              "type": "show", "ratingKey": "100", "title": "Fixture Show", "year": 2026,
              "contentRating": "TV-14", "art": "/library/metadata/100/art/1", "duration": 2520000,
              "Genre": [{"tag": "Drama"}, {"tag": "Comedy"}],
              "leafCount": 30, "viewedLeafCount": 18
            }]}}
            """.trimIndent(),
        ).single()
        val season = parseMetadataContainer(
            """
            {"MediaContainer": {"Metadata": [{
              "type": "season", "ratingKey": "110", "title": "Season 1",
              "index": 1, "leafCount": 10, "viewedLeafCount": 8
            }]}}
            """.trimIndent(),
        ).single()
        val detail = PlexDetail(show, listOf(PlexSeason(season, episodes)))

        assertTrue(show.isShow)
        assertEquals(listOf("Drama", "Comedy"), show.genres.map { it.tag })
        assertEquals("/library/metadata/100/art/1", show.art)
        assertEquals(2_520_000L, show.duration)
        assertEquals(30, detail.total)
        assertEquals(18, detail.watched)
        assertFalse(detail.isWatched)
        assertEquals(10, detail.seasons.single().total)
        assertEquals(8, detail.seasons.single().watched)
        assertTrue(episodes.first().isWatched)
        assertEquals("110", episodes.first().parentRatingKey)
        assertEquals("100", episodes.first().toMediaItem().detailRatingKey)
        assertTrue(episodes[2].toMediaItem().isPartiallyWatched)
        assertEquals(630_001L, episodes[2].viewOffset)
    }

    @Test
    fun continuesTheFirstEpisodeWithAnOffsetBeforeAnyUnwatchedEpisode() {
        val selected = requireNotNull(selectContinueEpisode(episodes))
        assertEquals("113", selected.episode.ratingKey)
        assertFalse(selected.restartingShow)
    }

    @Test
    fun continuesTheFirstUnwatchedEpisodeWhenThereIsNoOffset() {
        val selected = requireNotNull(selectContinueEpisode(episodes.map { it.copy(viewOffset = null) }))
        assertEquals("112", selected.episode.ratingKey)
        assertFalse(selected.restartingShow)
    }

    @Test
    fun restartsAtSeasonOneEpisodeOneWhenAllEpisodesAreWatched() {
        val specials = episodes.first().copy(ratingKey = "101", parentIndex = 0)
        val watchedEpisodes = listOf(specials) + episodes.map { it.copy(viewOffset = null, viewCount = 1) }
        val selected = requireNotNull(selectContinueEpisode(watchedEpisodes))

        assertEquals("111", selected.episode.ratingKey)
        assertTrue(selected.restartingShow)
        assertNull(selectContinueEpisode(emptyList()))
    }
}
