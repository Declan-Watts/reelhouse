package dev.wattz.plexui

import dev.wattz.plexui.data.CardStyle
import dev.wattz.plexui.data.MediaAvailability
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.MediaRow
import dev.wattz.plexui.data.PlexServerApi
import dev.wattz.plexui.data.WatchedTitle
import dev.wattz.plexui.data.dedupeAcrossRows
import dev.wattz.plexui.data.genreAffinity
import dev.wattz.plexui.data.genreRowCandidates
import dev.wattz.plexui.data.homeWatchlist
import dev.wattz.plexui.data.mergeWatchHistory
import dev.wattz.plexui.data.parseWatchHistory
import dev.wattz.plexui.data.roundRobin
import dev.wattz.plexui.data.topPickCandidates
import dev.wattz.plexui.data.watchedKeys
import dev.wattz.plexui.ui.home.HomeGenre
import dev.wattz.plexui.ui.home.HomeGenreRow
import dev.wattz.plexui.ui.home.HomeRow
import dev.wattz.plexui.ui.home.ROW_BECAUSE_YOU_WATCHED
import dev.wattz.plexui.ui.home.ROW_EXPLORE_GENRES
import dev.wattz.plexui.ui.home.ROW_TOP_PICKS
import dev.wattz.plexui.ui.home.ROW_WATCHLIST
import dev.wattz.plexui.ui.home.assembleHomeRows
import dev.wattz.plexui.ui.home.orderHomeGenres
import dev.wattz.plexui.ui.kit.Vocabulary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Round 7 Home logic. Cases mirror web/src (see plex-ui-briefs/r1/progress/R7-shared-logic.md). */
class R7HomeRecommendationsTest {
    private val now = 1_800_000_000L
    private val day = 86_400L

    // Genre affinity

    @Test
    fun noHistoryGivesNoGenres() {
        assertEquals(emptyList<Any>(), genreAffinity(emptyList(), now))
    }

    @Test
    fun oneRecentTitleIsNotEnough() {
        assertEquals(emptyList<Any>(), genreAffinity(listOf(watched("m1", listOf("Action"), now - day)), now))
    }

    @Test
    fun twoOldTitlesQualify() {
        val top = genreAffinity(
            listOf(watched("m1", listOf("Action"), now - 60 * day), watched("m2", listOf("Action"), now - 61 * day)),
            now,
        )
        assertEquals(listOf("Action" to 2), top.map { it.label to it.score })
    }

    @Test
    fun showCountsOnceAcrossContinueWatchingAndHistory() {
        val episode = item("e1", type = "episode").copy(grandparentRatingKey = "s1", grandparentGuid = "plex://show/s1")
        val merged = mergeWatchHistory(
            listOf(episode),
            listOf(
                watched("s1", listOf("Reality"), now - 2 * day, type = "show"),
                watched("s2", listOf("Reality"), now - 40 * day, type = "show"),
            ),
        )
        assertEquals(listOf("s1", "s2"), merged.map { it.key })
        val top = genreAffinity(merged, now).single()
        assertEquals(3, top.score)
        assertEquals(2, top.titles)
        assertEquals(setOf("show"), top.types)
    }

    @Test
    fun thirtyDayBonusIncludesTheBoundary() {
        val top = genreAffinity(
            listOf(watched("m1", listOf("Drama"), now - 30 * day), watched("m2", listOf("Drama"), now - 31 * day)),
            now,
        )
        assertEquals(3, top.single().score)
    }

    @Test
    fun tiesGoToTheMostRecentWatch() {
        val top = genreAffinity(
            listOf(
                watched("a1", listOf("Action"), now - 50 * day),
                watched("a2", listOf("Action"), now - 70 * day),
                watched("c1", listOf("Comedy"), now - 40 * day),
                watched("c2", listOf("Comedy"), now - 80 * day),
            ),
            now,
        )
        assertEquals(listOf("Comedy", "Action"), top.map { it.label })
    }

    @Test
    fun keepsTheTopThreeGenres() {
        val titles = listOf("Action", "Comedy", "Drama", "Horror").flatMapIndexed { i, genre ->
            List(i + 2) { n -> watched("$genre$n", listOf(genre), now - 60 * day) }
        }
        assertEquals(listOf("Horror", "Drama", "Comedy"), genreAffinity(titles, now).map { it.label })
    }

    @Test
    fun normalisesGenreNamesLikeBrowse() {
        val top = genreAffinity(
            listOf(
                watched("m1", listOf("Sci-Fi"), now - 60 * day),
                watched("m2", listOf("Science Fiction"), now - 60 * day),
            ),
            now,
        ).single()
        assertEquals("science-fiction", top.slug)
        assertEquals(2, top.titles)
    }

    // Picks, exclusions and dedupe

    @Test
    fun topPicksInterleaveSeedsThenGenreRowAndDropWatched() {
        val watchedSet = watchedKeys(listOf(watched("w", emptyList(), now)))
        val picks = topPickCandidates(
            seedRelated = listOf(listOf(item("a1"), item("a2")), listOf(item("b1"), item("w")), listOf(item("c1"))),
            firstGenreRow = listOf(item("g1"), item("a1")),
            watched = watchedSet,
        )
        assertEquals(listOf("a1", "b1", "c1", "a2", "g1"), picks.map { it.ratingKey })
        assertEquals(listOf(1, 3, 2, 4), roundRobin(listOf(listOf(1, 2), listOf(3, 4))))
    }

    @Test
    fun laterRowsSkipTitlesShownAboveAndFillFromTheirOwnList() {
        val rows = dedupeAcrossRows(
            listOf(
                listOf(item("a"), item("b")),
                listOf(item("b"), item("c"), item("d")),
                listOf(item("a"), item("c"), item("e"), item("f")),
            ),
            limit = 2,
        )
        assertEquals(listOf(listOf("a", "b"), listOf("c", "d"), listOf("e", "f")), rows.map { r -> r.map { it.ratingKey } })
    }

    @Test
    fun genreRowKeepsWatchedTypesAndDropsWatchedTitles() {
        val watchedSet = setOf("plex://movie/seen")
        val rows = genreRowCandidates(
            discover = listOf(item("d1"), item("show1", type = "show"), item("seen")),
            server = listOf(item("d1"), item("s1")),
            types = setOf("movie"),
            watched = watchedSet,
        )
        assertEquals(listOf("d1", "s1"), rows.map { it.ratingKey })
    }

    @Test
    fun watchlistPutsServerTitlesFirstNewestFirst() {
        val old = item("old", libraryAddedAt = 10L)
        val fresh = item("fresh", libraryAddedAt = 20L)
        val missing = item("missing", inLibrary = false)
        assertEquals(listOf("fresh", "old", "missing"), homeWatchlist(listOf(missing, old, fresh)).map { it.ratingKey })
        assertEquals(30, homeWatchlist(List(40) { item("x$it") }).size)
    }

    @Test
    fun parsesWatchHistoryWithLastViewedAtAndGenres() {
        val body = """{"MediaContainer":{"Metadata":[
            {"ratingKey":"7","type":"movie","title":"Dune","guid":"plex://movie/d","lastViewedAt":1796699611,"Genre":[{"tag":"Action"}]},
            {"ratingKey":"9","type":"show","title":"Below Deck","guid":"plex://show/b","Genre":[{"tag":"Reality"}]}
        ]}}"""
        val parsed = parseWatchHistory(body)
        assertEquals(listOf("7" to 1_796_699_611L, "9" to 0L), parsed.map { it.key to it.lastViewedAt })
        assertEquals(listOf("Action"), parsed[0].genres)
        assertEquals("plex://show/b", parsed[1].guid)
    }

    // Row order

    @Test
    fun assemblesRoundSevenRowOrder() {
        val rows = assembleHomeRows(
            libraryRows = listOf(
                MediaRow(PlexServerApi.ROW_RECENTLY_ADDED, "Recently Added", CardStyle.POSTER_2_3, listOf(item("ra"))),
                MediaRow(PlexServerApi.ROW_CONTINUE_WATCHING, "Continue Watching", CardStyle.LANDSCAPE_16_9, listOf(item("cw"))),
            ),
            watchlist = listOf(item("wl")),
            discoverRows = listOf(
                MediaRow("home.top_watchlisted", "Most watchlisted", CardStyle.POSTER_2_3, listOf(item("mw"))),
                MediaRow("home.trending-plex", "Trending on Plex", CardStyle.POSTER_2_3, listOf(item("tr"))),
            ),
            becauseYouWatchedTitle = "Dune",
            relatedItems = listOf(item("p1"), item("r1")),
            genres = listOf(HomeGenre("1", "5", "Comedy"), HomeGenre("1", "6", "Action")),
            topPickSeeds = listOf(List(20) { item("p$it") }),
            genreRows = listOf(
                HomeGenreRow("action", "Action", listOf(item("g1"), item("r1"))),
                HomeGenreRow("drama", "Drama", emptyList()),
            ),
            topGenreSlugs = listOf("action"),
        )
        assertEquals(
            listOf(
                PlexServerApi.ROW_CONTINUE_WATCHING, ROW_WATCHLIST, ROW_TOP_PICKS, "home.trending-plex",
                ROW_BECAUSE_YOU_WATCHED, "genre_for_you_action", "home.top_watchlisted",
                PlexServerApi.ROW_RECENTLY_ADDED, ROW_EXPLORE_GENRES,
            ),
            rows.map { it.id },
        )
        val titles = rows.map { it.title }
        assertTrue(Vocabulary.HOME_YOUR_WATCHLIST in titles)
        assertTrue(Vocabulary.HOME_TOP_PICKS in titles)
        assertTrue(Vocabulary.HOME_TRENDING_NOW in titles)
        assertTrue("Action for you" in titles)
        fun keys(id: String) = (rows.first { it.id == id } as HomeRow.Media).row.items.map { it.ratingKey }
        assertEquals(List(20) { "p$it" }, keys(ROW_TOP_PICKS))
        assertEquals(listOf("r1"), keys(ROW_BECAUSE_YOU_WATCHED))
        assertEquals(listOf("g1"), keys("genre_for_you_action"))
        assertEquals(listOf("Action", "Comedy"), (rows.last() as HomeRow.Genres).genres.map { it.title })
    }

    @Test
    fun ordersExploreGenresByTopSlugs() {
        val genres = listOf(HomeGenre("1", "1", "Comedy"), HomeGenre("1", "2", "Sci-Fi"), HomeGenre("1", "3", "Drama"))
        assertEquals(
            listOf("Sci-Fi", "Drama", "Comedy"),
            orderHomeGenres(genres, listOf("science-fiction", "drama")).map { it.title },
        )
        assertEquals(genres, orderHomeGenres(genres, emptyList()))
    }

    private fun watched(key: String, genres: List<String>, lastViewedAt: Long, type: String = "movie") =
        WatchedTitle(key, type, "plex://$type/$key", genres, lastViewedAt, item(key, type = type))

    private fun item(
        key: String,
        type: String = "movie",
        inLibrary: Boolean = true,
        libraryAddedAt: Long? = null,
    ) = MediaItem(
        ratingKey = key,
        type = type,
        title = key,
        showTitle = null,
        summary = "",
        year = 2024,
        contentRating = null,
        seasonNumber = null,
        episodeNumber = null,
        durationMs = 0L,
        viewOffsetMs = 0L,
        artPath = null,
        landscapePath = null,
        posterPath = null,
        guid = "plex://$type/$key",
        availability = if (inLibrary) MediaAvailability.InLibrary(key) else MediaAvailability.NotInLibrary,
        libraryAddedAt = libraryAddedAt,
    )
}
