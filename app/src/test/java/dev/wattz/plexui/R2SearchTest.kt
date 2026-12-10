package dev.wattz.plexui

import dev.wattz.plexui.data.MediaAvailability
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.ui.search.BestActionKind
import dev.wattz.plexui.ui.search.SEARCH_KEY_COLUMNS
import dev.wattz.plexui.ui.search.SEARCH_KEY_ROWS
import dev.wattz.plexui.ui.search.SEARCH_QUERY_MAX
import dev.wattz.plexui.ui.search.SearchKeyKind
import dev.wattz.plexui.ui.search.applySearchKey
import dev.wattz.plexui.ui.search.bestMatchAction
import dev.wattz.plexui.ui.search.didYouMean
import dev.wattz.plexui.ui.search.isLastSearchKeyColumn
import dev.wattz.plexui.ui.search.layoutSearchResults
import dev.wattz.plexui.ui.search.searchResultsDimmed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** R2 SEARCH (S1 keyboard beside results, S2 best match first): pure rules. */
class R2SearchTest {

    @Test
    fun letterGridIsSixColumnsWithWideActionRow() {
        SEARCH_KEY_ROWS.forEach { row -> assertEquals(SEARCH_KEY_COLUMNS, row.sumOf { it.span }) }
        assertEquals("abcdef", SEARCH_KEY_ROWS.first().joinToString("") { it.id })
        assertEquals(listOf(SearchKeyKind.Space, SearchKeyKind.Delete, SearchKeyKind.Clear), SEARCH_KEY_ROWS.last().map { it.kind })
        val f = SEARCH_KEY_ROWS.first().last()
        val a = SEARCH_KEY_ROWS.first().first()
        assertTrue(isLastSearchKeyColumn(f))
        assertFalse(isLastSearchKeyColumn(a))
        assertTrue(isLastSearchKeyColumn(SEARCH_KEY_ROWS.last().last()))
    }

    @Test
    fun keysEditTheQuery() {
        val keys = SEARCH_KEY_ROWS.flatten().associateBy { it.id }
        assertEquals("dun", applySearchKey("du", keys.getValue("n")))
        assertEquals("du", applySearchKey("dun", keys.getValue("delete")))
        assertEquals("", applySearchKey("", keys.getValue("delete")))
        assertEquals("", applySearchKey("dune", keys.getValue("clear")))
        // Space never leads or doubles.
        assertEquals("", applySearchKey("", keys.getValue("space")))
        assertEquals("top ", applySearchKey("top", keys.getValue("space")))
        assertEquals("top ", applySearchKey("top ", keys.getValue("space")))
        val full = "x".repeat(SEARCH_QUERY_MAX)
        assertEquals(full, applySearchKey(full, keys.getValue("a")))
    }

    @Test
    fun bestMatchPrefersInProgressThenExactOnYourServer() {
        val dune = item("1", "Dune")
        val partTwo = item("2", "Dune: Part Two", offset = 300_000L)
        val catalogDune = item("9", "Dune", availability = MediaAvailability.NotInLibrary)

        val withProgress = layoutSearchResults("dune", listOf(dune, partTwo), listOf(catalogDune))
        assertEquals("2", withProgress.best?.ratingKey)
        assertEquals(listOf("1"), withProgress.server.map { it.ratingKey })
        assertEquals(listOf("9"), withProgress.catalog.map { it.ratingKey })

        val exact = layoutSearchResults("dune", listOf(item("3", "Dune Drifter"), dune), emptyList())
        assertEquals("1", exact.best?.ratingKey)

        val catalogOnly = layoutSearchResults("dune", emptyList(), listOf(item("8", "Dune Messiah", availability = MediaAvailability.NotInLibrary), catalogDune))
        assertEquals("9", catalogOnly.best?.ratingKey)
        assertEquals(listOf("8"), catalogOnly.catalog.map { it.ratingKey })

        assertNull(layoutSearchResults("x", emptyList(), emptyList()).best)
    }

    @Test
    fun bestMatchActionResumesPlaysOrOpens() {
        val resume = bestMatchAction(item("2", "Dune: Part Two", offset = 300_000L))
        assertEquals(BestActionKind.Resume, resume.kind)
        assertEquals("2", resume.playKey)
        assertTrue(resume.sublabel!!.endsWith("left"))

        val play = bestMatchAction(item("1", "Dune"))
        assertEquals(BestActionKind.Play, play.kind)
        assertEquals("2h 46m", play.sublabel)

        assertEquals(BestActionKind.Episodes, bestMatchAction(item("5", "Severance", type = "show")).kind)
        val catalog = bestMatchAction(item("9", "Dune", availability = MediaAvailability.NotInLibrary))
        assertEquals(BestActionKind.Details, catalog.kind)
        assertNull(catalog.playKey)
    }

    @Test
    fun resultsDimWhileTheyBelongToAnOlderQuery() {
        assertTrue(searchResultsDimmed("dun", "du", isUpdating = false))
        assertTrue(searchResultsDimmed("dune", "dune", isUpdating = true))
        assertFalse(searchResultsDimmed("dune", "Dune", isUpdating = false))
        assertFalse(searchResultsDimmed("", "dune", isUpdating = true))
    }

    @Test
    fun didYouMeanFindsCloseCandidates() {
        assertEquals("dune", didYouMean("dnue", listOf("below deck", "Dune", "severance")))
        assertNull(didYouMean("dune", listOf("dune")))
        assertNull(didYouMean("zz", listOf("zzz")))
        assertNull(didYouMean("qwerty", listOf("dune", "heathers")))
    }

    private fun item(
        key: String,
        title: String,
        type: String = "movie",
        availability: MediaAvailability = MediaAvailability.InLibrary(key),
        offset: Long = 0L,
    ) = MediaItem(
        ratingKey = key,
        type = type,
        title = title,
        showTitle = null,
        summary = "",
        year = 2024,
        contentRating = null,
        seasonNumber = null,
        episodeNumber = null,
        durationMs = 166L * 60_000L,
        viewOffsetMs = offset,
        artPath = null,
        landscapePath = null,
        posterPath = null,
        guid = "plex://$type/$key",
        availability = availability,
    )
}
