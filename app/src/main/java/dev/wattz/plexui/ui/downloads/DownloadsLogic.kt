package dev.wattz.plexui.ui.downloads

import dev.wattz.plexui.data.DownloadGroup
import dev.wattz.plexui.data.DownloadItem
import dev.wattz.plexui.data.DownloadKind
import dev.wattz.plexui.data.DownloadState
import dev.wattz.plexui.data.DownloadsResult
import dev.wattz.plexui.data.MediaAvailability
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.RetryOutcome
import dev.wattz.plexui.ui.kit.Vocabulary
import dev.wattz.plexui.ui.kit.formatDownloadingLine
import dev.wattz.plexui.ui.kit.formatEpisodeCode
import dev.wattz.plexui.ui.kit.formatFailedLine
import dev.wattz.plexui.ui.kit.formatPausedLine
import dev.wattz.plexui.ui.kit.formatSeasonName
import dev.wattz.plexui.ui.kit.formatStalledLine

/** The one line under a download card, e.g. "Downloading 42%, about 12 min left". */
fun downloadStateLine(item: DownloadItem): String = when (item.state) {
    DownloadState.DOWNLOADING ->
        if (item.message != null) formatStalledLine(item.progress) else formatDownloadingLine(item.progress, item.etaSeconds)
    DownloadState.PAUSED -> formatPausedLine(item.progress)
    DownloadState.QUEUED -> Vocabulary.DOWNLOAD_QUEUED
    DownloadState.IMPORTING -> Vocabulary.DOWNLOAD_MOVING
    DownloadState.REQUESTED -> Vocabulary.DOWNLOAD_WAITING_APPROVAL
    DownloadState.SEARCHING -> Vocabulary.DOWNLOAD_SEARCHING
    DownloadState.FAILED -> formatFailedLine(item.message)
    DownloadState.READY -> Vocabulary.DOWNLOAD_READY
}

/** Pill on the poster for shows: "S3 E7" or "Season 1". Movies have none. */
fun downloadBadge(item: DownloadItem): String? = when (item.kind) {
    DownloadKind.MOVIE -> null
    DownloadKind.EPISODE -> formatEpisodeCode(item.season, item.episode)
    DownloadKind.SEASON -> item.season?.let(::formatSeasonName)
}

/** Thin bar on the card while a file is moving bytes (or paused part way). */
fun downloadProgressFraction(item: DownloadItem): Float = when (item.state) {
    DownloadState.DOWNLOADING, DownloadState.PAUSED -> ((item.progress ?: 0) / 100f).coerceIn(0f, 1f)
    else -> 0f
}

fun downloadGroupTitle(group: DownloadGroup, count: Int): String = when (group) {
    DownloadGroup.ACTIVE -> Vocabulary.DOWNLOADS_GROUP_ACTIVE
    DownloadGroup.MOVING -> Vocabulary.DOWNLOADS_GROUP_MOVING
    DownloadGroup.READY -> Vocabulary.DOWNLOADS_GROUP_READY
    DownloadGroup.FAILED -> Vocabulary.DOWNLOADS_GROUP_FAILED
    DownloadGroup.LOOKING -> Vocabulary.downloadsStillLooking(count)
}

/** Message the screen shows instead of (or above) the list. Null when the list speaks for itself. */
fun downloadsMessage(result: DownloadsResult?, hasItems: Boolean): String? = when (result) {
    null -> null
    DownloadsResult.Away -> Vocabulary.DOWNLOADS_HOME_NETWORK
    DownloadsResult.Unauthorized -> Vocabulary.DOWNLOADS_NOT_ALLOWED
    DownloadsResult.Unavailable -> Vocabulary.DOWNLOADS_UNAVAILABLE
    is DownloadsResult.Loaded -> if (hasItems) null else Vocabulary.DOWNLOADS_EMPTY
}

/**
 * Where a card opens: ready titles open their server page, the rest open the title page.
 * Null when no Plex match is known yet.
 */
fun downloadOpenTarget(item: DownloadItem, match: MediaItem?): MediaItem? {
    match ?: return null
    if (item.state == DownloadState.READY) return match
    return if (match.discoverRatingKey != null) match.copy(availability = MediaAvailability.NotInLibrary) else match
}

const val DOWNLOADS_SEE_ALL_KEY = "see_all"

/** Focus keys for the Home row: one per download, then the "See all" card. */
fun downloadsRowKeys(rowId: String, items: List<DownloadItem>): List<String> =
    items.map { "${rowId}_${it.id}" } + "${rowId}_$DOWNLOADS_SEE_ALL_KEY"

/**
 * What OK does on a W12 line: a show group opens or closes, or offers Try again for all its failed
 * episodes or Open when it has any; a failed title offers Try again or Open title; anything else
 * opens the title.
 */
enum class DownloadOkAction { Toggle, Choose, ChooseGroup, Open }

fun downloadOkAction(item: DownloadItem, grouped: Boolean, failedInGroup: Int = 0): DownloadOkAction = when {
    grouped -> if (failedInGroup > 0) DownloadOkAction.ChooseGroup else DownloadOkAction.Toggle
    item.state == DownloadState.FAILED -> DownloadOkAction.Choose
    else -> DownloadOkAction.Open
}

/** The failed items of a group row: what "Try again" sends in one call. */
fun failedItems(items: List<DownloadItem>): List<DownloadItem> = items.filter { it.state == DownloadState.FAILED }

/** "Try again (12 episodes)" for a group's failed items. */
fun tryAgainAllLabel(failed: List<DownloadItem>): String {
    val n = failed.size
    val what = when {
        failed.all { it.kind == DownloadKind.EPISODE } -> DownloadsCopy.episodes(n)
        failed.all { it.kind == DownloadKind.SEASON } -> DownloadsCopy.seasons(n)
        else -> DownloadsCopy.downloads(n)
    }
    return DownloadsCopy.tryAgainAll(what)
}

/** The row's status while a Try again call runs. */
val RetryingStatus = DownloadStatus(DownloadsCopy.TRYING_AGAIN, tone = ListTone.Waiting)

/** Toast after a Try again call. [count] is how many the relay started, for a whole show. */
fun retryToast(outcome: RetryOutcome, count: Int? = null): String = when (outcome) {
    RetryOutcome.Started -> if (count != null && count > 1) DownloadsCopy.retryStartedMany(count) else DownloadsCopy.RETRY_STARTED
    RetryOutcome.Busy -> DownloadsCopy.RETRY_BUSY
    RetryOutcome.Failed -> DownloadsCopy.RETRY_FAILED
}
