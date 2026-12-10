package dev.wattz.plexui.ui.watchlist

import androidx.compose.runtime.Immutable
import dev.wattz.plexui.data.DownloadItem
import dev.wattz.plexui.data.DownloadKind
import dev.wattz.plexui.data.DownloadState
import dev.wattz.plexui.data.MediaAvailability
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.matches
import dev.wattz.plexui.data.normalizeDownloadTitle
import dev.wattz.plexui.ui.downloads.ListTone
import dev.wattz.plexui.ui.downloads.dayLabel
import dev.wattz.plexui.ui.kit.formatTimeLeft
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

/** A title counts as "arrived from your watchlist" for two weeks after it lands on the server. */
internal const val ARRIVED_WINDOW_SECONDS = 14L * 24L * 60L * 60L

/**
 * W12 shelves, in order of usefulness: titles that arrived since you saved them (Ready to watch),
 * titles still coming (On its way, including ones the server could not be checked for), and
 * titles that were already on your server (On your server).
 */
@Immutable
internal data class WatchlistShelves(
    val ready: List<MediaItem> = emptyList(),
    val onItsWay: List<MediaItem> = emptyList(),
    val onServer: List<MediaItem> = emptyList(),
) {
    val total: Int get() = ready.size + onItsWay.size + onServer.size
    val isEmpty: Boolean get() = total == 0

    /** Every card key in shelf order (for focus after a removal). */
    val orderedKeys: List<String>
        get() = (ready + onItsWay + onServer).map(::watchlistCardKey)

    /** First card's key on each shelf, top to bottom. */
    val shelfKeys: List<List<String>>
        get() = listOf(ready, onItsWay, onServer).filter { it.isNotEmpty() }.map { shelf -> shelf.map(::watchlistCardKey) }
}

/** True when this on-server title was added after it was saved, within [ARRIVED_WINDOW_SECONDS]. */
internal fun arrivedFromWatchlist(item: MediaItem, nowEpochSec: Long): Boolean {
    if (item.availability !is MediaAvailability.InLibrary) return false
    val added = item.libraryAddedAt?.takeIf { it > 0L } ?: return false
    if (added > nowEpochSec + 60L || nowEpochSec - added > ARRIVED_WINDOW_SECONDS) return false
    val saved = item.watchlistedAt
    return saved == null || added >= saved
}

/** Splits the sorted groups into W12 shelves. Ready is newest arrival first; the others keep the sort. */
internal fun watchlistShelves(groups: WatchlistGroups, nowEpochSec: Long): WatchlistShelves {
    val (arrived, rest) = groups.ready.partition { arrivedFromWatchlist(it, nowEpochSec) }
    return WatchlistShelves(
        ready = arrived.sortedByDescending { it.libraryAddedAt ?: 0L },
        onItsWay = groups.waiting + groups.unknown,
        onServer = rest,
    )
}

/** "Arrived today", "Arrived Tuesday", "Arrived 3 Dec" on a Ready card. */
internal fun arrivedLine(item: MediaItem, nowEpochSec: Long, zone: ZoneId = ZoneId.systemDefault()): String? {
    val added = item.libraryAddedAt?.takeIf { it > 0L } ?: return null
    return WatchlistCopy.arrived(dayLabel(added * 1_000L, nowEpochSec * 1_000L, zone))
}

/** The two short lines under an On its way poster: a status in its tone, and a quiet detail. */
@Immutable
internal data class WatchlistStatus(
    val label: String,
    val detail: String? = null,
    val tone: ListTone,
    val progress: Float? = null,
)

private fun statusPriority(state: DownloadState): Int = when (state) {
    DownloadState.DOWNLOADING -> 0
    DownloadState.IMPORTING -> 1
    DownloadState.PAUSED -> 2
    DownloadState.QUEUED -> 3
    DownloadState.READY -> 4
    DownloadState.REQUESTED -> 5
    DownloadState.SEARCHING -> 6
    DownloadState.FAILED -> 7
}

/** The download that speaks for this title, if the relay has one. */
internal fun downloadFor(item: MediaItem, downloads: List<DownloadItem>): DownloadItem? =
    downloads.filter { it.matches(item) }.minByOrNull { statusPriority(it.state) }

/**
 * Batch-computes statuses for every On its way card in O(items + downloads) by indexing downloads
 * by `(isShow, normalizedTitle)` once and computing `today` once (safe to run on Dispatchers.Default).
 */
internal fun buildWatchlistStatuses(
    items: List<MediaItem>,
    downloads: List<DownloadItem>,
    nowMs: Long,
    zone: ZoneId = ZoneId.systemDefault(),
): Map<String, WatchlistStatus> {
    if (items.isEmpty()) return emptyMap()
    val downloadsByTitle = if (downloads.isEmpty()) {
        emptyMap()
    } else {
        HashMap<Pair<Boolean, String>, MutableList<DownloadItem>>(downloads.size * 2).apply {
            for (download in downloads) {
                val isShow = download.kind != DownloadKind.MOVIE
                val key = isShow to normalizeDownloadTitle(download.title)
                getOrPut(key) { ArrayList(2) }.add(download)
            }
        }
    }
    val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    val result = HashMap<String, WatchlistStatus>(items.size * 2)
    for (item in items) {
        val best = if (downloadsByTitle.isEmpty()) {
            null
        } else {
            val isShow = item.type.equals("show", ignoreCase = true) || item.isSeason || item.isEpisode
            val name = if (item.isEpisode || item.isSeason) item.showTitle ?: item.title else item.title
            val candidates = downloadsByTitle[isShow to normalizeDownloadTitle(name)]
            candidates?.let { list ->
                var chosen: DownloadItem? = null
                var chosenPriority = Int.MAX_VALUE
                for (candidate in list) {
                    val a = candidate.year
                    val b = item.year
                    if (a == null || b == null || kotlin.math.abs(a - b) <= 1) {
                        val p = statusPriority(candidate.state)
                        if (p < chosenPriority) {
                            chosen = candidate
                            chosenPriority = p
                        }
                    }
                }
                chosen
            }
        }
        result[watchlistCardKey(item)] = watchlistStatusAt(item, best, nowMs, today, zone)
    }
    return result
}

/**
 * Live state of a title still coming, in words: "42%" with "12 min left", "Approval", "Searching",
 * "Not out yet" with its date, "In queue". Without relay data it says it is waiting.
 */
internal fun watchlistStatus(
    item: MediaItem,
    download: DownloadItem?,
    nowMs: Long,
    zone: ZoneId = ZoneId.systemDefault(),
): WatchlistStatus = watchlistStatusAt(
    item = item,
    download = download,
    nowMs = nowMs,
    today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate(),
    zone = zone,
)

private fun watchlistStatusAt(
    item: MediaItem,
    download: DownloadItem?,
    nowMs: Long,
    today: LocalDate,
    zone: ZoneId,
): WatchlistStatus {
    if (download == null) {
        if (item.availability == MediaAvailability.Unknown) {
            return WatchlistStatus(WatchlistCopy.CHECKING, WatchlistCopy.YOUR_SERVER, ListTone.Waiting)
        }
        releaseDate(item)?.takeIf { it.isAfter(today) }?.let {
            val date = "${it.dayOfMonth} ${it.month.getDisplayName(TextStyle.SHORT, Locale.UK)}"
            return WatchlistStatus(WatchlistCopy.NOT_OUT_YET, WatchlistCopy.out(date), ListTone.Waiting)
        }
        return WatchlistStatus(WatchlistCopy.WAITING, WatchlistCopy.NOT_FOUND_YET, ListTone.Waiting)
    }
    val percent = (download.progress ?: 0).coerceIn(0, 100)
    return when (download.state) {
        DownloadState.DOWNLOADING -> if (download.message != null) {
            WatchlistStatus(WatchlistCopy.STALLED, WatchlistCopy.at(percent), ListTone.Waiting, percent / 100f)
        } else {
            WatchlistStatus("$percent%", eta(download.etaSeconds), ListTone.Progress, percent / 100f)
        }
        DownloadState.PAUSED -> WatchlistStatus(WatchlistCopy.PAUSED, WatchlistCopy.at(percent), ListTone.Waiting, percent / 100f)
        DownloadState.QUEUED -> WatchlistStatus(WatchlistCopy.IN_QUEUE, null, ListTone.Waiting)
        DownloadState.IMPORTING -> WatchlistStatus(WatchlistCopy.MOVING, WatchlistCopy.TO_PLEX, ListTone.Progress)
        DownloadState.READY -> WatchlistStatus(WatchlistCopy.ARRIVING, WatchlistCopy.ALMOST_HERE, ListTone.Ready)
        DownloadState.REQUESTED -> WatchlistStatus(
            WatchlistCopy.APPROVAL,
            download.requestedAtMs?.let { WatchlistCopy.asked(dayLabel(it, nowMs, zone)) },
            ListTone.Waiting,
        )
        DownloadState.SEARCHING -> WatchlistStatus(WatchlistCopy.SEARCHING, WatchlistCopy.NO_COPY_YET, ListTone.Waiting)
        DownloadState.FAILED -> WatchlistStatus(WatchlistCopy.FAILED, download.message, ListTone.Failed)
    }
}

private fun eta(etaSeconds: Long?): String? = when {
    etaSeconds == null || etaSeconds <= 0L -> null
    etaSeconds < 60L -> WatchlistCopy.UNDER_A_MINUTE
    else -> formatTimeLeft(etaSeconds * 1_000L)
}

private fun releaseDate(item: MediaItem): LocalDate? =
    item.originallyAvailableAt?.take(10)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
