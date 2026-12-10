package dev.wattz.plexui.ui.downloads

import androidx.compose.runtime.Immutable
import dev.wattz.plexui.data.DownloadGroup
import dev.wattz.plexui.data.DownloadItem
import dev.wattz.plexui.data.DownloadKind
import dev.wattz.plexui.data.DownloadSection
import dev.wattz.plexui.data.DownloadState
import dev.wattz.plexui.data.titleKey
import dev.wattz.plexui.ui.kit.Vocabulary
import dev.wattz.plexui.ui.kit.formatEpisodeCode
import dev.wattz.plexui.ui.kit.formatSeasonName
import dev.wattz.plexui.ui.kit.formatTimeLeft
import java.time.Instant
import java.time.ZoneId
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Status meaning in W12 lists: coral while bytes move, amber waiting, cream ready, soft red failed. */
enum class ListTone { Progress, Waiting, Ready, Failed }

/** The status words of one download, split for the row's right column (W12). */
@Immutable
data class DownloadStatus(
    val label: String,
    val extra: String? = null,
    val tone: ListTone,
    /** 0..1 while bytes move (or paused part way); null hides the bar. */
    val progress: Float? = null,
)

fun downloadStatus(item: DownloadItem): DownloadStatus {
    val percent = (item.progress ?: 0).coerceIn(0, 100)
    val fraction = percent / 100f
    return when (item.state) {
        DownloadState.DOWNLOADING -> if (item.message != null) {
            DownloadStatus("Stalled at $percent%", tone = ListTone.Waiting, progress = fraction)
        } else {
            DownloadStatus("Downloading $percent%", etaLine(item.etaSeconds), ListTone.Progress, fraction)
        }
        DownloadState.PAUSED -> DownloadStatus("Paused at $percent%", tone = ListTone.Waiting, progress = fraction)
        DownloadState.QUEUED -> DownloadStatus(Vocabulary.DOWNLOAD_QUEUED, tone = ListTone.Waiting)
        DownloadState.IMPORTING -> DownloadStatus(
            Vocabulary.DOWNLOAD_MOVING,
            item.progress?.let { "$percent%" },
            ListTone.Progress,
            item.progress?.let { fraction },
        )
        DownloadState.REQUESTED -> DownloadStatus(Vocabulary.DOWNLOAD_WAITING_APPROVAL, tone = ListTone.Waiting)
        DownloadState.SEARCHING -> DownloadStatus(Vocabulary.DOWNLOAD_SEARCHING, tone = ListTone.Waiting)
        DownloadState.READY -> DownloadStatus(Vocabulary.DOWNLOAD_READY, tone = ListTone.Ready)
        DownloadState.FAILED -> DownloadStatus(item.message ?: DownloadsCopy.DOWNLOAD_FAILED, tone = ListTone.Failed)
    }
}

private fun etaLine(etaSeconds: Long?): String? = when {
    etaSeconds == null || etaSeconds <= 0L -> null
    etaSeconds < 60L -> DownloadsCopy.LESS_THAN_A_MINUTE
    else -> formatTimeLeft(etaSeconds * 1_000L)?.let { "about $it" }
}

/** "today", "yesterday", a weekday within the week, else "3 Dec". */
fun dayLabel(atMs: Long, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    val day = Instant.ofEpochMilli(atMs).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    val days = ChronoUnit.DAYS.between(day, today)
    return when {
        days == 0L -> "today"
        days == 1L -> "yesterday"
        days in 2L..6L -> day.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.UK)
        else -> "${day.dayOfMonth} ${day.month.getDisplayName(TextStyle.SHORT, Locale.UK)}"
    }
}

/**
 * One W12 row: a film, or one show's downloads in the same state group ("6 episodes"). [items] keep
 * the screen order; the first one leads (its status and artwork stand for the row).
 */
@Immutable
data class DownloadRow(
    val key: String,
    val yours: Boolean,
    val group: DownloadGroup,
    val titleKey: String,
    val items: List<DownloadItem>,
) {
    val lead: DownloadItem get() = items.first()
    val grouped: Boolean get() = items.size > 1
}

private fun sectionPrefix(yours: Boolean) = if (yours) "yours" else "others"

/** Rows for a section's groups: one per title and state group, in the section's order. */
fun downloadRows(section: DownloadSection): List<DownloadRow> {
    val prefix = sectionPrefix(section.yours)
    return section.groups.flatMap { group ->
        group.items.groupBy { it.titleKey }.map { (titleKey, items) ->
            DownloadRow("$prefix:$titleKey:${group.group.name.lowercase()}", section.yours, group.group, titleKey, items)
        }
    }
}

/**
 * Keeps rows where they were while the screen is open (W12: rows never move under the remote).
 * A row keeps its old place by key, or the place of the same title's old row (its state changed);
 * new rows follow in their own order. [previousKeys] empty means first load: the given order wins.
 */
fun keepRowOrder(previousKeys: List<String>, rows: List<DownloadRow>): List<DownloadRow> {
    if (previousKeys.isEmpty() || rows.size <= 1) return rows
    val exactIndex = HashMap<String, Int>(previousKeys.size * 2)
    val titleIndex = HashMap<String, Int>(previousKeys.size * 2)
    previousKeys.forEachIndexed { idx, key ->
        if (key !in exactIndex) exactIndex[key] = idx
        val lastColon = key.lastIndexOf(':')
        if (lastColon > 0) {
            val prefix = key.substring(0, lastColon + 1)
            if (prefix !in titleIndex) titleIndex[prefix] = idx
        }
    }
    fun place(row: DownloadRow): Int {
        exactIndex[row.key]?.let { return it }
        val sameTitle = "${sectionPrefix(row.yours)}:${row.titleKey}:"
        return titleIndex[sameTitle] ?: Int.MAX_VALUE
    }
    // sortedBy is stable, so new rows keep their relative order at the end.
    return rows.sortedBy(::place)
}

/** Counts for the summary chips (W12 f3): downloads, not rows. Zero counts are left out. */
@Immutable
data class DownloadsSummaryChip(val count: Int, val label: String, val tone: ListTone)

fun downloadsSummary(sections: List<DownloadSection>): List<DownloadsSummaryChip> {
    val counts = sections.flatMap { it.groups }.groupBy({ it.group }, { it.items.size }).mapValues { it.value.sum() }
    return listOf(
        DownloadsSummaryChip(counts[DownloadGroup.ACTIVE] ?: 0, DownloadsCopy.SUMMARY_DOWNLOADING, ListTone.Progress),
        DownloadsSummaryChip(counts[DownloadGroup.MOVING] ?: 0, DownloadsCopy.SUMMARY_MOVING, ListTone.Progress),
        DownloadsSummaryChip(counts[DownloadGroup.READY] ?: 0, DownloadsCopy.SUMMARY_READY, ListTone.Ready),
        DownloadsSummaryChip(counts[DownloadGroup.FAILED] ?: 0, DownloadsCopy.SUMMARY_FAILED, ListTone.Failed),
        DownloadsSummaryChip(counts[DownloadGroup.LOOKING] ?: 0, DownloadsCopy.SUMMARY_LOOKING, ListTone.Waiting),
    ).filter { it.count > 0 }
}

/** Grey text after the title: "2025 · Movie", "S2 E7", "Season 1", or "6 episodes" for a group. */
fun downloadRowMeta(row: DownloadRow): String? {
    if (row.grouped) {
        val n = row.items.size
        return when {
            row.items.all { it.kind == DownloadKind.EPISODE } -> DownloadsCopy.episodes(n)
            row.items.all { it.kind == DownloadKind.SEASON } -> DownloadsCopy.seasons(n)
            else -> DownloadsCopy.downloads(n)
        }
    }
    val item = row.lead
    return when (item.kind) {
        DownloadKind.MOVIE -> listOfNotNull(item.year?.toString(), DownloadsCopy.MOVIE).joinToString(" · ")
        DownloadKind.EPISODE -> formatEpisodeCode(item.season, item.episode)
        DownloadKind.SEASON -> item.season?.let(::formatSeasonName)
    }
}

/**
 * The quieter second line. A group lists its episodes ("S1 E3, E4, E9 and 6 more"); one episode
 * shows its name; your own single title says when you asked for it.
 */
fun downloadRowDetail(row: DownloadRow, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): String? {
    if (row.grouped) return episodeList(row.items)
    val item = row.lead
    item.episodeTitle?.let { return it }
    if (row.yours) item.requestedAtMs?.let { return DownloadsCopy.requested(dayLabel(it, nowMs, zone)) }
    return null
}

private const val LIST_ALL_UP_TO = 6
private const val LIST_FIRST = 3

/** "S1 E3, E4, E9" (the season is said once per run), else "S5 E1, S3 E8, S3 E10 and 6 more". */
internal fun episodeList(items: List<DownloadItem>): String {
    val shown = if (items.size <= LIST_ALL_UP_TO) items else items.take(LIST_FIRST)
    var lastSeason: Int? = null
    val codes = shown.mapNotNull { item ->
        val code = when (item.kind) {
            DownloadKind.SEASON -> item.season?.let(::formatSeasonName)
            else -> if (item.season != null && item.season == lastSeason && item.episode != null) {
                "E${item.episode}"
            } else {
                formatEpisodeCode(item.season, item.episode)
            }
        }
        lastSeason = if (item.kind == DownloadKind.EPISODE) item.season else null
        code
    }
    val more = items.size - shown.size
    val joined = codes.joinToString(", ")
    return if (more > 0) "$joined ${DownloadsCopy.andMore(more)}" else joined
}

/** A child line under an opened group: "S5 E1 · Live Free or Die". */
fun downloadChildTitle(item: DownloadItem): String {
    val code = when (item.kind) {
        DownloadKind.MOVIE -> item.year?.toString()
        DownloadKind.EPISODE -> formatEpisodeCode(item.season, item.episode)
        DownloadKind.SEASON -> item.season?.let(::formatSeasonName)
    }
    return listOfNotNull(code, item.episodeTitle).joinToString(" · ").ifEmpty { item.title }
}

/** One line of the Downloads list. Only [Row], [Child] and [Looking] take focus. */
@Immutable
sealed interface DownloadsEntry {
    val key: String

    @Immutable
    data class Section(override val key: String, val title: String, val count: Int) : DownloadsEntry
    @Immutable
    data class FailedHeader(override val key: String, val count: Int, val titles: Int) : DownloadsEntry
    @Immutable
    data class Row(override val key: String, val row: DownloadRow, val expanded: Boolean) : DownloadsEntry
    @Immutable
    data class Child(override val key: String, val item: DownloadItem, val parentKey: String) : DownloadsEntry

    /** "Still looking (N)" for everyone else's searching and requested titles, collapsed by default. */
    @Immutable
    data class Looking(override val key: String, val count: Int, val expanded: Boolean) : DownloadsEntry
}

const val LOOKING_KEY = "others:looking"

/**
 * Flattens the sections into list lines. Yours shows every row (your own requests are few and all
 * matter). Everyone else's searching and requested titles sit under one "Still looking" line. The
 * Failed group gets a header with its count. [order] is the remembered row order (see [keepRowOrder]).
 */
fun downloadsEntries(
    sections: List<DownloadSection>,
    order: List<String>,
    expandedRows: Set<String>,
    lookingExpanded: Boolean,
): List<DownloadsEntry> = buildList {
    for (section in sections) {
        val rows = keepRowOrder(order, downloadRows(section))
        val prefix = sectionPrefix(section.yours)
        add(
            DownloadsEntry.Section(
                "section:$prefix",
                if (section.yours) Vocabulary.DOWNLOADS_YOURS else Vocabulary.DOWNLOADS_EVERYONE_ELSE,
                section.groups.sumOf { it.items.size },
            ),
        )
        val (looking, listed) = if (section.yours) emptyList<DownloadRow>() to rows
        else rows.partition { it.group == DownloadGroup.LOOKING }
        val failed = listed.filter { it.group == DownloadGroup.FAILED }
        var failedHeaderAdded = false
        for (row in listed) {
            if (row.group == DownloadGroup.FAILED && !failedHeaderAdded) {
                add(DownloadsEntry.FailedHeader("failed:$prefix", failed.sumOf { it.items.size }, failed.size))
                failedHeaderAdded = true
            }
            addRow(row, row.key in expandedRows)
        }
        if (looking.isNotEmpty()) {
            add(DownloadsEntry.Looking(LOOKING_KEY, looking.sumOf { it.items.size }, lookingExpanded))
            if (lookingExpanded) looking.forEach { addRow(it, it.key in expandedRows) }
        }
    }
}

private fun MutableList<DownloadsEntry>.addRow(row: DownloadRow, expanded: Boolean) {
    val open = expanded && row.grouped
    add(DownloadsEntry.Row(row.key, row, open))
    if (open) row.items.forEach { add(DownloadsEntry.Child("${row.key}|${it.id}", it, row.key)) }
}

/** Keys of every row in list order, to remember for [keepRowOrder]. */
fun downloadsRowOrder(entries: List<DownloadsEntry>): List<String> =
    entries.filterIsInstance<DownloadsEntry.Row>().map { it.key }

/** Lines that take focus, in order. */
fun DownloadsEntry.isFocusable(): Boolean =
    this is DownloadsEntry.Row || this is DownloadsEntry.Child || this is DownloadsEntry.Looking

/** Where focus goes when Back closes the open groups: the parent row of a focused child, else itself. */
fun focusAfterCollapse(focusedKey: String?, entries: List<DownloadsEntry>): String? {
    val focused = entries.firstOrNull { it.key == focusedKey }
    return when (focused) {
        is DownloadsEntry.Child -> focused.parentKey
        null -> entries.firstOrNull { it.isFocusable() }?.key
        else -> focused.key
    }
}
