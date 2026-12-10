package dev.wattz.plexui.ui.search

import dev.wattz.plexui.data.MediaAvailability
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.PlexMetadataDto
import dev.wattz.plexui.data.SearchSource
import dev.wattz.plexui.data.StagedSearch
import dev.wattz.plexui.data.toMediaItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchResultsTest {
    @Test
    fun splitsOnAvailabilityAndPrioritizesExactMatchesWithinEachRow() {
        val libraryPartial = item("1", "Dune: Part Two")
        val libraryExact = item("2", "DUNE")
        val anotherLibraryPartial = item("3", "Children of Dune")
        val missingPartial = item("a", "Dune: Prophecy", inLibrary = false)
        val missingExact = item("b", "Dune", inLibrary = false).copy(onWatchlist = true)
        val anotherMissingPartial = item("c", "Jodorowsky's Dune", inLibrary = false)

        val result = splitSearchResults(
            listOf(libraryPartial, missingPartial, anotherLibraryPartial, missingExact, anotherMissingPartial, libraryExact),
            " dune ",
        )

        assertEquals(listOf(libraryExact, libraryPartial, anotherLibraryPartial), result.onServer)
        assertEquals(listOf(missingExact, missingPartial, anotherMissingPartial), result.notDownloaded)
    }

    @Test
    fun emptySearchHasNeitherRow() {
        val result = splitSearchResults(emptyList(), "Dune")
        assertTrue(result.isEmpty)
    }

    @Test
    fun removesLateServerGuidFromRetainedCatalogResults() {
        val server = item("18", "Avatar: The Last Airbender").copy(type = "show", guid = "plex://show/avatar")
        val catalog = item("opaque", server.title, inLibrary = false).copy(type = "show", guid = server.guid)
        val different = catalog.copy(ratingKey = "another", guid = "plex://show/another-avatar")
        val stage = StagedSearch(2L, SearchSource.Loaded(listOf(server)), SearchSource.Pending)

        val view = deriveStagedSearchView(stage, emptyList(), listOf(catalog, different), SearchScope.All)

        assertEquals(SourceDisplayState.Loaded(listOf(server)), view.server)
        assertEquals(SourceDisplayState.Loaded(listOf(different)), view.catalog)
    }

    private fun item(key: String, title: String, inLibrary: Boolean = true): MediaItem =
        PlexMetadataDto(ratingKey = key, title = title, type = "movie").toMediaItem(
            availability = if (inLibrary) MediaAvailability.InLibrary(key) else MediaAvailability.NotInLibrary,
        )
}
