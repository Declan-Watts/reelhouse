package dev.wattz.plexui

import androidx.compose.ui.unit.dp
import dev.wattz.plexui.data.DiscoverGenre
import dev.wattz.plexui.data.DiscoverGenreShelf
import dev.wattz.plexui.data.DiscoverShelfContents
import dev.wattz.plexui.data.GenreGroup
import dev.wattz.plexui.data.LibrarySection
import dev.wattz.plexui.data.MediaAvailability
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.tmdb.TmdbAvailability
import dev.wattz.plexui.data.tmdb.TmdbCard
import dev.wattz.plexui.data.tmdb.TmdbKind
import dev.wattz.plexui.data.tmdb.TmdbRow
import dev.wattz.plexui.data.tmdb.TmdbTitle
import dev.wattz.plexui.ui.browse.BrowseBarState
import dev.wattz.plexui.ui.browse.BrowseDetailLine
import dev.wattz.plexui.ui.browse.BrowseShelfState
import dev.wattz.plexui.ui.browse.BrowseUiState
import dev.wattz.plexui.ui.browse.GenreSectionData
import dev.wattz.plexui.ui.browse.PendingFocusTarget
import dev.wattz.plexui.ui.browse.arePlexShelvesSettled
import dev.wattz.plexui.ui.browse.browsePosterCellWidth
import dev.wattz.plexui.ui.browse.computeDedupedTmdbRows
import dev.wattz.plexui.ui.browse.precomputeBrowseGenres
import dev.wattz.plexui.ui.browse.quantizedPosterTranscodeSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowsePerfOptimizationTest {

    @Test
    fun browseDetailLineStoresMetaTextOnceOnConstruction() {
        val line = BrowseDetailLine(
            key = "k1",
            title = "Arrival",
            meta = listOf("2016", "1h 56m", "PG-13", "Drama, Sci-Fi"),
            status = "Watched",
        )
        assertEquals("2016   1h 56m   PG-13   Drama, Sci-Fi", line.metaText)
        assertSame(line.metaText, line.metaText)
        assertEquals("", BrowseDetailLine(key = "k2", title = "Empty").metaText)
    }

    @Test
    fun browseUiStateCachesDerivedPropertiesAndUsesPrecomputedGenres() {
        val movies = LibrarySection("1", "Movies", "movie")
        val movies4k = LibrarySection("3", "4K Movies", "movie")
        val shows = LibrarySection("2", "TV Shows", "show")
        val serverGroups = listOf(
            GenreGroup("Comedy", "comedy", listOf("10")),
            GenreGroup("Action", "action", listOf("20")),
        )
        val counts = mapOf("comedy" to 12, "action" to 45)
        val discover = listOf(
            DiscoverGenre("action", "Action"),
            DiscoverGenre("anime", "Anime"),
        )
        val precomputed = precomputeBrowseGenres("1", serverGroups, counts, discover)

        val state = BrowseUiState(
            sections = listOf(movies, movies4k, shows),
            bar = BrowseBarState(sectionId = "1", genreSlug = "action"),
            genresBySection = mapOf("1" to GenreSectionData(serverGroups, serverGroups.size)),
            genreCountsBySection = mapOf("1" to counts),
            discoverGenres = discover,
            tmdbEnabled = true,
            precomputedBrowseGenres = precomputed,
        )

        // Repeated reads return the exact same cached references (zero per-read allocation).
        assertSame(precomputed.data, state.browseGenres)
        assertSame(state.browseGenres, state.browseGenres)
        assertEquals(listOf("action", "comedy", "anime"), state.browseGenres.groups.map { it.slug })
        assertEquals(1, state.discoverOnlyGenreCount)
        assertSame(state.sectionsOfActiveType, state.sectionsOfActiveType)
        assertEquals(listOf("1", "3"), state.sectionsOfActiveType.map { it.id })
        assertSame(state.activeGenreGroup, state.activeGenreGroup)
        assertSame(state.catalogueGenre, state.catalogueGenre)

        // Copying with updated counts invalidates the stale precomputed cache cleanly.
        val updatedCounts = mapOf("comedy" to 99, "action" to 45)
        val copied = state.copy(genreCountsBySection = mapOf("1" to updatedCounts))
        assertNotSame(precomputed.data, copied.browseGenres)
        assertEquals(listOf("comedy", "action", "anime"), copied.browseGenres.groups.map { it.slug })
        assertSame(copied.browseGenres, copied.browseGenres)

        // Copying with showServerGenre = true still clears catalogueGenre immediately.
        assertNull(state.copy(showServerGenre = true).catalogueGenre)
    }

    @Test
    fun computeDedupedTmdbRowsWaitsForPlexShelvesAndDeduplicatesCorrectly() {
        val plexMatrix = mediaItem("p1", "The Matrix", 1999)
        val tmdbMatrix = tmdbCard(603, "The Matrix", 2000)
        val tmdbA = tmdbCard(1, "Alpha", 2022)
        val tmdbB = tmdbCard(2, "Beta", 2023)
        val rawTmdb = mapOf(
            TmdbRow.Popular to listOf(tmdbMatrix, tmdbA),
            TmdbRow.TopRated to listOf(tmdbA, tmdbB),
            TmdbRow.New to listOf(tmdbB),
        )

        // Still loading one Plex shelf -> not settled, returns empty.
        val partialShelves = mapOf(
            DiscoverGenreShelf.Trending to BrowseShelfState.Loaded(DiscoverShelfContents("Trending", listOf(plexMatrix))),
            DiscoverGenreShelf.FanFavorites to BrowseShelfState.Loading,
            DiscoverGenreShelf.MostWatchlisted to BrowseShelfState.Failed,
            DiscoverGenreShelf.NewReleases to BrowseShelfState.Loaded(DiscoverShelfContents("New", emptyList())),
        )
        assertFalse(arePlexShelvesSettled(partialShelves, plexShelves = true))
        assertTrue(computeDedupedTmdbRows(partialShelves, rawTmdb, plexShelves = true).isEmpty())

        // All 4 Plex shelves settled (Loaded or Failed) -> dedupes Plex + cross-row duplicates and drops empty rows.
        val settledShelves = partialShelves + (
            DiscoverGenreShelf.FanFavorites to BrowseShelfState.Loaded(DiscoverShelfContents("Fan favorites", emptyList()))
        )
        assertTrue(arePlexShelvesSettled(settledShelves, plexShelves = true))
        val deduped = computeDedupedTmdbRows(settledShelves, rawTmdb, plexShelves = true)
        assertEquals(listOf(TmdbRow.Popular, TmdbRow.TopRated), deduped.map { it.row })
        assertEquals(listOf(tmdbA), deduped[0].cards)
        assertEquals(listOf(tmdbB), deduped[1].cards)

        // TMDB-only genre (plexShelves = false) settles immediately with empty discoverShelves.
        assertTrue(arePlexShelvesSettled(emptyMap(), plexShelves = false))
        val tmdbOnly = computeDedupedTmdbRows(emptyMap(), rawTmdb, plexShelves = false)
        assertEquals(listOf(TmdbRow.Popular, TmdbRow.TopRated), tmdbOnly.map { it.row })
        assertEquals(listOf(tmdbMatrix, tmdbA), tmdbOnly[0].cards)
        assertEquals(listOf(tmdbB), tmdbOnly[1].cards)
    }

    @Test
    fun quantizedPosterTranscodeSizeBucketsToCleanTwoToThreeMultiples() {
        assertEquals(180 to 270, quantizedPosterTranscodeSize(0))
        assertEquals(180 to 270, quantizedPosterTranscodeSize(141))
        assertEquals(180 to 270, quantizedPosterTranscodeSize(180))
        // Both rail (212px) and no-rail (226px) 1080p Browse cards share the exact same 240x360 bucket.
        assertEquals(240 to 360, quantizedPosterTranscodeSize(212))
        assertEquals(240 to 360, quantizedPosterTranscodeSize(226))
        // Discover shelf (150dp @ 2x = 300px) maps cleanly to 300x450.
        assertEquals(300 to 450, quantizedPosterTranscodeSize(300))
        // 4K displays clamp cleanly at 360x540.
        assertEquals(360 to 540, quantizedPosterTranscodeSize(450))
        for (px in listOf(100, 150, 212, 226, 288, 300, 420)) {
            val (w, h) = quantizedPosterTranscodeSize(px)
            assertEquals(w * 3 / 2, h)
        }
    }

    @Test
    fun browsePosterCellWidthAccountsForRailAndClampsBounds() {
        val noRail = browsePosterCellWidth(960.dp, showRail = false)
        val withRail = browsePosterCellWidth(960.dp, showRail = true)
        assertEquals(792f / 7f, noRail.value, 0.01f)
        assertEquals(744f / 7f, withRail.value, 0.01f)
        assertTrue(withRail < noRail)
        assertEquals(96f, browsePosterCellWidth(400.dp, showRail = true).value, 0.01f)
        assertEquals(144f, browsePosterCellWidth(1600.dp, showRail = false).value, 0.01f)
    }

    @Test
    fun pendingFocusTargetReportsEmptyOnlyWhenBothFieldsAreNull() {
        assertTrue(PendingFocusTarget().isEmpty)
        assertFalse(PendingFocusTarget(key = "genre:action").isEmpty)
        assertFalse(PendingFocusTarget(index = 0).isEmpty)
        assertFalse(PendingFocusTarget(key = "k1", index = 3).isEmpty)
    }

    private fun mediaItem(key: String, title: String, year: Int) = MediaItem(
        ratingKey = key,
        type = "movie",
        title = title,
        showTitle = null,
        summary = "",
        year = year,
        contentRating = null,
        seasonNumber = null,
        episodeNumber = null,
        durationMs = 0L,
        viewOffsetMs = 0L,
        artPath = null,
        landscapePath = null,
        posterPath = null,
        availability = MediaAvailability.NotInLibrary,
    )

    private fun tmdbCard(id: Long, title: String, year: Int) = TmdbCard(
        title = TmdbTitle(id = id, kind = TmdbKind.Movie, title = title, year = year, posterPath = "/$id.jpg"),
        availability = TmdbAvailability.Unknown,
    )
}
