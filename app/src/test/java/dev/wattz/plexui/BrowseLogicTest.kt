package dev.wattz.plexui

import dev.wattz.plexui.data.FirstCharacter
import dev.wattz.plexui.data.GenreGroup
import dev.wattz.plexui.data.LibraryPage
import dev.wattz.plexui.data.LibrarySection
import dev.wattz.plexui.data.LibrarySort
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.SavedBrowseState
import dev.wattz.plexui.ui.browse.BrowseBarAction
import dev.wattz.plexui.ui.browse.BrowseBarState
import dev.wattz.plexui.ui.browse.BrowseLetterJump
import dev.wattz.plexui.ui.browse.BrowseView
import dev.wattz.plexui.ui.browse.appendBrowsePage
import dev.wattz.plexui.ui.browse.applyFirstBrowsePage
import dev.wattz.plexui.ui.browse.availableSortOptions
import dev.wattz.plexui.ui.browse.coerceSortForCapabilities
import dev.wattz.plexui.ui.browse.failBrowseLoadMore
import dev.wattz.plexui.ui.browse.formatBrowseCount
import dev.wattz.plexui.ui.browse.formatBrowsePosterDisplay
import dev.wattz.plexui.ui.browse.formatGenresCount
import dev.wattz.plexui.ui.browse.normalizeFirstCharacters
import dev.wattz.plexui.ui.browse.reduceBrowseBar
import dev.wattz.plexui.ui.browse.resolveGenreGroup
import dev.wattz.plexui.ui.browse.resolveLetterJump
import dev.wattz.plexui.ui.browse.sortChipLabel
import dev.wattz.plexui.ui.browse.sortLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowseLogicTest {

    private val sections = listOf(
        LibrarySection(id = "1", title = "Movies", type = "movie"),
        LibrarySection(id = "3", title = "4K Movies", type = "movie"),
        LibrarySection(id = "2", title = "TV Shows", type = "show"),
    )

    private fun movie(
        key: String,
        title: String = "Movie $key",
        year: Int? = 2024,
        viewOffsetMs: Long = 0L,
        durationMs: Long = 7_200_000L,
        viewCount: Int? = null,
    ) = MediaItem(
        ratingKey = key,
        type = "movie",
        title = title,
        showTitle = null,
        summary = "",
        year = year,
        contentRating = null,
        seasonNumber = null,
        episodeNumber = null,
        durationMs = durationMs,
        viewOffsetMs = viewOffsetMs,
        artPath = null,
        landscapePath = null,
        posterPath = "/poster/$key",
        viewCount = viewCount,
    )

    private fun show(
        key: String,
        title: String = "Show $key",
        year: Int? = 2016,
        viewed: Int? = 0,
        total: Int? = 192,
        seasons: Int? = 3,
    ) = MediaItem(
        ratingKey = key,
        type = "show",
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
        posterPath = "/poster/$key",
        viewedLeafCount = viewed,
        leafCount = total,
        childCount = seasons,
    )

    // --- 1. Bar reducer & SavedBrowseState ---

    @Test
    fun openingDefaultIsGenresAndBarSwitchesViewsCleanly() {
        var state = BrowseBarState(sectionId = "1")
        assertEquals(BrowseView.Genres, state.view)
        assertFalse(state.supportsSort)
        assertFalse(state.supportsAz)

        state = reduceBrowseBar(state, BrowseBarAction.SelectView(BrowseView.All))
        assertEquals(BrowseView.All, state.view)
        assertTrue(state.supportsSort)
        assertTrue(state.supportsAz)
        assertFalse(state.effectiveUnwatched)

        state = reduceBrowseBar(state, BrowseBarAction.SelectView(BrowseView.Unwatched))
        assertEquals(BrowseView.Unwatched, state.view)
        assertTrue(state.effectiveUnwatched)
        assertTrue(state.supportsSort)
        assertTrue(state.supportsAz)

        state = reduceBrowseBar(state, BrowseBarAction.SelectView(BrowseView.Collections))
        assertEquals(BrowseView.Collections, state.view)
        assertFalse(state.supportsSort)
        assertFalse(state.supportsAz)
        assertFalse(state.effectiveUnwatched)
    }

    @Test
    fun genreResultsCombineGenreSortAndUnwatchedToggle() {
        var state = BrowseBarState(sectionId = "1", view = BrowseView.Genres)
        state = reduceBrowseBar(state, BrowseBarAction.OpenGenre("action-adventure", "1"))
        assertTrue(state.isInGenreResults)
        assertTrue(state.supportsSort)
        assertTrue(state.supportsAz)
        assertFalse(state.effectiveUnwatched)

        state = reduceBrowseBar(state, BrowseBarAction.ToggleGenreUnwatched)
        assertTrue(state.effectiveUnwatched)

        state = reduceBrowseBar(state, BrowseBarAction.SelectSort(LibrarySort.Added, supportsCriticRating = true))
        assertEquals(LibrarySort.Added, state.sort)
        assertFalse(state.supportsAz)

        val query = state.toLibraryQuery(listOf("10", "11"))
        assertEquals(LibrarySort.Added, query.sort)
        assertTrue(query.unwatched)
        assertEquals(listOf("10", "11"), query.genreIds)

        // Clear filters turns off genre unwatched first, then clears genre on second call.
        state = reduceBrowseBar(state, BrowseBarAction.ClearFilters)
        assertTrue(state.isInGenreResults)
        assertFalse(state.genreUnwatched)

        state = reduceBrowseBar(state, BrowseBarAction.ClearFilters)
        assertFalse(state.isInGenreResults)
        assertEquals(BrowseView.All, state.view)
    }

    @Test
    fun collectionDetailDisablesSortUnwatchedAndAz() {
        var state = BrowseBarState(sectionId = "1", view = BrowseView.Collections, sort = LibrarySort.Title)
        state = reduceBrowseBar(state, BrowseBarAction.OpenCollection("11695", "Remove old movies"))
        assertTrue(state.isInCollectionDetail)
        assertFalse(state.supportsSort)
        assertFalse(state.supportsAz)
        assertFalse(state.effectiveUnwatched)

        // Attempting to change sort inside collection detail is a no-op.
        val unchanged = reduceBrowseBar(state, BrowseBarAction.SelectSort(LibrarySort.Added, true))
        assertEquals(state, unchanged)

        state = reduceBrowseBar(state, BrowseBarAction.ExitCollection)
        assertFalse(state.isInCollectionDetail)
        assertEquals(BrowseView.Collections, state.view)
    }

    @Test
    fun savedBrowseStateRestoresFiltersAtTopAndFallsBackOnUnknownSection() {
        val saved = SavedBrowseState(
            sectionId = "2",
            view = "genres",
            sort = "addedAt:desc",
            unwatched = true,
            genreSlug = "drama",
            offset = 120,
            focusedKey = "999",
        )
        val restored = BrowseBarState.fromSaved(saved, sections)
        assertEquals("2", restored.sectionId)
        assertEquals(LibrarySort.Added, restored.sort)
        assertEquals("drama", restored.genreSlug)
        assertTrue(restored.genreUnwatched)

        val reSaved = restored.toSavedBrowseState()!!
        assertEquals(0, reSaved.offset)
        assertNull(reSaved.focusedKey)

        val missingSection = BrowseBarState.fromSaved(saved.copy(sectionId = "999"), sections)
        assertEquals("1", missingSection.sectionId)
    }

    @Test
    fun resolveGenreGroupMatchesBySlugOrAnyMergedTagId() {
        val groups = listOf(
            GenreGroup("Action & Adventure", "action-adventure", listOf("401", "402")),
            GenreGroup("Drama", "drama", listOf("403")),
        )
        assertEquals("action-adventure", resolveGenreGroup(groups, "action-adventure")?.slug)
        assertEquals("action-adventure", resolveGenreGroup(groups, "402")?.slug)
        assertNull(resolveGenreGroup(groups, "unknown"))
    }

    // --- 2. Page append, dedupe, stop rules & mid-page error ---

    @Test
    fun appendBrowsePageDeduplicatesAndStopsOnShortOrDuplicatePage() {
        val page0 = applyFirstBrowsePage(
            LibraryPage(
                items = listOf(movie("1"), movie("2"), movie("2")),
                totalSize = 5,
                nextOffset = 2,
            ),
        )
        assertEquals(listOf("1", "2"), page0.items.map { it.ratingKey })
        assertEquals(5, page0.totalSize)
        assertEquals(2, page0.nextOffset)

        // Normal next page appends new keys and keeps cursor while below total.
        val page1 = appendBrowsePage(
            page0,
            LibraryPage(items = listOf(movie("2"), movie("3"), movie("4")), totalSize = 5, nextOffset = 4),
        )
        assertEquals(listOf("1", "2", "3", "4"), page1.items.map { it.ratingKey })
        assertEquals(4, page1.nextOffset)

        // Duplicate-only page stops pagination immediately (never loops).
        val dupPage = appendBrowsePage(
            page1,
            LibraryPage(items = listOf(movie("3"), movie("4")), totalSize = 5, nextOffset = 6),
        )
        assertEquals(listOf("1", "2", "3", "4"), dupPage.items.map { it.ratingKey })
        assertNull(dupPage.nextOffset)

        // Short/final page with null nextOffset stops cleanly.
        val finalPage = appendBrowsePage(
            page1,
            LibraryPage(items = listOf(movie("5")), totalSize = 5, nextOffset = null),
        )
        assertEquals(listOf("1", "2", "3", "4", "5"), finalPage.items.map { it.ratingKey })
        assertNull(finalPage.nextOffset)
    }

    @Test
    fun midPageFailureRetainsLoadedItemsAndRecoversOnRetryAppend() {
        val page0 = applyFirstBrowsePage(
            LibraryPage(items = listOf(movie("1"), movie("2")), totalSize = 150, nextOffset = 60),
        )
        val failed = failBrowseLoadMore(page0.copy(loadingMore = true), "Couldn't load more")
        assertEquals(listOf("1", "2"), failed.items.map { it.ratingKey })
        assertEquals(60, failed.nextOffset)
        assertFalse(failed.loadingMore)
        assertEquals("Couldn't load more", failed.loadMoreError)

        // Retry appends page 2 cleanly and clears the error while keeping page 1 intact.
        val recovered = appendBrowsePage(
            failed,
            LibraryPage(items = listOf(movie("3"), movie("4")), totalSize = 150, nextOffset = 120),
        )
        assertEquals(listOf("1", "2", "3", "4"), recovered.items.map { it.ratingKey })
        assertEquals("3", recovered.items[failed.items.size].ratingKey)
        assertNull(recovered.loadMoreError)
        assertEquals(120, recovered.nextOffset)
    }

    // --- 3. A to Z offsets across pages ---

    @Test
    fun letterJumpResolvesInWindowAndAcrossPageBoundary() {
        // Window 0..59: bucket B at offset 23 is already loaded.
        assertEquals(
            BrowseLetterJump.AlreadyLoaded(localIndex = 23),
            resolveLetterJump(windowOffset = 0, loadedCount = 60, bucketOffset = 23),
        )

        // Window 0..59: bucket D at offset 87 crosses page boundary -> fetch directly at 87.
        assertEquals(
            BrowseLetterJump.FetchFrom(fetchOffset = 87, targetLocalIndex = 0),
            resolveLetterJump(windowOffset = 0, loadedCount = 60, bucketOffset = 87),
        )

        // Window 87..146: bucket E at offset 124 is already inside loaded window (local index 37).
        assertEquals(
            BrowseLetterJump.AlreadyLoaded(localIndex = 37),
            resolveLetterJump(windowOffset = 87, loadedCount = 60, bucketOffset = 124),
        )

        // Window 87..146: jumping back to A (offset 2 < pageSize) fetches from 0 and targets local index 2.
        assertEquals(
            BrowseLetterJump.FetchFrom(fetchOffset = 0, targetLocalIndex = 2),
            resolveLetterJump(windowOffset = 87, loadedCount = 60, bucketOffset = 2),
        )
    }

    @Test
    fun normalizeFirstCharactersKeepsHashFirstAndDropsEmptyBuckets() {
        val normalized = normalizeFirstCharacters(
            listOf(
                FirstCharacter("A", 21, 2),
                FirstCharacter("Q", 0, 23),
                FirstCharacter("#", 2, 0),
                FirstCharacter("D", 37, 87),
            ),
        )
        assertEquals(listOf("#", "A", "D"), normalized.map { it.label })
    }

    // --- 4. Capability gating & display formatting ---

    @Test
    fun criticSortIsHiddenAndCoercedWhenLibraryHasNoCriticScores() {
        val movieSorts = availableSortOptions(supportsCriticRating = true).map { it.sort }
        assertTrue(LibrarySort.CriticRating in movieSorts)

        val showSorts = availableSortOptions(supportsCriticRating = false).map { it.sort }
        assertFalse(LibrarySort.CriticRating in showSorts)
        assertEquals(LibrarySort.Title, coerceSortForCapabilities(LibrarySort.CriticRating, false))

        val moviesWithCritic = BrowseBarState(sectionId = "1", view = BrowseView.All, sort = LibrarySort.CriticRating)
        val switchedToShows = reduceBrowseBar(
            moviesWithCritic,
            BrowseBarAction.SelectType("show", sections, supportsCriticRating = false),
        )
        assertEquals("2", switchedToShows.sectionId)
        assertEquals(LibrarySort.Title, switchedToShows.sort)
    }

    @Test
    fun countsAndPosterStatesFollowVocabularyAndHonestTotals() {
        assertNull(formatBrowseCount(null, "movie", unwatched = false))
        assertEquals("487 movies", formatBrowseCount(487, "movie", unwatched = false))
        assertEquals("1 movie", formatBrowseCount(1, "movie", unwatched = false))
        assertEquals(
            "178 unwatched shows · Not started",
            formatBrowseCount(178, "show", unwatched = true),
        )
        assertEquals("Title", sortLabel(LibrarySort.Title))
        assertEquals("Sort: Title", sortChipLabel(LibrarySort.Title))
        assertEquals("Sort: Recently added", sortChipLabel(LibrarySort.Added))
        assertEquals("31 genres", formatGenresCount(31, 32))
        assertEquals("35 genres", formatGenresCount(35, 36))
        assertEquals("32 genres", formatGenresCount(32, 32))

        val inProgressMovie = formatBrowsePosterDisplay(
            movie("3791", "Dune: Part Two", 2024, viewOffsetMs = 180_000L, durationMs = 9_960_000L),
        )
        assertEquals("2024 · 2h 43m left", inProgressMovie.subtitle)
        assertFalse(inProgressMovie.watched)
        assertTrue(inProgressMovie.progressFraction > 0f)

        val watchedMovie = formatBrowsePosterDisplay(movie("9494", "Dune", 2021, viewCount = 1))
        assertEquals("2021 · Watched", watchedMovie.subtitle)
        assertTrue(watchedMovie.watched)

        val partialShow = formatBrowsePosterDisplay(show("19517", "Below Deck Med", 2016, viewed = 3, total = 192, seasons = 9))
        assertEquals("2016 · 3 of 192 watched", partialShow.subtitle)
        assertFalse(partialShow.watched)
        assertTrue(partialShow.progressFraction > 0f)

        val freshShow = formatBrowsePosterDisplay(show("23363", "Avatar", 2005, viewed = 0, total = 61, seasons = 3))
        assertEquals("2005 · 3 seasons", freshShow.subtitle)
        assertFalse(freshShow.watched)
        assertEquals(0f, freshShow.progressFraction, 0.001f)
    }
}
