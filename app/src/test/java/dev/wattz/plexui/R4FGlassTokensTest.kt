package dev.wattz.plexui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import dev.wattz.plexui.ui.theme.FocusKind
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexMotion
import dev.wattz.plexui.ui.theme.plexFocusMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Glass control tokens (R4-F). web/src/styles/tokens.css carries the same values. */
class R4FGlassTokensTest {
    private fun contrast(ink: Color, backdrop: Color): Float {
        val a = ink.luminance() + 0.05f
        val b = backdrop.luminance() + 0.05f
        return maxOf(a, b) / minOf(a, b)
    }

    @Test
    fun glassTokensMatchTheWebVariables() {
        assertEquals(Color(0x6B33353B), PlexColors.GlassFill) // --glass-fill: rgba(51, 53, 59, 0.42) (DS-A)
        assertEquals(Color(0x2EF4F1EA), PlexColors.GlassEdge) // --glass-edge: rgba(244, 241, 234, 0.18)
        assertEquals(Color(0x2EF4F1EA), PlexColors.GlassSelected) // --glass-selected
        assertEquals(Color(0xFFD9D5CB), PlexColors.TextSoft) // --text-soft
        assertEquals(Color(0xFFFFB9AD), PlexColors.Danger) // --danger
    }

    @Test
    fun restingGlassIsNearTransparentAndFocusKeepsTheCreamFill() {
        assertTrue(PlexColors.GlassFill.alpha < 0.45f)
        assertEquals(PlexColors.TextPrimary, PlexColors.FocusFill)
        assertEquals(PlexColors.Background, PlexColors.FocusInk)
        assertTrue(contrast(PlexColors.FocusInk, PlexColors.FocusFill) >= 7f)
    }

    @Test
    fun restingLabelsStayAaFromTheDarkestBackdropUpToMidGrey() {
        val backdrops = listOf(Color.Black, PlexColors.Background, Color(0xFF5A4A3C), Color(0xFF8C8C8C))
        backdrops.forEach { backdrop ->
            val surface = PlexColors.GlassFill.compositeOver(backdrop)
            assertTrue("label on $backdrop", contrast(PlexColors.TextPrimary, surface) >= 4.5f)
        }
    }

    @Test
    fun destructiveInkStaysAaOnTheSolidSurfacesItSitsOn() {
        // Destructive actions live in dialogs, panels and settings, never on artwork.
        listOf(PlexColors.Background, PlexColors.Surface).forEach { backdrop ->
            val surface = PlexColors.GlassFill.compositeOver(backdrop)
            assertTrue("danger on $backdrop", contrast(PlexColors.Danger, surface) >= 4.5f)
        }
    }

    private fun assertMotion(scale: Float, durationMs: Int, kind: FocusKind, focused: Boolean, pressed: Boolean, reduced: Boolean = false) {
        val (actualScale, actualMs) = plexFocusMotion(kind, focused, pressed, reduced)
        assertEquals(scale, actualScale, 0.0001f)
        assertEquals(durationMs, actualMs)
    }

    @Test
    fun focusMotionKeepsTheSpecTimings() {
        // DS-A: 120 ms both ways.
        assertMotion(1.04f, PlexMotion.Focus, FocusKind.Button, focused = true, pressed = false)
        assertMotion(1f, PlexMotion.Focus, FocusKind.Button, focused = false, pressed = false)
        assertMotion(1f, PlexMotion.Press, FocusKind.Button, focused = true, pressed = true)
        assertMotion(0.96f, PlexMotion.Press, FocusKind.Button, focused = false, pressed = true)
        assertMotion(1f, 0, FocusKind.Button, focused = true, pressed = true, reduced = true)
        // Rows inside panels never grow; they only dip on press.
        assertMotion(1f, PlexMotion.Focus, FocusKind.ListRow, focused = true, pressed = false)
        assertMotion(0.98f, PlexMotion.Press, FocusKind.ListRow, focused = true, pressed = true)
    }

    @Test
    fun unselectedChipInkStaysAaOnThePageBackground() {
        val surface = PlexColors.GlassFill.compositeOver(PlexColors.Background)
        assertTrue(contrast(PlexColors.TextMutedAA, surface) >= 4.5f)
        val selected = PlexColors.GlassSelected.compositeOver(PlexColors.Background)
        assertTrue(contrast(PlexColors.TextPrimary, selected) >= 4.5f)
    }
}
