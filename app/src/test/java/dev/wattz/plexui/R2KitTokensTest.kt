package dev.wattz.plexui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import dev.wattz.plexui.ui.kit.KitTone
import dev.wattz.plexui.ui.kit.progressColor
import dev.wattz.plexui.ui.theme.FocusKind
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexDensity
import dev.wattz.plexui.ui.theme.PlexDimensions
import dev.wattz.plexui.ui.theme.PlexMotion
import dev.wattz.plexui.ui.theme.plexFocusMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Round 2 KIT: DS-A Marquee tokens, density and focus language (KIT-INTERFACES.md). */
class R2KitTokensTest {
    private fun contrast(a: Color, b: Color): Float {
        val l1 = maxOf(a.luminance(), b.luminance())
        val l2 = minOf(a.luminance(), b.luminance())
        return (l1 + 0.05f) / (l2 + 0.05f)
    }

    @Test
    fun paletteAndStatusColoursMatchDsA() {
        assertEquals(Color(0xFF0F1117), PlexColors.Background)
        assertEquals(Color(0xFFF4F1EA), PlexColors.TextPrimary)
        assertEquals(Color(0xFFFF5C39), PlexColors.Accent)
        assertEquals(Color(0xFFF2B84B), PlexColors.StatusWaiting)
        assertEquals(Color(0xFFFF8A7A), PlexColors.StatusFailed)
        assertEquals(PlexColors.TextPrimary, PlexColors.StatusReady)
        // The scrolled header and panels are opaque.
        assertEquals(1f, PlexColors.HeaderSolid.alpha)
        assertEquals(1f, PlexColors.PanelFill.alpha)
    }

    @Test
    fun creamIsFocusAndCoralIsThePrimary() {
        assertEquals(PlexColors.TextPrimary, PlexColors.FocusFill)
        assertEquals(PlexColors.TextPrimary, PlexColors.FocusRing)
        assertEquals(PlexColors.Accent, PlexColors.SelectedMark)
        assertTrue(contrast(PlexColors.AccentInk, PlexColors.Accent) >= 2.8f)
        // Status inks stay readable on the badge fill over the darkest ground.
        listOf(PlexColors.StatusReady, PlexColors.StatusWaiting, PlexColors.StatusFailed).forEach {
            assertTrue("$it on badge", contrast(it, PlexColors.Background) >= 4.5f)
        }
    }

    @Test
    fun statusTonesNeverUseCoralExceptForProgress() {
        assertEquals(PlexColors.StatusWaiting, KitTone.Waiting.ink)
        assertEquals(PlexColors.StatusFailed, KitTone.Failed.ink)
        assertEquals(PlexColors.Accent, KitTone.Neutral.progressColor())
        assertEquals(PlexColors.StatusWaiting, KitTone.Waiting.progressColor())
        KitTone.entries.forEach { assertTrue(it.ink != PlexColors.Accent) }
    }

    @Test
    fun densityAndShapeMatchTheWebTokens() {
        assertEquals(7, PlexDensity.PosterGridColumns) // --grid-cols: 7
        assertEquals(48f, PlexDimensions.SafeHorizontal.value)
        assertEquals(12f, PlexDimensions.GapPoster.value)
        assertEquals(44f, PlexDimensions.ControlHeight.value)
        assertEquals(24f, PlexDimensions.BadgeHeight.value)
        assertEquals(6f, PlexDimensions.RadiusBadge.value)
        assertEquals(10f, PlexDimensions.RadiusCard.value)
        assertEquals(1.04f, PlexDimensions.FocusScaleCard, 0.0001f)
    }

    @Test
    fun motionStaysInsideTheOlderTvBudget() {
        val tweens = listOf(
            PlexMotion.Focus, PlexMotion.Press, PlexMotion.SwapOut, PlexMotion.SwapIn, PlexMotion.Enter,
            PlexMotion.Art, PlexMotion.Slide, PlexMotion.Drawer, PlexMotion.Leave, PlexMotion.HudOut,
            PlexMotion.Menu, PlexMotion.Bar, PlexMotion.Emphasis, PlexMotion.Standard, PlexMotion.Fast,
        )
        tweens.forEach { assertTrue("$it ms", it in 50..150) }
        assertEquals(0, PlexMotion.PageDelay)
        assertEquals(150, PlexMotion.Rest)
        assertEquals(85, PlexMotion.Settle)
        assertEquals(80L, PlexMotion.KeyRepeatPaceMs)
        assertEquals(280, PlexMotion.Trailer)
    }

    @Test
    fun focusScaleBySizeOfTarget() {
        assertEquals(1.04f, plexFocusMotion(FocusKind.Card, true, false, false).first, 0.0001f)
        assertEquals(1.02f, plexFocusMotion(FocusKind.WideCard, true, false, false).first, 0.0001f)
        assertEquals(1.06f, plexFocusMotion(FocusKind.Key, true, false, false).first, 0.0001f)
        assertEquals(1f, plexFocusMotion(FocusKind.ListRow, true, false, false).first, 0.0001f)
        assertEquals(PlexMotion.Focus, plexFocusMotion(FocusKind.Card, false, false, false).second)
        assertEquals(1f to 0, plexFocusMotion(FocusKind.Key, true, false, true))
    }
}
