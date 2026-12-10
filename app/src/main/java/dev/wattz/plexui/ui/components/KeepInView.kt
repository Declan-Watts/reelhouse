package dev.wattz.plexui.ui.components

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Scrolls only as far as needed to show the focused item. Compose's TV default instead pins the
 * focused item about 30% down the screen, which pushes page titles off the top.
 */
@OptIn(ExperimentalFoundationApi::class)
val KeepInViewSpec = object : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val trailing = offset + size
        return when {
            offset >= 0f && trailing <= containerSize -> 0f
            offset < 0f || size > containerSize -> offset
            else -> trailing - containerSize
        }
    }
}

/** Disables implicit BringIntoView scrolling when the parent drives vertical or horizontal scroll explicitly. */
@OptIn(ExperimentalFoundationApi::class)
internal val KeepScrollPositionSpec = object : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = 0f
}

/**
 * Horizontal row BringIntoView spec: holds the focused card at a 30% pivot from the leading edge
 * (clamped cleanly at row ends). When [lowSpecDeadZone] is enabled, cards staying inside the
 * leading 72% comfort window produce 0 scroll distance so several D-pad steps cost zero scroll frames.
 * Toggle [suppressed] around programmatic focus restore without recomposing the row.
 */
@OptIn(ExperimentalFoundationApi::class)
internal class RowPivotBringIntoViewSpec(
    private val pivotFraction: Float = 0.30f,
    private val lowSpecDeadZone: Boolean = false,
) : BringIntoViewSpec {
    var suppressed: Boolean = false

    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
        calculateScrollDistance(offset, size, containerSize, useComfortZone = lowSpecDeadZone)

    internal fun calculateScrollDistance(
        offset: Float,
        size: Float,
        containerSize: Float,
        useComfortZone: Boolean,
    ): Float {
        if (suppressed || containerSize <= 0f) return 0f
        if (useComfortZone) {
            val comfortEnd = containerSize * 0.72f
            if (offset >= 0f && offset + size <= comfortEnd) return 0f
        }
        val maxLeading = (containerSize - size).coerceAtLeast(0f)
        val targetLeading = (containerSize * pivotFraction).coerceAtMost(maxLeading)
        return offset - targetLeading
    }
}

/** A card counts as entering under a held key if an arrow repeat arrived this recently (R4-F-9). */
internal const val DpadHoldWindowMs = 250L

/**
 * Tracks D-pad auto-repeat across rows and grids. Cards that enter while a key is held skip their
 * artwork reveal and focus scale animation, and observers can suspend on [held] until release.
 */
internal object DpadHold {
    @Volatile
    private var lastRepeatAtMs = Long.MIN_VALUE

    private val _held = MutableStateFlow(false)
    val held: StateFlow<Boolean> = _held.asStateFlow()

    private val mainHandler: Handler? by lazy {
        runCatching { Looper.getMainLooper()?.let(::Handler) }.getOrNull()
    }
    private val clearHeldRunnable = Runnable {
        if (!isDpadHeldAt(lastRepeatAtMs, runCatching { SystemClock.uptimeMillis() }.getOrDefault(Long.MAX_VALUE))) {
            _held.value = false
        }
    }

    fun onKeyDown(repeatCount: Int, eventTimeMs: Long) {
        if (repeatCount > 0) {
            lastRepeatAtMs = eventTimeMs
            _held.value = true
            mainHandler?.let { handler ->
                handler.removeCallbacks(clearHeldRunnable)
                handler.postDelayed(clearHeldRunnable, DpadHoldWindowMs)
            }
        } else if (!isDpadHeldAt(lastRepeatAtMs, eventTimeMs)) {
            _held.value = false
        }
    }

    fun onKeyUp() {
        lastRepeatAtMs = Long.MIN_VALUE
        mainHandler?.removeCallbacks(clearHeldRunnable)
        _held.value = false
    }

    fun isHeld(nowMs: Long = SystemClock.uptimeMillis()): Boolean {
        val active = isDpadHeldAt(lastRepeatAtMs, nowMs)
        if (!active && _held.value) _held.value = false
        return active
    }
}

internal fun isDpadHeldAt(lastRepeatAtMs: Long, nowMs: Long): Boolean =
    lastRepeatAtMs != Long.MIN_VALUE && nowMs - lastRepeatAtMs in 0 until DpadHoldWindowMs

/** Feeds [DpadHold] from the key events passing through a container (never consumes them). */
internal fun Modifier.trackDpadHold(): Modifier = onPreviewKeyEvent { event ->
    when (event.type) {
        KeyEventType.KeyDown -> {
            DpadHold.onKeyDown(event.nativeKeyEvent.repeatCount, event.nativeKeyEvent.eventTime)
        }
        KeyEventType.KeyUp -> {
            val k = event.key
            if (k == Key.DirectionUp || k == Key.DirectionDown || k == Key.DirectionLeft || k == Key.DirectionRight) {
                DpadHold.onKeyUp()
            }
        }
    }
    false
}
