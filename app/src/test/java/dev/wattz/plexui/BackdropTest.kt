package dev.wattz.plexui

import dev.wattz.plexui.ui.theme.backdropFadeBottomPx
import org.junit.Assert.assertEquals
import org.junit.Test

class BackdropTest {
    @Test
    fun backdropFadeBottomRoundsFractionalPixelsUpToAvoidSeam() {
        assertEquals(670f, backdropFadeBottomPx(1080f, 0.62f), 0f)
        assertEquals(447f, backdropFadeBottomPx(720f, 0.62f), 0f)
        assertEquals(1080f, backdropFadeBottomPx(1080f, 1f), 0f)
        assertEquals(0f, backdropFadeBottomPx(1080f, 0f), 0f)
    }
}
