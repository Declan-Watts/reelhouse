package dev.wattz.plexui.data.tmdb

import dev.wattz.plexui.data.PlexJson
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.decodeFromStream
import java.io.InputStream

/** One section's TMDB ids. Complete when the server returned the whole section. */
data class SectionTmdbIndex(val entries: Map<Long, String>, val complete: Boolean)

@Serializable
private data class GuidEnvelope(@SerialName("MediaContainer") val container: GuidContainer? = null)

@Serializable
private data class GuidContainer(
    val size: Int? = null,
    val totalSize: Int? = null,
    val offset: Int? = null,
    @SerialName("Metadata") val metadata: List<GuidItem> = emptyList(),
)

@Serializable
private data class GuidItem(
    val ratingKey: String = "",
    @SerialName("Guid") val guids: List<GuidId> = emptyList(),
)

@Serializable
private data class GuidId(val id: String = "")

@OptIn(ExperimentalSerializationApi::class)
fun parseSectionTmdbIndex(stream: InputStream): SectionTmdbIndex {
    val container = PlexJson.decodeFromStream<GuidEnvelope>(stream).container ?: return SectionTmdbIndex(emptyMap(), false)
    val entries = HashMap<Long, String>(container.metadata.size)
    for (item in container.metadata) {
        val key = item.ratingKey.trim().takeIf { it.isNotEmpty() } ?: continue
        val tmdb = item.guids.firstNotNullOfOrNull { guid ->
            guid.id.takeIf { it.startsWith("tmdb://") }?.removePrefix("tmdb://")?.toLongOrNull()
        } ?: continue
        entries.putIfAbsent(tmdb, key)
    }
    val count = container.metadata.size
    val complete = (container.offset ?: 0) == 0 && (container.totalSize ?: container.size ?: count) == count
    return SectionTmdbIndex(entries, complete)
}

fun mergeTmdbLibrary(sections: List<Pair<TmdbKind, SectionTmdbIndex?>>): TmdbLibrary {
    val movies = HashMap<Long, String>()
    val shows = HashMap<Long, String>()
    for ((kind, index) in sections) {
        index?.entries?.forEach { (id, key) -> (if (kind == TmdbKind.Movie) movies else shows).putIfAbsent(id, key) }
    }
    val complete = TmdbKind.entries.filterTo(HashSet()) { kind ->
        sections.filter { it.first == kind }.all { it.second?.complete == true }
    }
    return TmdbLibrary(movies, shows, complete)
}
