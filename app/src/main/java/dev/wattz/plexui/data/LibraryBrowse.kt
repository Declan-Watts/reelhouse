package dev.wattz.plexui.data

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.decodeFromStream
import java.io.IOException
import java.io.InputStream
import java.text.Normalizer
import java.util.Locale

private val COMBINING_MARKS = Regex("\\p{M}+")
private val NON_ALNUM = Regex("[^a-z0-9]+")

internal fun parseLibraryPage(body: String, offset: Int, limit: Int, seenKeys: Set<String>): LibraryPage =
    buildLibraryPage(decodeBrowseContainer(body), offset, limit, seenKeys)

internal fun parseLibraryPage(stream: InputStream, offset: Int, limit: Int, seenKeys: Set<String>): LibraryPage =
    buildLibraryPage(decodeBrowseContainer(stream), offset, limit, seenKeys)

private fun buildLibraryPage(
    container: PlexMediaContainerDto,
    offset: Int,
    limit: Int,
    seenKeys: Set<String>,
): LibraryPage {
    val raw = container.metadata
    val acknowledged = container.offset == offset || (offset == 0 && container.offset == null)
    if (!acknowledged) return LibraryPage(emptyList(), null, null)

    val end = offset.toLong() + raw.size
    val total = container.totalSize?.takeIf { it.toLong() >= end && raw.size <= limit }
    val keys = seenKeys.toMutableSet()
    val items = raw.mapNotNull { dto ->
        dto.takeIf { it.ratingKey.isNotBlank() && keys.add(it.ratingKey) }?.toMediaItem()
    }
    val next = end.toInt().takeIf {
        end <= Int.MAX_VALUE && raw.size == limit && items.isNotEmpty() && (total == null || end < total)
    }
    return LibraryPage(items, total, next)
}

internal fun parseFirstCharacters(body: String): List<FirstCharacter> =
    buildFirstCharacters(decodeBrowseContainer(body))

internal fun parseFirstCharacters(stream: InputStream): List<FirstCharacter> =
    buildFirstCharacters(decodeBrowseContainer(stream))

private fun buildFirstCharacters(container: PlexMediaContainerDto): List<FirstCharacter> {
    val directories = container.directories
    if (directories.any { it.title.isBlank() || it.size == null || it.size < 0 }) return emptyList()
    var start = 0
    return directories.map { directory ->
        val size = checkNotNull(directory.size)
        FirstCharacter(directory.title, size, start).also { start += size }
    }.filter { it.count > 0 }
}

private fun decodeBrowseContainer(body: String): PlexMediaContainerDto =
    PlexJson.decodeFromString<PlexMediaContainerEnvelope>(body).mediaContainer
        ?: throw IOException("Plex did not return a library container")

@OptIn(ExperimentalSerializationApi::class)
private fun decodeBrowseContainer(stream: InputStream): PlexMediaContainerDto =
    PlexJson.decodeFromStream<PlexMediaContainerEnvelope>(stream).mediaContainer
        ?: throw IOException("Plex did not return a library container")

internal fun mergeGenreGroups(genres: List<LibraryGenre>): List<GenreGroup> =
    genres.groupBy { browseGenreSlug(it.title) }.mapNotNull { (slug, entries) ->
        if (slug.isBlank()) return@mapNotNull null
        val label = when (slug) {
            "documentary" -> "Documentary"
            "science-fiction" -> "Science Fiction"
            "children" -> "Children"
            "reality" -> "Reality"
            else -> entries.first().title.trim()
        }
        GenreGroup(label, slug, entries.map { it.id }.distinct())
    }

private fun browseGenreSlug(title: String): String {
    val normalized = Normalizer.normalize(title, Normalizer.Form.NFD)
        .lowercase(Locale.ROOT).replace(COMBINING_MARKS, "")
        .replace("&", " and ").trim().replace(NON_ALNUM, "-").trim('-')
    return when (normalized) {
        "documentaries" -> "documentary"
        "sci-fi", "scifi", "science-fiction" -> "science-fiction"
        "sci-fi-and-fantasy", "science-fiction-and-fantasy" -> "sci-fi-fantasy"
        "action-and-adventure" -> "action-adventure"
        "kids", "children-s", "children" -> "children"
        "reality-tv", "reality-show" -> "reality"
        else -> normalized
    }
}
