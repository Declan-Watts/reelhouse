package dev.wattz.plexui.data.tmdb

import androidx.compose.runtime.Immutable
import dev.wattz.plexui.data.MediaAvailability
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.PlexJson
import dev.wattz.plexui.data.normalizeDownloadTitle
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.decodeFromStream
import java.io.InputStream
import java.time.LocalDate
import kotlin.math.abs

enum class TmdbKind(val path: String, val plexType: String) {
    Movie("movie", "movie"),
    Tv("tv", "show");

    companion object {
        fun forPlexType(type: String?): TmdbKind = if (type.equals("show", ignoreCase = true)) Tv else Movie
        fun fromPath(path: String?): TmdbKind = entries.firstOrNull { it.path == path } ?: Movie
    }
}

enum class TmdbSort(val key: String) {
    Popular("popular"),
    TopRated("top"),
    Newest("new"),
    AToZ("az");

    companion object {
        fun fromKey(key: String?): TmdbSort = entries.firstOrNull { it.key == key } ?: Popular
    }
}

/** The three TMDB rows on a genre page, in page order. Each opens See all with its own sort. */
@Immutable
enum class TmdbRow(val key: String, val sort: TmdbSort) {
    Popular("tmdb-popular", TmdbSort.Popular),
    TopRated("tmdb-top", TmdbSort.TopRated),
    New("tmdb-new", TmdbSort.Newest),
}

const val TMDB_MAX_PAGES = 25
private const val POSTER_BASE = "https://image.tmdb.org/t/p/w342"

/** Query for /3/discover/{kind}. Row rules are shared with web/src/data/tmdb.ts. */
fun tmdbDiscoverQuery(
    kind: TmdbKind,
    filter: TmdbFilter,
    sort: TmdbSort,
    page: Int,
    today: LocalDate,
): List<Pair<String, String>> = buildList {
    add("include_adult" to "false")
    add("language" to "en-US")
    add("page" to page.coerceIn(1, TMDB_MAX_PAGES).toString())
    filter.genres?.let { add("with_genres" to it) }
    filter.keywords?.let { add("with_keywords" to it) }
    val movie = kind == TmdbKind.Movie
    when (sort) {
        TmdbSort.Popular -> add("sort_by" to "popularity.desc")
        TmdbSort.TopRated -> {
            add("sort_by" to "vote_average.desc")
            add("vote_count.gte" to if (movie) "300" else "150")
        }
        TmdbSort.Newest -> {
            add("sort_by" to if (movie) "primary_release_date.desc" else "first_air_date.desc")
            add((if (movie) "primary_release_date.lte" else "first_air_date.lte") to today.toString())
            add("vote_count.gte" to "20")
        }
        TmdbSort.AToZ -> {
            add("sort_by" to if (movie) "title.asc" else "name.asc")
            add("vote_count.gte" to "20")
        }
    }
}

@Immutable
data class TmdbTitle(
    val id: Long,
    val kind: TmdbKind,
    val title: String,
    val year: Int?,
    val posterPath: String?,
) {
    val key: String get() = "${kind.path}:$id"
    val posterUrl: String? get() = posterPath?.let { POSTER_BASE + it }
}

@Immutable
data class TmdbPage(val page: Int, val totalPages: Int, val titles: List<TmdbTitle>)

@Serializable
private data class TmdbPageDto(
    val page: Int = 1,
    @SerialName("total_pages") val totalPages: Int = 0,
    val results: List<TmdbResultDto> = emptyList(),
)

@Serializable
private data class TmdbResultDto(
    val id: Long = 0,
    val title: String? = null,
    val name: String? = null,
    @SerialName("release_date") val releaseDate: String? = null,
    @SerialName("first_air_date") val firstAirDate: String? = null,
    @SerialName("poster_path") val posterPath: String? = null,
)

/** Titles without an id, a name or a poster are dropped: they would show as blank cards. */
fun parseTmdbPage(body: String, kind: TmdbKind): TmdbPage =
    toTmdbPage(PlexJson.decodeFromString(TmdbPageDto.serializer(), body), kind)

@OptIn(ExperimentalSerializationApi::class)
fun parseTmdbPage(stream: InputStream, kind: TmdbKind): TmdbPage =
    toTmdbPage(PlexJson.decodeFromStream(TmdbPageDto.serializer(), stream), kind)

private fun toTmdbPage(dto: TmdbPageDto, kind: TmdbKind): TmdbPage {
    val titles = dto.results.mapNotNull { r ->
        val name = (r.title ?: r.name)?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        val poster = r.posterPath?.takeIf { it.startsWith('/') } ?: return@mapNotNull null
        if (r.id <= 0) return@mapNotNull null
        val year = (r.releaseDate ?: r.firstAirDate)?.take(4)?.toIntOrNull()
        TmdbTitle(r.id, kind, name, year, poster)
    }
    return TmdbPage(dto.page, dto.totalPages.coerceAtMost(TMDB_MAX_PAGES), titles)
}

/** Next page to load, or null at the end (total_pages, capped at 25). */
fun tmdbNextPage(loadedPage: Int, totalPages: Int): Int? =
    (loadedPage + 1).takeIf { it <= minOf(totalPages, TMDB_MAX_PAGES) }

/** Appends a page, dropping titles already shown (TMDB pages can repeat a title). */
fun appendTmdbTitles(existing: List<TmdbTitle>, next: List<TmdbTitle>): List<TmdbTitle> {
    val seen = existing.mapTo(HashSet()) { it.key }
    return existing + next.filter { seen.add(it.key) }
}

@Immutable
sealed interface TmdbAvailability {
    @Immutable data class OnServer(val ratingKey: String) : TmdbAvailability
    @Immutable data object NotOnServer : TmdbAvailability
    @Immutable data object Unknown : TmdbAvailability
}

/** TMDB ids on the server, by kind. A kind is complete when every section of it was read. */
@Immutable
data class TmdbLibrary(
    val movies: Map<Long, String> = emptyMap(),
    val shows: Map<Long, String> = emptyMap(),
    val completeKinds: Set<TmdbKind> = emptySet(),
) {
    fun availability(title: TmdbTitle): TmdbAvailability {
        val keys = if (title.kind == TmdbKind.Movie) movies else shows
        keys[title.id]?.let { return TmdbAvailability.OnServer(it) }
        return if (title.kind in completeKinds) TmdbAvailability.NotOnServer else TmdbAvailability.Unknown
    }
}

@Immutable
data class TmdbCard(val title: TmdbTitle, val availability: TmdbAvailability)

/** Card key for a row or grid: stable across pages and sorts. */
val TmdbCard.key: String get() = title.key

/** Library item for an on-server card; the detail page loads the rest. */
fun TmdbCard.libraryItem(): MediaItem? {
    val ratingKey = (availability as? TmdbAvailability.OnServer)?.ratingKey ?: return null
    return MediaItem(
        ratingKey = ratingKey, type = title.kind.plexType, title = title.title, showTitle = null,
        summary = "", year = title.year, contentRating = null, seasonNumber = null, episodeNumber = null,
        durationMs = 0, viewOffsetMs = 0, artPath = null, landscapePath = null, posterPath = null,
        availability = MediaAvailability.InLibrary(ratingKey),
    )
}

private fun MediaItem.sameTitleAs(title: TmdbTitle): Boolean {
    if (!type.equals(title.kind.plexType, ignoreCase = true)) return false
    if (normalizeDownloadTitle(this.title) != normalizeDownloadTitle(title.title)) return false
    val a = year
    val b = title.year
    return a == null || b == null || abs(a - b) <= 1
}

/** Plex match for a TMDB title among search results: same kind, title, year within one; server copy first. */
fun bestTmdbMatch(title: TmdbTitle, candidates: List<MediaItem>): MediaItem? {
    val matches = candidates.filter { it.sameTitleAs(title) }
    return matches.firstOrNull { it.isInLibrary } ?: matches.firstOrNull()
}

/**
 * Drops TMDB titles already shown higher on the genre page: in a Plex shelf (title and year)
 * or in an earlier TMDB row (TMDB id). Rows keep their order.
 */
fun dedupeTmdbRows(
    plexItems: List<MediaItem>,
    rows: List<Pair<TmdbRow, List<TmdbCard>>>,
): List<Pair<TmdbRow, List<TmdbCard>>> {
    val seen = HashSet<String>()
    val plexKeys = plexItems.mapTo(HashSet()) { "${it.type.lowercase()}|${normalizeDownloadTitle(it.title)}|${it.year}" }
    return rows.map { (row, cards) ->
        row to cards.filter { card ->
            val t = card.title
            val name = normalizeDownloadTitle(t.title)
            val inPlex = t.year?.let { y -> (y - 1..y + 1).any { "${t.kind.plexType}|$name|$it" in plexKeys } }
                ?: false
            !inPlex && seen.add(card.key)
        }
    }
}
