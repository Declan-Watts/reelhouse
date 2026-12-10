package dev.wattz.plexui

import dev.wattz.plexui.data.Availability
import dev.wattz.plexui.data.DiscoverGenreShelf
import dev.wattz.plexui.data.GenreGroup
import dev.wattz.plexui.data.LibraryIndexEntry
import dev.wattz.plexui.data.LibraryIndexView
import dev.wattz.plexui.data.MediaAvailability
import dev.wattz.plexui.data.discoverShelfItems
import dev.wattz.plexui.data.mergeBrowseGenres
import dev.wattz.plexui.data.parseDiscoverGenreShelf
import dev.wattz.plexui.data.parseDiscoverGenres
import dev.wattz.plexui.data.withBrowseAvailability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DiscoverBrowseTest {
    private val directory = """
        {"MediaContainer":{"Directory":[
          {"key":"/library/categories/action","title":"Action"},
          {"key":"/library/categories/action","title":"Duplicate"},
          {"key":"/library/categories/sci-fi-and-fantasy","title":"Sci-Fi & Fantasy"},
          {"key":"/library/categories/anime","title":"Anime"},
          {"key":"https://example.com/library/categories/drama","title":"Drama"}
        ]}}
    """.trimIndent()

    private val shelf = """
        {"MediaContainer":{"size":4,"title":"Trending in Action","Metadata":[
          {"ratingKey":"abc","guid":"plex://movie/abc","type":"movie","title":"Movie"},
          {"ratingKey":"456","guid":"plex://show/456","type":"show","title":"Show"},
          {"ratingKey":"duplicate","guid":"plex://movie/abc","type":"movie","title":"Movie again"},
          {"ratingKey":"ep","type":"episode","title":"Episode"}
        ]}}
    """.trimIndent()

    @Test fun mergesDirectoryWithServerGenresAndKeepsServerTagIds() {
        val genres = parseDiscoverGenres(directory)
        assertEquals(listOf("action", "sci-fi-and-fantasy", "anime"), genres.map { it.slug })
        val server = listOf(GenreGroup("Action", "action", listOf("2", "9")), GenreGroup("Indie", "indie", listOf("7")))
        val merged = mergeBrowseGenres(server, genres)
        assertEquals(listOf("action", "indie", "sci-fi-fantasy", "anime"), merged.map { it.slug })
        assertEquals(server, merged.take(2))
        assertEquals(emptyList<String>(), merged.last().tagIds)
    }

    @Test fun parsesTitlesAndFiltersAndDeduplicatesInsideOneShelf() {
        val contents = parseDiscoverGenreShelf(shelf, DiscoverGenreShelf.Trending)
        assertEquals("Trending in Action", contents.title)
        assertEquals(listOf("abc", "456"), discoverShelfItems(contents.items, null).map { it.ratingKey })
        assertEquals(listOf("abc"), discoverShelfItems(contents.items, "movie").map { it.ratingKey })
        assertEquals(listOf("456"), discoverShelfItems(contents.items, "show").map { it.ratingKey })
        assertEquals("New releases", parseDiscoverGenreShelf("""{"MediaContainer":{"size":0}}""", DiscoverGenreShelf.NewReleases).title)
        assertEquals("trending-action", DiscoverGenreShelf.Trending.endpoint("action"))
    }

    @Test fun routesVerifiedGuidMatchesAndPreservesUnknownServerState() {
        val title = parseDiscoverGenreShelf(shelf, DiscoverGenreShelf.Trending).items.first()
        val guid = checkNotNull(title.guid)
        val indexed = LibraryIndexView(verified = mapOf(guid to LibraryIndexEntry("42")))
        val match = indexed.enrich(title).availability as MediaAvailability.InLibrary
        assertEquals("42", title.withBrowseAvailability(Availability.Available(match.ratingKey)).libraryRatingKey)
        val missed = title.withBrowseAvailability(Availability.Missing)
        assertNull(missed.libraryRatingKey)
        assertEquals("abc", missed.discoverRatingKey)
        assertEquals(MediaAvailability.Unknown, title.withBrowseAvailability(Availability.Unknown).availability)
    }
}
