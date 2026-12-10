package dev.wattz.plexui.ui.player

import dev.wattz.plexui.data.PlexMarker
import dev.wattz.plexui.data.TranscodeDecision
import dev.wattz.plexui.ui.kit.PlaybackModeKind

internal data class ScrubGesture(
    val origin: Long,
    val preview: Long,
    val direction: Int,
    val startedAt: Long,
    val steppedAt: Long,
) {
    fun multiplier(at: Long): Int = when ((at - startedAt) / 1_000) {
        0L -> 1
        1L -> 2
        2L -> 3
        else -> 6
    }
}

internal fun stepScrub(
    previous: ScrubGesture?,
    position: Long,
    duration: Long,
    direction: Int,
    now: Long,
    repeat: Boolean,
): ScrubGesture? {
    if (repeat && previous == null) return null
    if (repeat && previous != null && previous.direction == direction && now - previous.steppedAt < 110) {
        return previous
    }
    val gesture = previous ?: ScrubGesture(position, position, direction, now, now)
    val target = gesture.preview + direction * 10_000 * gesture.multiplier(now)
    return gesture.copy(
        preview = target.coerceIn(0L, duration.takeIf { it > 0 } ?: Long.MAX_VALUE),
        direction = direction,
        steppedAt = now,
    )
}

internal data class PostPlayWindow(val visible: Boolean, val skip: PlexMarker?)

internal fun finalCreditsStartOffset(markers: List<PlexMarker>): Long? {
    var earliest: Long? = null
    for (marker in markers) {
        if (marker.type == "credits" && marker.final && marker.endTimeOffset > marker.startTimeOffset) {
            if (earliest == null || marker.startTimeOffset < earliest) {
                earliest = marker.startTimeOffset
            }
        }
    }
    return earliest
}

internal fun postPlayWindow(
    markers: List<PlexMarker>,
    position: Long,
    episode: Boolean,
    ended: Boolean,
    watchingCredits: Boolean,
    finalCreditsStart: Long? = finalCreditsStartOffset(markers),
): PostPlayWindow {
    val visible = episode && (ended || (!watchingCredits && finalCreditsStart != null &&
        position >= finalCreditsStart))
    val skip = if (visible || ended) {
        null
    } else {
        markers.firstOrNull {
            position in it.startTimeOffset until it.endTimeOffset &&
                (it.type == "intro" || (it.type == "credits" && (!it.final || !episode)))
        }
    }
    return PostPlayWindow(visible, skip)
}

internal fun playbackMode(direct: Boolean, decision: TranscodeDecision?): PlaybackModeKind = when {
    direct -> PlaybackModeKind.DirectPlay
    decision == null -> PlaybackModeKind.Unknown
    decision.streams.any {
        (it.streamType == 1 && it.decision.equals("transcode", true)) ||
            (it.streamType == 3 && it.decision.equals("burn", true))
    } ->
        PlaybackModeKind.ConvertingVideo
    decision.streams.any { it.streamType == 2 && it.decision.equals("transcode", true) } ->
        PlaybackModeKind.ConvertingAudio
    decision.containerDecision.equals("copy", true) ||
        decision.streams.any { it.streamType == 1 && it.decision.equals("copy", true) } ->
        PlaybackModeKind.DirectStream
    else -> PlaybackModeKind.Unknown
}

internal enum class PostPlayCard { Hidden, Waiting, NoNext, Manual, Countdown, StillWatching }

internal fun postPlayCard(
    windowOpen: Boolean,
    nextKnown: Boolean,
    nextResolved: Boolean,
    autoplay: Boolean,
    watchingCredits: Boolean,
    consecutive: Int,
): PostPlayCard = when {
    !windowOpen -> PostPlayCard.Hidden
    !nextKnown && !nextResolved -> PostPlayCard.Waiting
    !nextKnown -> PostPlayCard.NoNext
    !autoplay || watchingCredits -> PostPlayCard.Manual
    consecutive >= 3 -> PostPlayCard.StillWatching
    else -> PostPlayCard.Countdown
}

/** Chapter starts drawn as gaps in the bar: only those within [window] of the playhead (P12). */
internal fun nearChapterBreaks(starts: List<Long>, head: Long, duration: Long, window: Long = 15 * 60_000L): List<Long> =
    if (duration <= 0) emptyList()
    else starts.filter { it in 1 until duration && kotlin.math.abs(it - head) <= window }.distinct().sorted()

/** What sits behind More (P12): everything that is not Audio and subtitles or Next episode. */
internal enum class PlayerMoreItem { CHAPTERS, EPISODES, QUALITY, INFO, START_OVER }

internal fun playerMoreItems(hasChapters: Boolean, hasEpisodes: Boolean): List<PlayerMoreItem> =
    PlayerMoreItem.entries.filter {
        (it != PlayerMoreItem.CHAPTERS || hasChapters) && (it != PlayerMoreItem.EPISODES || hasEpisodes)
    }

/** Play sits at the centre of the row unless the labelled group on the right would overlap it. */
internal fun transportStart(width: Int, centre: Int, right: Int, gap: Int): Int =
    minOf((width - centre) / 2, width - right - gap - centre).coerceAtLeast(0)

/** Left edge of a preview frame that follows the playhead and never leaves the bar. */
internal fun previewStart(fraction: Float, width: Int, frame: Int): Int =
    (width * fraction - frame / 2f).toInt().coerceIn(0, (width - frame).coerceAtLeast(0))
