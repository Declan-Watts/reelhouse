package dev.wattz.plexui.data.watchnext

import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.ui.titleEntry
import dev.wattz.plexui.ui.titleLink

/** Google TV keeps its own row short; more than this is never shown. */
internal const val WATCH_NEXT_MAX = 10
private const val DESCRIPTION_MAX = 200

/** One Continue Watching item as the launcher shows it. [key] is the Plex ratingKey (our internalProviderId). */
internal data class WatchNextEntry(
    val serverId: String,
    val key: String,
    val episode: Boolean,
    val title: String,
    val episodeTitle: String?,
    val seasonNumber: Int?,
    val episodeNumber: Int?,
    val description: String,
    val durationMs: Long,
    val positionMs: Long,
    /** NEXT: the next episode, not started. CONTINUE: part way through. */
    val next: Boolean,
    val link: String,
    val artPath: String?,
    val artWide: Boolean,
) {
    /** Changes whenever anything the launcher shows changes (stable across runs). */
    val fingerprint: String get() = Integer.toHexString(hashCode())

    /** File name of the saved artwork; a new art path gives a new name, so the launcher reloads it. */
    val artName: String? get() = artPath?.let { "$key-${Integer.toHexString(it.hashCode())}" }
}

internal fun MediaItem.toWatchNextEntry(serverId: String): WatchNextEntry? {
    val key = libraryRatingKey ?: return null
    if (!isEpisode && !type.equals("movie", ignoreCase = true)) return null
    val link = titleLink(titleEntry()) ?: return null
    val code = listOfNotNull(seasonNumber?.let { "S$it" }, episodeNumber?.let { "E$it" }).joinToString(" ")
    val description = if (isEpisode) {
        listOf(code, title).filter { it.isNotBlank() }.joinToString(" · ")
    } else {
        summary.take(DESCRIPTION_MAX)
    }
    val wideArt = landscapePath?.takeIf { it.isNotBlank() }
    return WatchNextEntry(
        serverId = serverId,
        key = key,
        episode = isEpisode,
        title = primaryTitle,
        episodeTitle = title.takeIf { isEpisode && it.isNotBlank() },
        seasonNumber = seasonNumber.takeIf { isEpisode },
        episodeNumber = episodeNumber.takeIf { isEpisode },
        description = description,
        durationMs = durationMs.coerceAtLeast(0L),
        positionMs = viewOffsetMs.coerceAtLeast(0L),
        next = viewOffsetMs <= 0L,
        link = link,
        artPath = wideArt ?: posterPath?.takeIf { it.isNotBlank() },
        artWide = wideArt != null,
    )
}

internal fun watchNextEntries(items: List<MediaItem>, serverId: String): List<WatchNextEntry> =
    items.mapNotNull { it.toWatchNextEntry(serverId) }.distinctBy { it.key }.take(WATCH_NEXT_MAX)

/** A program we already put in the provider: its row id and what it looked like. */
internal data class StoredProgram(val id: Long, val fingerprint: String)

internal data class WatchNextPlan(
    val inserts: List<WatchNextEntry>,
    val updates: List<Pair<Long, WatchNextEntry>>,
    val deletes: List<Long>,
)

/** Insert new keys, update changed ones, delete ours that left the list. Unchanged ones are left alone. */
internal fun planWatchNext(stored: Map<String, StoredProgram>, wanted: List<WatchNextEntry>): WatchNextPlan {
    val wantedKeys = wanted.mapTo(HashSet()) { it.key }
    val inserts = mutableListOf<WatchNextEntry>()
    val updates = mutableListOf<Pair<Long, WatchNextEntry>>()
    for (entry in wanted) {
        val existing = stored[entry.key]
        when {
            existing == null -> inserts += entry
            existing.fingerprint != entry.fingerprint -> updates += existing.id to entry
        }
    }
    val deletes = stored.filterKeys { it !in wantedKeys }.values.map { it.id }
    return WatchNextPlan(inserts, updates, deletes)
}

/** Prefs value for a stored program: "<id>:<fingerprint>". */
internal fun encodeStoredProgram(program: StoredProgram): String = "${program.id}:${program.fingerprint}"

internal fun decodeStoredProgram(raw: String?): StoredProgram? {
    val id = raw?.substringBefore(':')?.toLongOrNull() ?: return null
    return StoredProgram(id, raw.substringAfter(':', missingDelimiterValue = ""))
}

private val ART_NAME = Regex("[A-Za-z0-9]{1,40}-[0-9a-f]{1,8}")

/** Only names we write can be served by the art provider. */
internal fun isWatchNextArtName(name: String?): Boolean = name != null && ART_NAME.matches(name)
