package dev.wattz.plexui.data

import androidx.compose.runtime.Immutable
import java.io.InputStream

/** A movie or show the user has played on the current server. Episodes count as their show. */
@Immutable
data class WatchedTitle(
    val key: String,
    val type: String,
    val guid: String?,
    val genres: List<String>,
    /** Epoch seconds; 0 when unknown. */
    val lastViewedAt: Long,
    /** The item handed to [CatalogRepository.related] for picks. */
    val seed: MediaItem,
)

@Immutable
data class GenreAffinity(
    val slug: String,
    val label: String,
    val score: Int,
    val titles: Int,
    val latest: Long,
    val types: Set<String>,
)

internal const val WATCH_HISTORY_PAGE_SIZE = 100
internal const val RECENT_WATCH_SECONDS = 30L * 24L * 60L * 60L
internal const val MAX_GENRE_ROWS = 3
internal const val MAX_TOP_PICK_SEEDS = 3
internal const val RECOMMENDATION_ROW_SIZE = 20
internal const val HOME_WATCHLIST_SIZE = 30

private val WATCHED_TYPES = setOf("movie", "show")

internal fun MediaItem.toWatchedTitle(lastViewedAt: Long = 0L): WatchedTitle? {
    val episodeLike = isEpisode || isSeason
    val key = (if (episodeLike) grandparentRatingKey else libraryRatingKey ?: ratingKey)
        ?.takeIf { it.isNotBlank() } ?: return null
    val kind = if (episodeLike) "show" else type.lowercase()
    if (kind !in WATCHED_TYPES) return null
    return WatchedTitle(
        key = key,
        type = kind,
        guid = (if (episodeLike) grandparentGuid else guid)?.takeIf { it.isNotBlank() },
        genres = if (episodeLike) emptyList() else genres,
        lastViewedAt = lastViewedAt,
        seed = this,
    )
}

/** Parses `/library/sections/{id}/all?sort=lastViewedAt:desc&lastViewedAt>>=0` in a single pass. */
internal fun parseWatchHistory(body: String): List<WatchedTitle> =
    toWatchedTitles(parseMetadataContainer(body))

internal fun parseWatchHistory(stream: InputStream): List<WatchedTitle> =
    toWatchedTitles(parseMetadataContainer(stream))

private fun toWatchedTitles(items: List<PlexMetadataDto>): List<WatchedTitle> =
    items
        .filter { it.title.isNotBlank() || !it.grandparentTitle.isNullOrBlank() }
        .mapNotNull { dto -> dto.toMediaItem().toWatchedTitle(dto.lastViewedAt ?: 0L) }

/** Continue Watching plus section history, one entry per movie or show, most recent first. */
internal fun mergeWatchHistory(continueWatching: List<MediaItem>, history: List<WatchedTitle>): List<WatchedTitle> {
    val merged = LinkedHashMap<String, WatchedTitle>()
    for (title in continueWatching.mapNotNull { it.toWatchedTitle() } + history) {
        val previous = merged[title.key]
        merged[title.key] = if (previous == null) title else previous.copy(
            guid = previous.guid ?: title.guid,
            genres = (previous.genres + title.genres).distinct(),
            lastViewedAt = maxOf(previous.lastViewedAt, title.lastViewedAt),
        )
    }
    return merged.values.sortedByDescending { it.lastViewedAt }
}

/** The Browse genre group for a genre label, so "Sci-Fi" and "Science Fiction" are one genre. */
internal fun genreGroupFor(label: String): GenreGroup? =
    mergeGenreGroups(listOf(LibraryGenre(label, label))).firstOrNull()

private class AffinityTally(val label: String) {
    var score = 0
    var titles = 0
    var latest = 0L
    val types = LinkedHashSet<String>()
}

/** Top genres by watch affinity: +1 per title, +1 if watched in the last 30 days. */
internal fun genreAffinity(watched: List<WatchedTitle>, nowEpochSec: Long): List<GenreAffinity> {
    val tallies = LinkedHashMap<String, AffinityTally>()
    for (title in watched) {
        val recent = title.lastViewedAt > 0 && nowEpochSec - title.lastViewedAt <= RECENT_WATCH_SECONDS
        val groups = title.genres.mapNotNull(::genreGroupFor).distinctBy { it.slug }
        for (group in groups) {
            val tally = tallies.getOrPut(group.slug) { AffinityTally(group.label) }
            tally.score += if (recent) 2 else 1
            tally.titles += 1
            tally.latest = maxOf(tally.latest, title.lastViewedAt)
            tally.types += title.type
        }
    }
    return tallies.map { (slug, t) -> GenreAffinity(slug, t.label, t.score, t.titles, t.latest, t.types) }
        .filter { it.score >= 2 && it.titles >= 2 }
        .sortedWith(compareByDescending<GenreAffinity> { it.score }.thenByDescending { it.latest }.thenBy { it.slug })
        .take(MAX_GENRE_ROWS)
}

/** Guids and server rating keys of everything the user has played. */
internal fun watchedKeys(watched: List<WatchedTitle>): Set<String> =
    watched.flatMapTo(HashSet()) { listOfNotNull(it.guid, it.key) }

internal fun MediaItem.isWatchedIn(watched: Set<String>): Boolean =
    guid?.trim()?.let { it in watched } == true || libraryRatingKey?.let { it in watched } == true

internal fun recommendationKey(item: MediaItem): String = item.guid?.trim()?.takeIf { it.isNotEmpty() } ?: item.ratingKey

internal fun <T> roundRobin(lists: List<List<T>>): List<T> = buildList {
    for (i in 0 until (lists.maxOfOrNull { it.size } ?: 0)) {
        lists.forEach { list -> list.getOrNull(i)?.let(::add) }
    }
}

/** Seeds' related titles taken in turn, then genre row 1, minus watched titles. */
internal fun topPickCandidates(
    seedRelated: List<List<MediaItem>>,
    firstGenreRow: List<MediaItem>,
    watched: Set<String>,
): List<MediaItem> = (roundRobin(seedRelated) + firstGenreRow)
    .filterNot { it.isWatchedIn(watched) }
    .distinctBy(::recommendationKey)

/** Discover picks for the genre's watched types, then the server's unwatched titles, minus watched. */
internal fun genreRowCandidates(
    discover: List<MediaItem>,
    server: List<MediaItem>,
    types: Set<String>,
    watched: Set<String>,
): List<MediaItem> = (discover.filter { it.type.lowercase() in types } + server)
    .filterNot { it.isWatchedIn(watched) }
    .distinctBy(::recommendationKey)

/** A title appears in at most one row; later rows skip it and fill from their own list. */
internal fun dedupeAcrossRows(rows: List<List<MediaItem>>, limit: Int = RECOMMENDATION_ROW_SIZE): List<List<MediaItem>> {
    val shown = HashSet<String>()
    return rows.map { row ->
        row.asSequence().filter { recommendationKey(it) !in shown }.distinctBy(::recommendationKey)
            .take(limit).toList().also { kept -> kept.mapTo(shown, ::recommendationKey) }
    }
}

/** Every watchlist title: on the server first (newest first), then the rest in watchlist order. */
internal fun homeWatchlist(items: List<MediaItem>): List<MediaItem> =
    splitWatchlist(items).let { it.ready + it.requested }.take(HOME_WATCHLIST_SIZE)
