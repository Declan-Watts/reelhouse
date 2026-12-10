package dev.wattz.plexui

import dev.wattz.plexui.data.MediaAvailability
import dev.wattz.plexui.data.buildTranscodePhotoUrl
import dev.wattz.plexui.data.discoverGenreSlug
import dev.wattz.plexui.data.extractDiscoverRatingKey
import dev.wattz.plexui.data.parseDiscoverHubs
import dev.wattz.plexui.data.parseDiscoverItems
import dev.wattz.plexui.data.parseDiscoverSearch
import dev.wattz.plexui.data.parseLibraryGenres
import dev.wattz.plexui.data.parseLibraryGuidIndex
import dev.wattz.plexui.data.parseLibrarySearchHubs
import dev.wattz.plexui.data.parseLibrarySections
import dev.wattz.plexui.data.parseMetadataContainer
import dev.wattz.plexui.data.parseUserState
import dev.wattz.plexui.data.selectDiscoverHomeHubs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlexDiscoverAndLibraryParsingTest {

    @Test
    fun mapsCanonicalDiscoverGenresAfterNormalization() {
        val slugs = listOf(
            "action", "animation", "anime", "comedy", "crime", "documentary", "drama", "family", "horror", "music",
            "news", "reality", "romance", "sci-fi-and-fantasy", "thriller", "war", "western",
        )
        for (slug in slugs) {
            assertEquals(slug, discoverGenreSlug(" ${slug.uppercase()} "))
        }
    }

    @Test
    fun mapsGenreAliasesAndLeavesUnknownGenresUnmapped() {
        val aliases = mapOf(
            "Adventure" to "action",
            "Science  Fiction" to "sci-fi-and-fantasy",
            "Sci-Fi" to "sci-fi-and-fantasy",
            "Fantasy" to "sci-fi-and-fantasy",
            "Sci-Fi & Fantasy" to "sci-fi-and-fantasy",
            "Mystery" to "thriller",
            "Suspense" to "thriller",
            "Kids" to "family",
            "Children" to "family",
            "Musical" to "music",
            "Reality TV" to "reality",
        )
        for ((title, slug) in aliases) {
            assertEquals(slug, discoverGenreSlug(title))
        }
        assertNull(discoverGenreSlug("Film Noir"))
        assertNull(discoverGenreSlug(" "))
    }

    @Test
    fun parsesDiscoverSearchMoviesAndShowsWithAbsoluteImagesAndGuid() {
        val fixture = """
            {
              "MediaContainer": {
                "identifier": "tv.plex.provider.discover",
                "size": 1,
                "SearchResults": [
                  {
                    "id": "external",
                    "title": "More Ways To Watch",
                    "size": 2,
                    "SearchResult": [
                      {
                        "score": 0.93,
                        "Metadata": {
                          "ratingKey": "5d776cac47dd6e001f6ee059",
                          "guid": "plex://movie/5d776cac47dd6e001f6ee059",
                          "type": "movie",
                          "title": "Dune",
                          "year": 2021,
                          "duration": 9300000,
                          "thumb": "https://metadata-static.plex.tv/8/gracenote/dune.jpg",
                          "art": "https://metadata-static.plex.tv/4/gracenote/dune-art.jpg"
                        }
                      },
                      {
                        "score": 0.59,
                        "Metadata": {
                          "ratingKey": "5e161279168f3f001e447a5c",
                          "guid": "plex://show/5e161279168f3f001e447a5c",
                          "type": "show",
                          "title": "Dune: Prophecy",
                          "year": 2024,
                          "duration": 3600000,
                          "thumb": "https://image.tmdb.org/t/p/original/prophecy.jpg",
                          "art": "https://image.tmdb.org/t/p/original/prophecy-art.jpg"
                        }
                      },
                      {
                        "score": 0.2
                      }
                    ]
                  }
                ]
              }
            }
        """.trimIndent()

        val items = parseDiscoverSearch(fixture)
        assertEquals(2, items.size)

        val movie = items[0]
        assertEquals("5d776cac47dd6e001f6ee059", movie.ratingKey)
        assertEquals("plex://movie/5d776cac47dd6e001f6ee059", movie.guid)
        assertEquals("Dune", movie.title)
        assertEquals(2021, movie.year)
        assertEquals(MediaAvailability.NotInLibrary, movie.availability)
        assertFalse(movie.isInLibrary)
        assertFalse(movie.onWatchlist)
        assertEquals("5d776cac47dd6e001f6ee059", movie.discoverRatingKey)
        assertEquals("https://metadata-static.plex.tv/8/gracenote/dune.jpg", movie.posterPath)
        assertEquals("https://metadata-static.plex.tv/4/gracenote/dune-art.jpg", movie.artPath)

        val show = items[1]
        assertEquals("show", show.type)
        assertEquals("Dune: Prophecy", show.title)
        assertEquals("5e161279168f3f001e447a5c", show.discoverRatingKey)
    }

    @Test
    fun trendingAcceptsOpaquePromoPartIdsAndPreservesNumericServerIds() {
        val fixture = """
            {"MediaContainer":{"Metadata":[
              {"ratingKey":"catalog-movie","type":"movie","title":"Trending movie",
               "Media":[{"Part":[{"id":"promo-4d103","key":"/trailer.mp4"}]}]},
              {"ratingKey":"42","type":"movie","title":"Second movie",
               "Media":[{"Part":[{"id":"85","key":"/library/parts/85/file"}]}]}
            ]}}
        """.trimIndent()

        assertEquals(listOf("Trending movie", "Second movie"), parseDiscoverItems(fixture).map { it.title })
        val parts = parseMetadataContainer(fixture).map { it.media.single().parts.single() }
        assertNull(parts[0].id)
        assertEquals(85L, parts[1].id)
    }

    @Test
    fun parsesDiscoverHomeHubsAndFiltersNonMediaHubs() {
        val fixture = """
            {
              "MediaContainer": {
                "librarySectionID": "home",
                "identifier": "tv.plex.provider.discover",
                "size": 7,
                "Hub": [
                  {"placeholder": true, "style": "availabilityPlatforms", "title": "Your Selected Services", "type": "mixed", "hubIdentifier": "home.preferred-services", "key": "/hubs/sections/home/preferred-services"},
                  {"placeholder": true, "title": "New Trailers", "type": "clip", "hubIdentifier": "home.recently-released-trailers", "key": "/hubs/sections/home/recently-released-trailers"},
                  {"placeholder": true, "title": "Most Watchlisted This Week", "type": "mixed", "hubIdentifier": "home.top_watchlisted", "key": "/hubs/sections/home/top_watchlisted"},
                  {"placeholder": true, "title": "Santa’s Nice List", "type": "mixed", "style": "shelf", "hubIdentifier": "home.festive-favorites", "key": "/hubs/sections/home/festive-favorites"},
                  {"placeholder": true, "title": "Trending on Plex", "type": "mixed", "hubIdentifier": "home.trending-plex", "key": "/hubs/sections/home/trending-plex"},
                  {"placeholder": true, "title": "Coming Soon", "type": "mixed", "hubIdentifier": "home.coming-soon", "key": "/hubs/sections/home/coming-soon"},
                  {"placeholder": true, "style": "button", "title": "Browse by Genre", "type": "directory", "hubIdentifier": "home.genres", "key": "/hubs/sections/home/genres"}
                ]
              }
            }
        """.trimIndent()

        val allHubs = parseDiscoverHubs(fixture)
        assertEquals(7, allHubs.size)

        val selected = selectDiscoverHomeHubs(allHubs)
        assertEquals(
            listOf("home.trending-plex", "home.top_watchlisted", "home.coming-soon"),
            selected.map { it.hubIdentifier },
        )
    }

    @Test
    fun parsesDiscoverWatchlistAndEmptyWatchlist() {
        val nonEmpty = """
            {
              "MediaContainer": {
                "librarySectionID": "watchlist",
                "librarySectionTitle": "Watchlist",
                "identifier": "tv.plex.provider.discover",
                "size": 1,
                "Metadata": [
                  {
                    "guid": "plex://movie/5eb8f22237ccbe0041723253",
                    "ratingKey": "5eb8f22237ccbe0041723253",
                    "type": "movie",
                    "title": "Dune: Part Two",
                    "contentRating": "PG-13",
                    "duration": 10020000,
                    "year": 2024,
                    "thumb": "https://metadata-static.plex.tv/1/gracenote/dune2.jpg",
                    "art": "https://metadata-static.plex.tv/b/gracenote/dune2-art.jpg",
                    "userState": false
                  }
                ]
              }
            }
        """.trimIndent()
        val empty = """
            {"MediaContainer":{"librarySectionID":"watchlist","size":0,"totalSize":0}}
        """.trimIndent()

        val items = parseDiscoverItems(nonEmpty, onWatchlist = true)
        assertEquals(1, items.size)
        val item = items.single()
        assertEquals("Dune: Part Two", item.title)
        assertEquals("plex://movie/5eb8f22237ccbe0041723253", item.guid)
        assertEquals(MediaAvailability.NotInLibrary, item.availability)
        assertTrue(item.onWatchlist)

        assertTrue(parseDiscoverItems(empty, onWatchlist = true).isEmpty())
    }

    @Test
    fun parsesUserState() {
        val fixture = """
            {
              "MediaContainer": {
                "identifier": "tv.plex.provider.discover",
                "size": 1,
                "UserState": [
                  {"ratingKey": "5eb8f22237ccbe0041723253", "type": "movie", "viewCount": 0, "viewOffset": 0}
                ]
              }
            }
        """.trimIndent()

        val state = parseUserState(fixture)
        assertNotNull(state)
        assertEquals("5eb8f22237ccbe0041723253", state?.ratingKey)
        assertNull(state?.watchlistedAt)
    }

    @Test
    fun parsesLibrarySearchHubsAndIgnoresNonVideoHubs() {
        val fixture = """
            {
              "MediaContainer": {
                "size": 4,
                "Hub": [
                  {
                    "title": "Movies",
                    "type": "movie",
                    "hubIdentifier": "movie",
                    "Metadata": [
                      {
                        "ratingKey": "26296",
                        "guid": "plex://movie/5d7768282ec6b5001f6ba4da",
                        "type": "movie",
                        "title": "GoodFellas",
                        "year": 1990,
                        "thumb": "/library/metadata/26296/thumb/1",
                        "art": "/library/metadata/26296/art/1",
                        "addedAt": 1796017512
                      }
                    ]
                  },
                  {
                    "title": "Episodes",
                    "type": "episode",
                    "hubIdentifier": "episode",
                    "Metadata": [
                      {
                        "ratingKey": "20064",
                        "parentRatingKey": "20017",
                        "grandparentRatingKey": "19934",
                        "guid": "plex://episode/5d9c12d97b5c2e001e6cc33b",
                        "grandparentGuid": "plex://show/5d9c086f2df347001e3b27b0",
                        "type": "episode",
                        "title": "Good Grief",
                        "grandparentTitle": "Arrested Development",
                        "parentIndex": 2,
                        "index": 4,
                        "year": 2004
                      }
                    ]
                  },
                  {
                    "title": "Shows",
                    "type": "show",
                    "hubIdentifier": "show"
                  },
                  {
                    "title": "Actors",
                    "type": "actor",
                    "hubIdentifier": "actor",
                    "Directory": [
                      {"key": "/library/sections/1/all?actor=29008", "tag": "Henry Goodman"}
                    ]
                  }
                ]
              }
            }
        """.trimIndent()

        val items = parseLibrarySearchHubs(fixture)
        assertEquals(2, items.size)

        val movie = items[0]
        assertEquals("26296", movie.ratingKey)
        assertEquals("GoodFellas", movie.title)
        assertEquals("plex://movie/5d7768282ec6b5001f6ba4da", movie.guid)
        assertEquals(MediaAvailability.InLibrary("26296"), movie.availability)
        assertEquals("5d7768282ec6b5001f6ba4da", movie.discoverRatingKey)

        val episode = items[1]
        assertEquals("20064", episode.ratingKey)
        assertEquals("Arrested Development", episode.primaryTitle)
        assertEquals("19934", episode.detailRatingKey)
        assertEquals(MediaAvailability.InLibrary("20064"), episode.availability)
    }

    @Test
    fun parsesLibrarySectionsAndGenresAndGuidIndex() {
        val sectionsFixture = """
            {
              "MediaContainer": {
                "size": 4,
                "Directory": [
                  {"key": "1", "type": "movie", "title": "Movies", "hidden": 0},
                  {"key": "2", "type": "show", "title": "TV Shows", "hidden": 0},
                  {"key": "3", "type": "artist", "title": "Music", "hidden": 0},
                  {"key": "4", "type": "movie", "title": "Hidden Movies", "hidden": 1}
                ]
              }
            }
        """.trimIndent()

        val sections = parseLibrarySections(sectionsFixture)
        assertEquals(3, sections.size)
        assertEquals(listOf("1", "2", "3"), sections.map { it.id })
        assertEquals(listOf("Movies", "TV Shows"), sections.filter { it.isVideoLibrary }.map { it.title })

        val genresFixture = """
            {
              "MediaContainer": {
                "size": 2,
                "Directory": [
                  {"fastKey": "/library/sections/1/all?genre=33", "key": "33", "title": "Action"},
                  {"fastKey": "/library/sections/1/all?genre=18", "key": "18", "title": "Science Fiction"}
                ]
              }
            }
        """.trimIndent()

        val genres = parseLibraryGenres(genresFixture)
        assertEquals(2, genres.size)
        assertEquals("33", genres[0].id)
        assertEquals("Action", genres[0].title)
        assertEquals("18", genres[1].id)
        assertEquals("Science Fiction", genres[1].title)

        val guidFixture = """
            {
              "MediaContainer": {
                "size": 1,
                "Metadata": [
                  {
                    "ratingKey": "9494",
                    "guid": "plex://movie/5d776cac47dd6e001f6ee059",
                    "type": "movie",
                    "title": "Dune",
                    "addedAt": 1755238573
                  }
                ]
              }
            }
        """.trimIndent()

        val index = parseLibraryGuidIndex(guidFixture)
        assertEquals(1, index.size)
        val entry = index["plex://movie/5d776cac47dd6e001f6ee059"]
        assertNotNull(entry)
        assertEquals("9494", entry?.ratingKey)
        assertEquals(1755238573L, entry?.addedAt)
    }

    @Test
    fun absoluteDiscoverImageUrlsAreResizedWithoutServerToken() {
        val plexCardUrl = buildTranscodePhotoUrl(
            serverBaseUrl = "https://192-168-1-50.example.plex.direct:32400",
            imagePath = "https://metadata-static.plex.tv/1/gracenote/poster.jpg",
            accessToken = "super-secret-server-token",
            width = 280,
            height = 420,
        )
        assertEquals(
            "https://images.plex.tv/photo?size=medium-360&scale=1&url=https%3A%2F%2Fmetadata-static.plex.tv%2F1%2Fgracenote%2Fposter.jpg",
            plexCardUrl,
        )
        assertFalse(plexCardUrl!!.contains("super-secret-server-token"))

        assertEquals(
            "https://images.plex.tv/photo?size=large-480&scale=1&url=https%3A%2F%2Fmetadata-static.plex.tv%2F1%2Fgracenote%2Ftile.jpg",
            buildTranscodePhotoUrl("", "https://metadata-static.plex.tv/1/gracenote/tile.jpg", "t", 400, 192),
        )
        assertEquals(
            "https://images.plex.tv/photo?size=large-720&scale=1&url=https%3A%2F%2Fmetadata-static.plex.tv%2F1%2Fgracenote%2Fland.jpg",
            buildTranscodePhotoUrl("", "https://metadata-static.plex.tv/1/gracenote/land.jpg", "t", 560, 316),
        )
        assertEquals(
            "https://images.plex.tv/photo?size=large-1280&scale=1&url=https%3A%2F%2Fmetadata-static.plex.tv%2F1%2Fgracenote%2Fhero.jpg",
            buildTranscodePhotoUrl("", "https://metadata-static.plex.tv/1/gracenote/hero.jpg", "t", 1280, 720),
        )
        assertEquals(
            "https://metadata-static.plex.tv/1/gracenote/uhd.jpg",
            buildTranscodePhotoUrl("", "https://metadata-static.plex.tv/1/gracenote/uhd.jpg", "t", 1920, 1080),
        )

        val tmdbHttpUrl = buildTranscodePhotoUrl(
            serverBaseUrl = "",
            imagePath = "http://image.tmdb.org/t/p/original/poster.jpg",
            accessToken = "super-secret-server-token",
            width = 280,
            height = 420,
        )
        assertEquals("http://image.tmdb.org/t/p/w342/poster.jpg", tmdbHttpUrl)
        assertFalse(tmdbHttpUrl!!.contains("super-secret-server-token"))
        assertEquals(
            "https://image.tmdb.org/t/p/w500/poster.jpg",
            buildTranscodePhotoUrl("", "https://image.tmdb.org/t/p/original/poster.jpg", "t", 480, 720),
        )
        assertEquals(
            "https://image.tmdb.org/t/p/w780/art.jpg",
            buildTranscodePhotoUrl("", "https://image.tmdb.org/t/p/original/art.jpg", "t", 600, 338),
        )
        assertEquals(
            "https://image.tmdb.org/t/p/w1280/art.jpg",
            buildTranscodePhotoUrl("", "https://image.tmdb.org/t/p/original/art.jpg", "t", 1280, 720),
        )
        assertEquals(
            "https://image.tmdb.org/t/p/w500/already-sized.jpg",
            buildTranscodePhotoUrl("", "https://image.tmdb.org/t/p/w500/already-sized.jpg", "t", 280, 420),
        )

        // Unknown hosts and tokenized URLs pass through untouched without adding the server token.
        assertEquals(
            "https://example.invalid/poster.jpg",
            buildTranscodePhotoUrl("https://server.invalid", "https://example.invalid/poster.jpg", "secret", 280, 420),
        )
        assertEquals(
            "https://metadata-static.plex.tv/1/x.jpg?X-Plex-Token=abc",
            buildTranscodePhotoUrl("", "https://metadata-static.plex.tv/1/x.jpg?X-Plex-Token=abc", "secret", 280, 420),
        )

        assertEquals("5eb8f22237ccbe0041723253", extractDiscoverRatingKey("plex://movie/5eb8f22237ccbe0041723253"))
        assertNull(extractDiscoverRatingKey("com.plexapp.agents.imdb://tt1160419"))
    }
}
