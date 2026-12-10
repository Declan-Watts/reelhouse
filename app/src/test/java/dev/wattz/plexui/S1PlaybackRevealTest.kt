package dev.wattz.plexui

import dev.wattz.plexui.ui.player.PlaybackReveal
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class S1PlaybackRevealTest {
    @Test
    fun aFirstFrameRevealsEvenBeforeClockProgressAndStaysVisibleThroughBuffering() {
        val awaiting = PlaybackReveal()
        assertFalse(awaiting.revealed)
        val revealed = awaiting.onFirstFrame()
        assertTrue(revealed.revealed)
        assertTrue(revealed.onPosition(null).revealed)
    }

    @Test
    fun aMissingFirstFrameRevealsOnlyWhenPlayingPositionAdvances() {
        val resumed = PlaybackReveal().onPosition(199_000)
        assertFalse(resumed.revealed)
        assertFalse(resumed.onPosition(199_000).revealed)
        assertTrue(resumed.onPosition(199_150).revealed)
    }

    @Test
    fun anInterruptedClockAndAReplacementSourceRequireFreshProgress() {
        val started = PlaybackReveal().onPosition(199_000)
        val afterSeek = started.onPosition(null).onPosition(260_000)
        assertFalse(afterSeek.revealed)
        assertTrue(afterSeek.onPosition(260_150).revealed)
        assertFalse(PlaybackReveal().onPosition(260_150).revealed)
    }
}
