package dev.wattz.plexui

import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.TweenSpec
import dev.wattz.plexui.ui.KeyRepeatPacer
import dev.wattz.plexui.ui.components.DpadHold
import dev.wattz.plexui.ui.components.RowPivotBringIntoViewSpec
import dev.wattz.plexui.ui.pageFadeSpec
import dev.wattz.plexui.ui.theme.FocusKind
import dev.wattz.plexui.ui.theme.PerformanceTier
import dev.wattz.plexui.ui.theme.PlexMotion
import dev.wattz.plexui.ui.theme.backdropDimensions
import dev.wattz.plexui.ui.theme.plexFocusMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LowSpecMotionPerfTest {
    @Test
    fun performanceTierExposesStandardAndLowSpec() {
        assertEquals(listOf(PerformanceTier.Standard, PerformanceTier.LowSpec), PerformanceTier.entries)
    }

    @Test
    fun pageFadeSpecAdaptsBetweenStandardAndLowSpec() {
        val standardPushEnter = pageFadeSpec(enter = true, pop = false, skip = false, lowSpec = false) as TweenSpec
        assertEquals(PlexMotion.Page, standardPushEnter.durationMillis)
        assertEquals(0, standardPushEnter.delay)
        assertTrue(pageFadeSpec(enter = false, pop = false, skip = false, lowSpec = false) is SnapSpec)
        val standardPopEnter = pageFadeSpec(enter = true, pop = true, skip = false, lowSpec = false) as TweenSpec
        assertEquals(70, standardPopEnter.durationMillis)
        assertTrue(pageFadeSpec(enter = false, pop = true, skip = false, lowSpec = false) is SnapSpec)

        val lowSpecPushEnter = pageFadeSpec(enter = true, pop = false, skip = false, lowSpec = true) as TweenSpec
        assertEquals(75, lowSpecPushEnter.durationMillis)
        assertEquals(0, lowSpecPushEnter.delay)
        assertTrue(pageFadeSpec(enter = false, pop = false, skip = false, lowSpec = true) is SnapSpec)
        // LowSpec Back cuts straight to the warm previous screen with zero fade frames.
        assertTrue(pageFadeSpec(enter = true, pop = true, skip = false, lowSpec = true) is SnapSpec)
        assertTrue(pageFadeSpec(enter = false, pop = true, skip = false, lowSpec = true) is SnapSpec)
        assertTrue(pageFadeSpec(enter = true, pop = false, skip = true, lowSpec = true) is SnapSpec)
    }

    @Test
    fun focusMotionSnapsOnLowSpecUnfocusAndHeldDpad() {
        fun assertMotion(expectedScale: Float, expectedMs: Int, actual: Pair<Float, Int>) {
            assertEquals(expectedScale, actual.first, 0.0001f)
            assertEquals(expectedMs, actual.second)
        }

        // Standard focus / unfocus / press use cached snappy durations.
        assertMotion(1.04f, PlexMotion.Focus, plexFocusMotion(FocusKind.Card, focused = true, pressed = false, reducedMotion = false))
        assertMotion(1f, PlexMotion.Focus, plexFocusMotion(FocusKind.Card, focused = false, pressed = false, reducedMotion = false))
        assertMotion(1f, PlexMotion.Press, plexFocusMotion(FocusKind.Card, focused = true, pressed = true, reducedMotion = false))

        // LowSpec snaps unfocus to 0 ms while preserving focused scale-in.
        assertMotion(
            1.04f,
            PlexMotion.Focus,
            plexFocusMotion(FocusKind.Card, focused = true, pressed = false, reducedMotion = false, lowSpec = true),
        )
        assertMotion(
            1f,
            0,
            plexFocusMotion(FocusKind.Card, focused = false, pressed = false, reducedMotion = false, lowSpec = true),
        )

        // Held D-pad snaps both focus-in and focus-out to 0 ms.
        assertMotion(
            1.04f,
            0,
            plexFocusMotion(FocusKind.Card, focused = true, pressed = false, reducedMotion = false, held = true),
        )
        assertMotion(
            1f,
            0,
            plexFocusMotion(FocusKind.Card, focused = false, pressed = false, reducedMotion = false, held = true),
        )
        assertMotion(
            1f,
            0,
            plexFocusMotion(FocusKind.Card, focused = true, pressed = true, reducedMotion = false, held = true),
        )

        // Reduced motion always stays at 1f with 0 ms.
        assertMotion(
            1f,
            0,
            plexFocusMotion(FocusKind.Key, focused = true, pressed = false, reducedMotion = true, lowSpec = false, held = false),
        )
    }

    @Test
    fun backdropDimensionsScaleDownOnLowSpec() {
        assertEquals(1280 to 720, backdropDimensions(lowSpec = false))
        assertEquals(960 to 540, backdropDimensions(lowSpec = true))
    }

    @Test
    fun keyRepeatPaceIs80MsAndResetClearsWindow() {
        assertEquals(80L, PlexMotion.KeyRepeatPaceMs)
        val pacer = KeyRepeatPacer()
        assertFalse(pacer.shouldConsume(isDpadArrow = true, isKeyDown = true, repeatCount = 0, eventTimeMs = 1_000L))
        assertTrue(pacer.shouldConsume(isDpadArrow = true, isKeyDown = true, repeatCount = 1, eventTimeMs = 1_079L))
        assertFalse(pacer.shouldConsume(isDpadArrow = true, isKeyDown = true, repeatCount = 2, eventTimeMs = 1_080L))
        pacer.reset()
        assertFalse(pacer.shouldConsume(isDpadArrow = true, isKeyDown = true, repeatCount = 1, eventTimeMs = 1_100L))
    }

    @Test
    fun lowSpecRowComfortWindowSkipsScrollInside72Percent() {
        val spec = RowPivotBringIntoViewSpec()
        // Inside [0 .. 720] of a 1000 px container: LowSpec skips scroll, Standard pivots to 300 px.
        assertEquals(0f, spec.calculateScrollDistance(offset = 100f, size = 160f, containerSize = 1000f, useComfortZone = true), 0.001f)
        assertEquals(-200f, spec.calculateScrollDistance(offset = 100f, size = 160f, containerSize = 1000f, useComfortZone = false), 0.001f)
        // Past 720 px trailing edge: LowSpec scrolls to the 30% pivot.
        assertEquals(300f, spec.calculateScrollDistance(offset = 600f, size = 160f, containerSize = 1000f, useComfortZone = true), 0.001f)
    }

    @Test
    fun dpadHoldStateFlowTracksKeyDownAndKeyUp() {
        DpadHold.onKeyUp()
        assertFalse(DpadHold.held.value)
        DpadHold.onKeyDown(repeatCount = 1, eventTimeMs = 5_000L)
        assertTrue(DpadHold.held.value)
        DpadHold.onKeyUp()
        assertFalse(DpadHold.held.value)
    }
}
