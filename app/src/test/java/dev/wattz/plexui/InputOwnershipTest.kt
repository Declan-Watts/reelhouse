package dev.wattz.plexui

import dev.wattz.plexui.ui.KeyRepeatPacer
import dev.wattz.plexui.ui.kit.KeyUpReleaseGuard
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InputOwnershipTest {
    @Test
    fun keyRepeatPacerAllowsInitialPressAndLimitsRepeatsTo110Ms() {
        val pacer = KeyRepeatPacer(minIntervalMs = 110L)

        // Non-arrow or key-up events are never consumed.
        assertFalse(pacer.shouldConsume(isDpadArrow = false, isKeyDown = true, repeatCount = 1, eventTimeMs = 100L))
        assertFalse(pacer.shouldConsume(isDpadArrow = true, isKeyDown = false, repeatCount = 1, eventTimeMs = 100L))

        // Initial press passes immediately and sets baseline.
        assertFalse(pacer.shouldConsume(isDpadArrow = true, isKeyDown = true, repeatCount = 0, eventTimeMs = 1_000L))

        // Repeat under 110 ms is consumed.
        assertTrue(pacer.shouldConsume(isDpadArrow = true, isKeyDown = true, repeatCount = 1, eventTimeMs = 1_050L))
        assertTrue(pacer.shouldConsume(isDpadArrow = true, isKeyDown = true, repeatCount = 2, eventTimeMs = 1_109L))

        // Repeat at >= 110 ms passes and resets baseline.
        assertFalse(pacer.shouldConsume(isDpadArrow = true, isKeyDown = true, repeatCount = 3, eventTimeMs = 1_110L))
        assertTrue(pacer.shouldConsume(isDpadArrow = true, isKeyDown = true, repeatCount = 4, eventTimeMs = 1_180L))
        assertFalse(pacer.shouldConsume(isDpadArrow = true, isKeyDown = true, repeatCount = 5, eventTimeMs = 1_220L))

        // Fresh key-down (repeatCount 0) always passes even inside the window.
        assertFalse(pacer.shouldConsume(isDpadArrow = true, isKeyDown = true, repeatCount = 0, eventTimeMs = 1_250L))
    }

    @Test
    fun longPressReleaseGuardConsumesStrayKeyUpOnly() {
        val guard = KeyUpReleaseGuard(consumeInitialUp = true)

        // Non-confirm keys pass through.
        assertFalse(guard.shouldConsume(isConfirmKey = false, isKeyDown = false, isKeyUp = true))

        // First confirm KEY_UP after long-press open is consumed so it cannot activate row 0.
        assertTrue(guard.shouldConsume(isConfirmKey = true, isKeyDown = false, isKeyUp = true))

        // Subsequent confirm KEY_DOWN + KEY_UP activates normally.
        assertFalse(guard.shouldConsume(isConfirmKey = true, isKeyDown = true, isKeyUp = false))
        assertFalse(guard.shouldConsume(isConfirmKey = true, isKeyDown = false, isKeyUp = true))
    }

    @Test
    fun releaseGuardIsNoOpWhenNotOpenedByLongPress() {
        val guard = KeyUpReleaseGuard(consumeInitialUp = false)
        assertFalse(guard.shouldConsume(isConfirmKey = true, isKeyDown = false, isKeyUp = true))
    }
}
