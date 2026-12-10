package dev.wattz.plexui

import dev.wattz.plexui.data.buildTranscodePhotoUrl
import dev.wattz.plexui.data.parseMediaContainer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlexMediaParsingTest {

    @Test
    fun parsesContinueWatchingEpisodeAndCalculatesProgressAndMeta() {
        // Duration = 46 min (2,760,000 ms), viewOffset = 23 min (1,380,000 ms) -> 50% watched, 23 min left
        val fixture = """
            {
              "MediaContainer": {
                "size": 1,
                "Metadata": [
                  {
                    "ratingKey": "5501",
                    "key": "/library/metadata/5501",
                    "type": "episode",
                    "title": "Trojan's Horse",
                    "grandparentTitle": "Severance",
                    "parentTitle": "Season 2",
                    "contentRating": "TV-MA",
                    "summary": "The team confronts unexpected fallout inside Lumon.",
                    "index": 5,
                    "parentIndex": 2,
                    "year": 2025,
                    "thumb": "/library/metadata/5501/thumb/170000",
                    "art": "/library/metadata/5000/art/170000",
                    "grandparentThumb": "/library/metadata/5000/thumb/170000",
                    "duration": 2760000,
                    "viewOffset": 1380000
                  }
                ]
              }
            }
        """.trimIndent()

        val items = parseMediaContainer(fixture)
        assertEquals(1, items.size)

        val ep = items.first()
        assertEquals("5501", ep.ratingKey)
        assertTrue(ep.isEpisode)
        assertEquals("Severance", ep.primaryTitle)
        assertEquals("S2 · E5", ep.episodeCode)
        assertEquals("S2 · E5 · Trojan's Horse", ep.episodeSubtitle)
        assertTrue(ep.isPartiallyWatched)
        assertEquals(0.5f, ep.progressFraction, 0.001f)
        assertEquals(23, ep.remainingMinutes)
        assertEquals("23 min left", ep.remainingLabel)
        assertEquals("2025 · TV-MA · S2 · E5 · 23 min left", ep.heroMetaLine)
        assertEquals("/library/metadata/5501/thumb/170000", ep.landscapePath)
        assertEquals("/library/metadata/5000/thumb/170000", ep.posterPath)
        assertEquals("/library/metadata/5000/art/170000", ep.artPath)
    }

    @Test
    fun parsesHubWrappedContinueWatchingAndUnwatchedMovie() {
        val fixture = """
            {
              "MediaContainer": {
                "Hub": [
                  {
                    "title": "Continue Watching",
                    "hubIdentifier": "home.continue",
                    "Metadata": [
                      {
                        "ratingKey": "9001",
                        "type": "movie",
                        "title": "Dune: Part Two",
                        "contentRating": "PG-13",
                        "summary": "Paul Atreides unites with the Fremen.",
                        "year": 2024,
                        "thumb": "/library/metadata/9001/thumb/111",
                        "art": "/library/metadata/9001/art/111",
                        "duration": 9960000
                      }
                    ]
                  }
                ]
              }
            }
        """.trimIndent()

        val items = parseMediaContainer(fixture)
        assertEquals(1, items.size)

        val movie = items.first()
        assertFalse(movie.isEpisode)
        assertEquals("Dune: Part Two", movie.primaryTitle)
        assertNull(movie.episodeCode)
        assertNull(movie.episodeSubtitle)
        assertFalse(movie.isPartiallyWatched)
        assertEquals(0f, movie.progressFraction, 0.0001f)
        assertNull(movie.remainingLabel)
        assertEquals("2024 · PG-13", movie.heroMetaLine)
        assertEquals("/library/metadata/9001/art/111", movie.landscapePath)
        assertEquals("/library/metadata/9001/thumb/111", movie.posterPath)
    }

    @Test
    fun buildsTranscodePhotoUrlWithEncodedPathAndToken() {
        val url = buildTranscodePhotoUrl(
            serverBaseUrl = "https://192-168-1-50.example.plex.direct:32400/",
            imagePath = "/library/metadata/9001/thumb/111",
            accessToken = "fake-token",
            width = 280,
            height = 420,
        )

        assertEquals(
            "https://192-168-1-50.example.plex.direct:32400/photo/:/transcode?width=280&height=420&minSize=1&upscale=0&url=%2Flibrary%2Fmetadata%2F9001%2Fthumb%2F111&X-Plex-Token=fake-token",
            url,
        )
        assertNull(
            buildTranscodePhotoUrl(
                serverBaseUrl = "https://192-168-1-50.example.plex.direct:32400",
                imagePath = null,
                accessToken = "fake-token",
                width = 280,
                height = 420,
            ),
        )
    }

    @Test
    fun labelsRecentlyAddedSeasonByShowAndOpensTheShow() {
        val fixture = """
            {"MediaContainer": {"Metadata": [
              {"ratingKey": "210", "type": "season", "title": "Season 4", "index": 4,
               "parentTitle": "Below Deck Mediterranean", "parentRatingKey": "200"}
            ]}}
        """.trimIndent()

        val season = parseMediaContainer(fixture).single()

        assertEquals("Below Deck Mediterranean", season.primaryTitle)
        assertEquals("200", season.detailRatingKey)
        assertEquals("Season 4", season.heroMetaLine)
    }
}
