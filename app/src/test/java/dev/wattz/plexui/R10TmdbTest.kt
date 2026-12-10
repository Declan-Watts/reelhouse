package dev.wattz.plexui

import dev.wattz.plexui.data.DiscoverGenre
import dev.wattz.plexui.data.GenreGroup
import dev.wattz.plexui.data.LibrarySection
import dev.wattz.plexui.data.MediaAvailability
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.tmdb.SectionTmdbIndex
import dev.wattz.plexui.data.tmdb.TMDB_MAX_PAGES
import dev.wattz.plexui.data.tmdb.TmdbAvailability
import dev.wattz.plexui.data.tmdb.TmdbCard
import dev.wattz.plexui.data.tmdb.TmdbFilter
import dev.wattz.plexui.data.tmdb.TmdbGenreMap
import dev.wattz.plexui.data.tmdb.TmdbKind
import dev.wattz.plexui.data.tmdb.TmdbRow
import dev.wattz.plexui.data.tmdb.TmdbSort
import dev.wattz.plexui.data.tmdb.TmdbTitle
import dev.wattz.plexui.data.tmdb.appendTmdbTitles
import dev.wattz.plexui.data.tmdb.bestTmdbMatch
import dev.wattz.plexui.data.tmdb.dedupeTmdbRows
import dev.wattz.plexui.data.tmdb.libraryItem
import dev.wattz.plexui.data.tmdb.mergeTmdbLibrary
import dev.wattz.plexui.data.tmdb.parseSectionTmdbIndex
import dev.wattz.plexui.data.tmdb.parseTmdbPage
import dev.wattz.plexui.data.tmdb.tmdbDiscoverQuery
import dev.wattz.plexui.data.tmdb.tmdbNextPage
import dev.wattz.plexui.ui.browse.BrowseBarState
import dev.wattz.plexui.ui.browse.BrowseUiState
import dev.wattz.plexui.ui.browse.GenreSectionData
import dev.wattz.plexui.ui.browse.genrePageIndexFor
import dev.wattz.plexui.ui.kit.Vocabulary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class R10TmdbTest {
    private val today = LocalDate.of(2026, 12, 8)

    @Test
    fun genreMapUsesRealGenresAndKeywordsPerKind() {
        assertEquals(TmdbFilter(keywords = "5565"), TmdbGenreMap.filter("biography", TmdbKind.Movie))
        assertEquals(TmdbFilter(keywords = "5565"), TmdbGenreMap.filter("biography", TmdbKind.Tv))
        assertEquals(TmdbFilter(genres = "28"), TmdbGenreMap.filter("action", TmdbKind.Movie))
        assertEquals(TmdbFilter(genres = "10759"), TmdbGenreMap.filter("action", TmdbKind.Tv))
        assertEquals(TmdbFilter(genres = "10752"), TmdbGenreMap.filter("war", TmdbKind.Movie))
        assertEquals(TmdbFilter(genres = "10768"), TmdbGenreMap.filter("war", TmdbKind.Tv))
        assertEquals(TmdbFilter(genres = "36"), TmdbGenreMap.filter("history", TmdbKind.Movie))
        assertEquals(TmdbFilter(keywords = "282633|192772|15060"), TmdbGenreMap.filter("history", TmdbKind.Tv))
        assertEquals(TmdbFilter(keywords = "316362|12565"), TmdbGenreMap.filter("thriller", TmdbKind.Tv))
        assertEquals(TmdbFilter(keywords = "10637|1918"), TmdbGenreMap.filter("food", TmdbKind.Movie))
        assertEquals(TmdbFilter(genres = "99"), TmdbGenreMap.filter("documentary", TmdbKind.Tv))
        assertEquals(TmdbFilter(keywords = "6075|333328"), TmdbGenreMap.filter("sport", TmdbKind.Movie))
        assertEquals(TmdbFilter(keywords = "4344"), TmdbGenreMap.filter("musical", TmdbKind.Movie))
        assertEquals(TmdbFilter(keywords = "779"), TmdbGenreMap.filter("martial-arts", TmdbKind.Movie))
        assertEquals(TmdbFilter(keywords = "9715"), TmdbGenreMap.filter("superhero", TmdbKind.Tv))
        assertEquals(TmdbFilter(genres = "10765"), TmdbGenreMap.filter("science-fiction", TmdbKind.Tv))
        assertEquals(TmdbFilter(genres = "10402"), TmdbGenreMap.filter("Music", TmdbKind.Movie))
        assertNull(TmdbGenreMap.filter("tv-movie", TmdbKind.Tv))
        assertNull(TmdbGenreMap.filter("not-a-genre", TmdbKind.Movie))
    }

    @Test
    fun genreMapKeysAreBrowseSlugsAndEveryFilterHasOneValue() {
        TmdbGenreMap.table.forEach { (slug, filters) ->
            assertTrue(slug, slug.matches(Regex("[a-z0-9]+(-[a-z0-9]+)*")))
            listOfNotNull(filters.first, filters.second).forEach { f ->
                assertTrue(slug, (f.genres == null) != (f.keywords == null))
                assertTrue(slug, (f.genres ?: f.keywords)!!.matches(Regex("\\d+(\\|\\d+)*")))
            }
            assertTrue(slug, filters.first != null || filters.second != null)
        }
    }

    @Test
    fun rowRulesMatchTheBrief() {
        val movie = TmdbFilter(genres = "36")
        assertEquals(
            listOf(
                "include_adult" to "false", "language" to "en-US", "page" to "1",
                "with_genres" to "36", "sort_by" to "popularity.desc",
            ),
            tmdbDiscoverQuery(TmdbKind.Movie, movie, TmdbSort.Popular, 1, today),
        )
        val top = tmdbDiscoverQuery(TmdbKind.Movie, movie, TmdbSort.TopRated, 2, today).toMap()
        assertEquals("vote_average.desc", top["sort_by"])
        assertEquals("300", top["vote_count.gte"])
        assertEquals("2", top["page"])
        val topTv = tmdbDiscoverQuery(TmdbKind.Tv, TmdbFilter(keywords = "5565"), TmdbSort.TopRated, 1, today).toMap()
        assertEquals("150", topTv["vote_count.gte"])
        assertEquals("5565", topTv["with_keywords"])
        assertNull(topTv["with_genres"])
        val newMovie = tmdbDiscoverQuery(TmdbKind.Movie, movie, TmdbSort.Newest, 1, today).toMap()
        assertEquals("primary_release_date.desc", newMovie["sort_by"])
        assertEquals("2026-12-08", newMovie["primary_release_date.lte"])
        assertEquals("20", newMovie["vote_count.gte"])
        val newTv = tmdbDiscoverQuery(TmdbKind.Tv, movie, TmdbSort.Newest, 1, today).toMap()
        assertEquals("first_air_date.desc", newTv["sort_by"])
        assertEquals("2026-12-08", newTv["first_air_date.lte"])
        assertEquals("title.asc", tmdbDiscoverQuery(TmdbKind.Movie, movie, TmdbSort.AToZ, 1, today).toMap()["sort_by"])
        assertEquals("name.asc", tmdbDiscoverQuery(TmdbKind.Tv, movie, TmdbSort.AToZ, 1, today).toMap()["sort_by"])
        assertEquals("25", tmdbDiscoverQuery(TmdbKind.Tv, movie, TmdbSort.AToZ, 400, today).toMap()["page"])
        assertEquals(listOf(TmdbSort.Popular, TmdbSort.TopRated, TmdbSort.Newest), TmdbRow.entries.map { it.sort })
    }

    @Test
    fun parsesPagesAndDropsBlankCards() {
        val body = """
            {"page":3,"total_pages":812,"results":[
              {"id":603,"title":"The Matrix","release_date":"1999-03-30","poster_path":"/m.jpg"},
              {"id":1399,"name":"Game of Thrones","first_air_date":"2011-04-17","poster_path":"/g.jpg"},
              {"id":7,"title":"No poster","release_date":"2001-01-01","poster_path":null},
              {"id":8,"title":"  ","poster_path":"/x.jpg"},
              {"id":9,"title":"No date","release_date":"","poster_path":"/d.jpg"}
            ]}
        """.trimIndent()
        val page = parseTmdbPage(body, TmdbKind.Movie)
        assertEquals(3, page.page)
        assertEquals(TMDB_MAX_PAGES, page.totalPages)
        assertEquals(listOf(603L, 1399L, 9L), page.titles.map { it.id })
        assertEquals(1999, page.titles[0].year)
        assertEquals("Game of Thrones", page.titles[1].title)
        assertNull(page.titles[2].year)
        assertEquals("https://image.tmdb.org/t/p/w342/m.jpg", page.titles[0].posterUrl)
    }

    @Test
    fun pagingStopsAtTotalPagesAndTheCap() {
        assertEquals(2, tmdbNextPage(1, 3))
        assertNull(tmdbNextPage(3, 3))
        assertNull(tmdbNextPage(25, 500))
        assertNull(tmdbNextPage(1, 0))
        val a = title(1)
        val b = title(2)
        assertEquals(listOf(a, b), appendTmdbTitles(listOf(a), listOf(a, b)))
    }

    @Test
    fun libraryIndexMatchesByTmdbGuidAndOnlyClaimsMissingWhenComplete() {
        val body = """
            {"MediaContainer":{"size":3,"totalSize":3,"offset":0,"Metadata":[
              {"ratingKey":"10","Guid":[{"id":"imdb://tt0133093"},{"id":"tmdb://603"}]},
              {"ratingKey":"11","Guid":[{"id":"tvdb://1"}]},
              {"ratingKey":"12"}
            ]}}
        """.trimIndent()
        val section = parseSectionTmdbIndex(body.byteInputStream())
        assertEquals(mapOf(603L to "10"), section.entries)
        assertTrue(section.complete)

        val partial = parseSectionTmdbIndex(
            """{"MediaContainer":{"size":1,"totalSize":5,"Metadata":[{"ratingKey":"20","Guid":[{"id":"tmdb://1399"}]}]}}"""
                .byteInputStream(),
        )
        assertFalse(partial.complete)

        val library = mergeTmdbLibrary(listOf(TmdbKind.Movie to section, TmdbKind.Tv to partial))
        assertEquals(TmdbAvailability.OnServer("10"), library.availability(title(603)))
        assertEquals(TmdbAvailability.NotOnServer, library.availability(title(604)))
        assertEquals(TmdbAvailability.OnServer("20"), library.availability(title(1399, TmdbKind.Tv)))
        assertEquals(TmdbAvailability.Unknown, library.availability(title(1400, TmdbKind.Tv)))

        val failed = mergeTmdbLibrary(listOf(TmdbKind.Movie to null, TmdbKind.Movie to SectionTmdbIndex(emptyMap(), true)))
        assertEquals(TmdbAvailability.Unknown, failed.availability(title(1)))
    }

    @Test
    fun onServerCardsOpenTheServerTitle() {
        val item = TmdbCard(title(603), TmdbAvailability.OnServer("10")).libraryItem()!!
        assertEquals("10", item.ratingKey)
        assertTrue(item.isInLibrary)
        assertNull(TmdbCard(title(603), TmdbAvailability.NotOnServer).libraryItem())
    }

    @Test
    fun matchPrefersServerCopyThenSameKindTitleAndYear() {
        val t = TmdbTitle(603, TmdbKind.Movie, "The Matrix", 1999, "/m.jpg")
        val discover = media("d1", "The Matrix", 1999, "movie", MediaAvailability.NotInLibrary)
        val server = media("s1", "The Matrix", 2000, "movie", MediaAvailability.InLibrary("s1"))
        val show = media("x", "The Matrix", 1999, "show", MediaAvailability.NotInLibrary)
        val wrongYear = media("y", "The Matrix", 2003, "movie", MediaAvailability.InLibrary("y"))
        assertEquals("s1", bestTmdbMatch(t, listOf(show, discover, server, wrongYear))?.ratingKey)
        assertEquals("d1", bestTmdbMatch(t, listOf(show, discover))?.ratingKey)
        assertNull(bestTmdbMatch(t, listOf(show, wrongYear)))
    }

    @Test
    fun genrePageDropsTitlesAlreadyShownHigherUp() {
        val plex = listOf(media("p", "The Matrix", 1999, "movie", MediaAvailability.NotInLibrary))
        val matrix = TmdbCard(TmdbTitle(603, TmdbKind.Movie, "The Matrix", 2000, "/m.jpg"), TmdbAvailability.Unknown)
        val a = TmdbCard(title(1), TmdbAvailability.Unknown)
        val b = TmdbCard(title(2), TmdbAvailability.Unknown)
        val rows = dedupeTmdbRows(plex, listOf(TmdbRow.Popular to listOf(matrix, a), TmdbRow.TopRated to listOf(a, b)))
        assertEquals(listOf(listOf(a), listOf(b)), rows.map { it.second })
    }

    @Test
    fun pendingFocusFindsItsPageItem() {
        val keys = listOf("trending", "tmdb-popular", "tmdb-attribution", "browse-on-server")
        assertEquals(1, genrePageIndexFor("tmdb-popular:movie:603", keys))
        assertEquals(1, genrePageIndexFor("tmdb-popular:see-all", keys))
        assertEquals(3, genrePageIndexFor("browse-on-server", keys))
        assertEquals(0, genrePageIndexFor("trending:retry", keys))
        assertEquals(-1, genrePageIndexFor("tmdb-new:movie:1", keys))
        assertEquals(-1, genrePageIndexFor(null, keys))
    }

    @Test
    fun genresPlexDiscoverLacksGetATmdbOnlyPageWhenTmdbIsOn() {
        val movies = LibrarySection("1", "Movies", "movie")
        val base = BrowseUiState(
            sections = listOf(movies),
            bar = BrowseBarState(sectionId = "1", genreSlug = "biography"),
            genresBySection = mapOf("1" to GenreSectionData(listOf(GenreGroup("Biography", "biography", listOf("9929"))), 1)),
            discoverGenres = listOf(DiscoverGenre("action", "Action")),
            tmdbEnabled = true,
        )
        val page = base.catalogueGenre!!
        assertFalse(page.plexShelves)
        assertEquals("Biography", page.title)
        assertEquals("biography", page.group.slug)
        assertNull(base.copy(tmdbEnabled = false).catalogueGenre)
        assertNull(base.copy(discoverGenres = null).catalogueGenre)
        assertNull(base.copy(tmdbEmptySlugs = setOf("biography")).catalogueGenre)
        assertNull(base.copy(showServerGenre = true).catalogueGenre)
        val action = base.copy(
            bar = base.bar.copy(genreSlug = "action"),
            genresBySection = mapOf("1" to GenreSectionData(listOf(GenreGroup("Action", "action", listOf("1"))), 1)),
        ).catalogueGenre!!
        assertTrue(action.plexShelves)
    }

    @Test
    fun vocabularyCopy() {
        assertEquals("Popular in Biography", Vocabulary.tmdbRowTitle(TmdbRow.Popular, "Biography"))
        assertEquals("Top rated Biography", Vocabulary.tmdbRowTitle(TmdbRow.TopRated, "Biography"))
        assertEquals("New Biography", Vocabulary.tmdbRowTitle(TmdbRow.New, "Biography"))
        assertEquals(
            listOf("Popular", "Top rated", "Newest", "A to Z"),
            TmdbSort.entries.map(Vocabulary::tmdbSortLabel),
        )
        assertEquals(
            "This product uses the TMDB API but is not endorsed or certified by TMDB.",
            Vocabulary.TMDB_ATTRIBUTION,
        )
        assertEquals("See all", Vocabulary.SEE_ALL)
    }

    private fun title(id: Long, kind: TmdbKind = TmdbKind.Movie) = TmdbTitle(id, kind, "Title $id", 2000, "/$id.jpg")

    private fun media(key: String, title: String, year: Int, type: String, availability: MediaAvailability) = MediaItem(
        ratingKey = key, type = type, title = title, showTitle = null, summary = "", year = year,
        contentRating = null, seasonNumber = null, episodeNumber = null, durationMs = 0, viewOffsetMs = 0,
        artPath = null, landscapePath = null, posterPath = null, availability = availability,
    )
}
