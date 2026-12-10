package dev.wattz.plexui.data

import androidx.compose.runtime.Immutable
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.decodeFromStream
import java.io.InputStream

/** [plexShelves] is false for a genre Plex Discover lacks that gets a TMDB-only genre page. */
@Immutable
internal data class DiscoverGenre(val slug: String, val title: String, val plexShelves: Boolean = true) {
    val group: GenreGroup = mergeGenreGroups(listOf(LibraryGenre(slug, slug.replace('-', ' '))))
        .single().copy(label = title, tagIds = emptyList())
}

internal enum class DiscoverGenreShelf(val key: String, val label: String) {
    Trending("trending", "Trending"),
    FanFavorites("genre-popular", "Fan favorites"),
    MostWatchlisted("top-watchlisted", "Most watchlisted this week"),
    NewReleases("recently-released", "New releases");

    fun endpoint(slug: String): String = if (this == Trending) "trending-$slug" else key
}

@Immutable
internal data class DiscoverShelfContents(val title: String, val items: List<MediaItem>)

private val categoryPath = Regex("/library/categories/([a-z0-9]+(?:-[a-z0-9]+)*)")
private val DISCOVER_GENRE_TITLE_TYPES = setOf("movie", "show")

internal fun parseDiscoverGenres(body: String): List<DiscoverGenre> =
    extractDiscoverGenres(PlexJson.decodeFromString<PlexMediaContainerEnvelope>(body).mediaContainer)

@OptIn(ExperimentalSerializationApi::class)
internal fun parseDiscoverGenres(stream: InputStream): List<DiscoverGenre> =
    extractDiscoverGenres(PlexJson.decodeFromStream<PlexMediaContainerEnvelope>(stream).mediaContainer)

private fun extractDiscoverGenres(directory: PlexMediaContainerDto?): List<DiscoverGenre> {
    val container = directory ?: error("Discover genre directory is missing")
    return container.directories.mapNotNull { entry ->
        val slug = categoryPath.matchEntire(entry.key)?.groupValues?.get(1) ?: return@mapNotNull null
        val title = entry.title.trim().takeIf { it.isNotEmpty() && it.any(Char::isLetterOrDigit) }
            ?: return@mapNotNull null
        DiscoverGenre(slug, title)
    }.distinctBy { it.slug }
}

internal fun parseDiscoverGenreShelf(body: String, shelf: DiscoverGenreShelf): DiscoverShelfContents =
    extractDiscoverGenreShelf(PlexJson.decodeFromString<PlexMediaContainerEnvelope>(body).mediaContainer, shelf)

@OptIn(ExperimentalSerializationApi::class)
internal fun parseDiscoverGenreShelf(stream: InputStream, shelf: DiscoverGenreShelf): DiscoverShelfContents =
    extractDiscoverGenreShelf(PlexJson.decodeFromStream<PlexMediaContainerEnvelope>(stream).mediaContainer, shelf)

private fun extractDiscoverGenreShelf(
    container: PlexMediaContainerDto?,
    shelf: DiscoverGenreShelf,
): DiscoverShelfContents {
    val resolved = container ?: error("Discover genre shelf is missing")
    val title = resolved.title?.trim()?.takeIf { it.isNotEmpty() && it != "null" } ?: shelf.label
    val rawItems = if (resolved.metadata.isNotEmpty()) resolved.metadata else resolved.hubs.flatMap { it.metadata }
    val items = rawItems
        .filter { it.ratingKey.isNotBlank() && it.title.isNotBlank() && it.type.lowercase() in DISCOVER_GENRE_TITLE_TYPES }
        .map { it.toMediaItem(availability = MediaAvailability.NotInLibrary) }
    return DiscoverShelfContents(title, items)
}

internal fun mergeBrowseGenres(server: List<GenreGroup>, discover: List<DiscoverGenre>): List<GenreGroup> =
    (server + discover.map { it.group }).distinctBy { it.slug }

internal fun discoverShelfItems(items: List<MediaItem>, type: String?): List<MediaItem> {
    val filtered = items.filter { type == null || it.type.equals(type, ignoreCase = true) }
    return mergeSearchResults(emptyList(), filtered, emptyMap()).distinctBy { it.ratingKey }
}

internal fun MediaItem.withBrowseAvailability(match: Availability): MediaItem = copy(
    availability = when (match) {
        is Availability.Available -> MediaAvailability.InLibrary(match.key)
        Availability.Missing -> MediaAvailability.NotInLibrary
        Availability.Unknown -> MediaAvailability.Unknown
    },
)
