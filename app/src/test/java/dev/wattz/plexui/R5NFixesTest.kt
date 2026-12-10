package dev.wattz.plexui

import dev.wattz.plexui.data.GenreGroup
import dev.wattz.plexui.ui.browse.browseGenreArtKey
import dev.wattz.plexui.ui.kit.Vocabulary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class R5NFixesTest {
    @Test
    fun downloadOutcomeToastDescribesOutcomeWithoutEmDash() {
        assertEquals(
            "Added to your watchlist. It plays here once it's on your server.",
            Vocabulary.TOAST_DOWNLOAD_SAVED,
        )
        assertFalse(Vocabulary.TOAST_DOWNLOAD_SAVED.contains('—'))
    }

    @Test
    fun browseGenreArtKeyUsesDiscoverTrendingWhenServerHasNoneAndKeepsColouredFallbackOtherwise() {
        // Discover-only genres (empty server tagIds) still get Discover trending art keys
        assertEquals(
            "discover:anime",
            browseGenreArtKey(GenreGroup(slug = "anime", label = "Anime", tagIds = emptyList())),
        )
        assertEquals(
            "discover:news",
            browseGenreArtKey(GenreGroup(slug = "news", label = "News", tagIds = emptyList())),
        )
        assertEquals(
            "discover:comedy",
            browseGenreArtKey(GenreGroup(slug = "comedy", label = "Comedy", tagIds = emptyList())),
        )
        assertEquals(
            "discover:drama",
            browseGenreArtKey(GenreGroup(slug = "drama", label = "Drama", tagIds = emptyList())),
        )
        assertEquals(
            "discover:sci-fi-and-fantasy",
            browseGenreArtKey(GenreGroup(slug = "sci-fi-and-fantasy", label = "Sci-Fi & Fantasy", tagIds = emptyList())),
        )

        // Merged genres keep the same stable Discover key once server tagIds arrive, with distinct slugs for aliases
        assertEquals(
            "discover:comedy",
            browseGenreArtKey(GenreGroup(slug = "comedy", label = "Comedy", tagIds = listOf("384"))),
        )
        assertEquals(
            "discover:adventure",
            browseGenreArtKey(GenreGroup(slug = "adventure", label = "Adventure", tagIds = listOf("383"))),
        )

        // Server-only genres use their server tag ID
        assertEquals(
            "9929",
            browseGenreArtKey(GenreGroup(slug = "biography", label = "Biography", tagIds = listOf("9929"))),
        )
        assertEquals(
            "78848",
            browseGenreArtKey(GenreGroup(slug = "film-noir", label = "Film-Noir", tagIds = listOf("78848"))),
        )

        // Genre with neither Discover mapping nor server tag ID returns null (keeps coloured fallback)
        assertNull(browseGenreArtKey(GenreGroup(slug = "film-noir", label = "Film-Noir", tagIds = emptyList())))
    }
}
