package dev.wattz.plexui.data

import androidx.compose.runtime.Immutable
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import java.io.InputStream
import java.time.Instant
import java.util.Locale

private val NON_WORD = Regex("[^\\p{L}\\p{N}]+")

/** Download states from the relay contract (GET /v1/downloads). */
enum class DownloadState(val wire: String) {
    REQUESTED("requested"),
    SEARCHING("searching"),
    QUEUED("queued"),
    DOWNLOADING("downloading"),
    PAUSED("paused"),
    IMPORTING("importing"),
    FAILED("failed"),
    READY("ready"),
    ;

    companion object {
        fun fromWire(value: String?): DownloadState? = entries.firstOrNull { it.wire == value }
    }
}

enum class DownloadKind(val wire: String) {
    MOVIE("movie"),
    EPISODE("episode"),
    SEASON("season"),
    ;

    val isShow: Boolean get() = this != MOVIE

    companion object {
        fun fromWire(value: String?): DownloadKind? = entries.firstOrNull { it.wire == value }
    }
}

@Immutable
data class DownloadItem(
    val id: String,
    val kind: DownloadKind,
    val title: String,
    val state: DownloadState,
    val year: Int? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val episodeTitle: String? = null,
    val tmdb: Long? = null,
    val tvdb: Long? = null,
    val imdb: String? = null,
    val progress: Int? = null,
    val sizeBytes: Long? = null,
    val sizeLeftBytes: Long? = null,
    val etaSeconds: Long? = null,
    val message: String? = null,
    val requestedBy: String? = null,
    val requestedAtMs: Long? = null,
    val updatedAtMs: Long? = null,
)

@Immutable
data class DownloadsSnapshot(
    val updatedAtMs: Long?,
    val items: List<DownloadItem>,
    val warnings: List<String> = emptyList(),
)

/** Lenient parse: items with an unknown state or kind, or without an id or title, are dropped. */
fun parseDownloads(body: String): DownloadsSnapshot =
    parseDownloadsObject(PlexJson.parseToJsonElement(body).jsonObject)

@OptIn(ExperimentalSerializationApi::class)
fun parseDownloads(stream: InputStream): DownloadsSnapshot =
    parseDownloadsObject(PlexJson.decodeFromStream<JsonElement>(stream).jsonObject)

private fun parseDownloadsObject(root: JsonObject): DownloadsSnapshot {
    val items = (root["items"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(::parseDownloadItem) }
        .distinctBy { it.id }
    val warnings = (root["warnings"] as? JsonArray).orEmpty().mapNotNull { it.string() }
    return DownloadsSnapshot(
        updatedAtMs = parseIsoMs(root["updatedAt"].string()),
        items = items,
        warnings = warnings,
    )
}

private fun parseDownloadItem(o: JsonObject): DownloadItem? {
    val id = o["id"].string()?.takeIf { it.isNotBlank() } ?: return null
    val title = o["title"].string()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val kind = DownloadKind.fromWire(o["kind"].string()) ?: return null
    val state = DownloadState.fromWire(o["state"].string()) ?: return null
    val guids = o["guids"] as? JsonObject
    return DownloadItem(
        id = id,
        kind = kind,
        title = title,
        state = state,
        year = o["year"].long()?.toInt(),
        season = o["season"].long()?.toInt(),
        episode = o["episode"].long()?.toInt(),
        episodeTitle = o["episodeTitle"].string()?.trim()?.takeIf { it.isNotEmpty() },
        tmdb = guids?.get("tmdb").long(),
        tvdb = guids?.get("tvdb").long(),
        imdb = guids?.get("imdb").string(),
        progress = (o["progress"] as? JsonPrimitive)?.doubleOrNull?.let { Math.round(it).toInt().coerceIn(0, 100) },
        sizeBytes = o["sizeBytes"].long(),
        sizeLeftBytes = o["sizeLeftBytes"].long(),
        etaSeconds = o["etaSeconds"].long()?.takeIf { it >= 0 },
        message = o["message"].string()?.trim()?.takeIf { it.isNotEmpty() },
        requestedBy = o["requestedBy"].string()?.trim()?.takeIf { it.isNotEmpty() },
        requestedAtMs = parseIsoMs(o["requestedAt"].string()),
        updatedAtMs = parseIsoMs(o["updatedAt"].string()),
    )
}

private fun JsonElement?.string(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

private fun JsonElement?.long(): Long? {
    val p = this as? JsonPrimitive ?: return null
    return p.longOrNull ?: p.doubleOrNull?.toLong()
}

internal fun parseIsoMs(value: String?): Long? =
    value?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }

// ---- Grouping and order ----

/** Ready and failed titles count as recent for 48 hours. */
const val DOWNLOADS_RECENT_MS = 48L * 60L * 60L * 1_000L

enum class DownloadGroup {
    /** Downloading, paused or queued. */
    ACTIVE,
    /** Download done, being moved into Plex. */
    MOVING,
    READY,
    FAILED,
    /** Searching or waiting for approval: collapsed on the Downloads screen. */
    LOOKING,
}

val DownloadState.group: DownloadGroup
    get() = when (this) {
        DownloadState.DOWNLOADING, DownloadState.PAUSED, DownloadState.QUEUED -> DownloadGroup.ACTIVE
        DownloadState.IMPORTING -> DownloadGroup.MOVING
        DownloadState.READY -> DownloadGroup.READY
        DownloadState.FAILED -> DownloadGroup.FAILED
        DownloadState.SEARCHING, DownloadState.REQUESTED -> DownloadGroup.LOOKING
    }

private val DownloadState.rank: Int
    get() = when (this) {
        DownloadState.DOWNLOADING -> 0
        DownloadState.PAUSED -> 1
        DownloadState.QUEUED -> 2
        DownloadState.IMPORTING -> 3
        DownloadState.READY -> 4
        DownloadState.FAILED -> 5
        DownloadState.SEARCHING -> 6
        DownloadState.REQUESTED -> 7
    }

/**
 * When this item last changed, if the relay knows. Queue items carry the poll time as their
 * updatedAt, which says nothing about age, so the request time stands in for them.
 */
fun DownloadItem.eventTimeMs(snapshotUpdatedAtMs: Long?): Long? =
    updatedAtMs?.takeIf { it != snapshotUpdatedAtMs } ?: requestedAtMs

fun DownloadItem.isRecent(snapshotUpdatedAtMs: Long?, nowMs: Long): Boolean {
    val at = eventTimeMs(snapshotUpdatedAtMs) ?: return false
    return nowMs - at <= DOWNLOADS_RECENT_MS
}

private fun downloadComparator(snapshotUpdatedAtMs: Long?): Comparator<DownloadItem> =
    compareBy<DownloadItem> { it.state.rank }
        // Newest first among ready and failed titles; the rest stay in title order.
        .thenByDescending { item ->
            val dated = item.state == DownloadState.READY || item.state == DownloadState.FAILED
            (if (dated) item.eventTimeMs(snapshotUpdatedAtMs) else null) ?: Long.MIN_VALUE
        }
        .thenBy { it.title.lowercase(Locale.ROOT) }
        .thenBy { it.season ?: -1 }
        .thenBy { it.episode ?: -1 }
        .thenBy { it.id }

private val HomeGroupOrder = listOf(
    DownloadGroup.ACTIVE,
    DownloadGroup.MOVING,
    DownloadGroup.READY,
    DownloadGroup.LOOKING,
    DownloadGroup.FAILED,
)

/**
 * Home "Downloading" row: only the viewer's own titles. Downloading, paused or queued first, then
 * moving to Plex, ready (48 h), searching or waiting for approval, then failed (48 h).
 * Everyone else's titles live on the Downloads tab only.
 */
fun homeDownloads(snapshot: DownloadsSnapshot, isYours: (DownloadItem) -> Boolean, nowMs: Long): List<DownloadItem> =
    snapshot.items
        .filter { item ->
            isYours(item) && when (item.state.group) {
                DownloadGroup.READY, DownloadGroup.FAILED -> item.isRecent(snapshot.updatedAtMs, nowMs)
                else -> true
            }
        }
        .sortedWith(
            compareBy<DownloadItem> { HomeGroupOrder.indexOf(it.state.group) }
                .then(downloadComparator(snapshot.updatedAtMs)),
        )

@Immutable
data class DownloadGroupItems(val group: DownloadGroup, val items: List<DownloadItem>)

@Immutable
data class DownloadSection(val yours: Boolean, val groups: List<DownloadGroupItems>) {
    val count: Int get() = groups.sumOf { it.items.size }
}

private val ScreenGroupOrder = listOf(
    DownloadGroup.ACTIVE,
    DownloadGroup.MOVING,
    DownloadGroup.READY,
    DownloadGroup.FAILED,
    DownloadGroup.LOOKING,
)

/**
 * Downloads screen: Yours, then Everyone else. Inside each: downloading, moving, ready (48 h),
 * failed, then the collapsed "Still looking" group. Empty sections and groups are left out.
 */
fun downloadSections(snapshot: DownloadsSnapshot, isYours: (DownloadItem) -> Boolean, nowMs: Long): List<DownloadSection> {
    val comparator = downloadComparator(snapshot.updatedAtMs)
    val visible = snapshot.items.filter { it.state != DownloadState.READY || it.isRecent(snapshot.updatedAtMs, nowMs) }
    val (mine, others) = visible.partition(isYours)
    return listOf(true to mine, false to others).mapNotNull { (yours, items) ->
        val byGroup = items.groupBy { it.state.group }
        val groups = ScreenGroupOrder.mapNotNull { group ->
            byGroup[group]?.sortedWith(comparator)?.let { DownloadGroupItems(group, it) }
        }
        if (groups.isEmpty()) null else DownloadSection(yours, groups)
    }
}

// ---- Matching titles to the viewer and to Plex ----

/** Lowercase letters and digits only, words split by single spaces. */
fun normalizeDownloadTitle(title: String): String =
    title.lowercase(Locale.ROOT)
        .replace("&", " and ")
        .split(NON_WORD)
        .filter { it.isNotEmpty() }
        .joinToString(" ")

private fun yearsMatch(a: Int?, b: Int?): Boolean = a == null || b == null || kotlin.math.abs(a - b) <= 1

private fun MediaItem.isShowLike(): Boolean =
    type.equals("show", ignoreCase = true) || isSeason || isEpisode

/** True when [item] is the same movie or show as this download (title, kind, year within one). */
fun DownloadItem.matches(item: MediaItem): Boolean {
    if (kind.isShow != item.isShowLike()) return false
    val name = if (item.isEpisode || item.isSeason) item.showTitle ?: item.title else item.title
    return normalizeDownloadTitle(name) == normalizeDownloadTitle(title) && yearsMatch(year, item.year)
}

private data class WatchlistTitleKey(val isShow: Boolean, val normalizedTitle: String)

/** Who is looking: their Plex names, and their watchlist (pre-indexed for O(1) ownership checks). */
@Immutable
data class DownloadViewer(
    val names: Set<String> = emptySet(),
    val watchlist: List<MediaItem> = emptyList(),
) {
    // Pre-index normalized (isShow, title) -> set of watchlist years (null indicates undated match).
    private val watchlistIndex: Map<WatchlistTitleKey, Set<Int?>> = if (watchlist.isEmpty()) {
        emptyMap()
    } else {
        HashMap<WatchlistTitleKey, MutableSet<Int?>>(watchlist.size).apply {
            for (item in watchlist) {
                val name = if (item.isEpisode || item.isSeason) item.showTitle ?: item.title else item.title
                val key = WatchlistTitleKey(item.isShowLike(), normalizeDownloadTitle(name))
                getOrPut(key) { HashSet(2) }.add(item.year)
            }
        }
    }

    fun owns(item: DownloadItem): Boolean {
        val by = item.requestedBy?.lowercase(Locale.ROOT)
        if (by != null && by in names) return true
        if (watchlistIndex.isEmpty()) return false
        val years = watchlistIndex[WatchlistTitleKey(item.kind.isShow, normalizeDownloadTitle(item.title))]
            ?: return false
        val year = item.year
        if (year == null || null in years) return true
        return year in years || (year - 1) in years || (year + 1) in years
    }

    companion object {
        fun of(identity: PlexIdentity?, watchlist: List<MediaItem>): DownloadViewer = DownloadViewer(
            names = listOfNotNull(identity?.username, identity?.title)
                .map { it.trim().lowercase(Locale.ROOT) }
                .filter { it.isNotEmpty() }
                .toSet(),
            watchlist = watchlist,
        )
    }
}

/** Best Plex match for a download among search results: exact title and kind, year within one. */
fun bestDownloadMatch(item: DownloadItem, candidates: List<MediaItem>): MediaItem? {
    val matches = candidates.filter { item.matches(it) }
    return matches.firstOrNull { it.isInLibrary } ?: matches.firstOrNull()
}

/** Key shared by every download of the same movie or show, for artwork lookups. */
val DownloadItem.titleKey: String
    get() = when {
        tmdb != null && !kind.isShow -> "movie:tmdb:$tmdb"
        tvdb != null && kind.isShow -> "show:tvdb:$tvdb"
        tmdb != null -> "show:tmdb:$tmdb"
        else -> "${if (kind.isShow) "show" else "movie"}:${normalizeDownloadTitle(title)}:${year ?: ""}"
    }
