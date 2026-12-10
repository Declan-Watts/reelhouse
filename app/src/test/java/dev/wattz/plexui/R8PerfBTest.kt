package dev.wattz.plexui

import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.TweenSpec
import dev.wattz.plexui.ui.home.homeBadgeNowEpochSec
import dev.wattz.plexui.ui.home.isAddedWithinLast7Days
import dev.wattz.plexui.ui.pageFadeSpec
import dev.wattz.plexui.ui.theme.PlexMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class R8PerfBTest {
    @Test
    fun badgeClockIsStableWithinAnHour() {
        val hourStartMs = 1_765_000_800_000L // a whole hour
        val first = homeBadgeNowEpochSec(hourStartMs + 5_000L)
        val later = homeBadgeNowEpochSec(hourStartMs + 3_599_000L)
        assertEquals(hourStartMs / 1_000L, first)
        assertEquals(first, later)
        assertEquals(first + 3_600L, homeBadgeNowEpochSec(hourStartMs + 3_600_000L))
    }

    @Test
    fun badgeClockKeepsTheSevenDayWindow() {
        val nowMs = 1_765_000_800_000L + 1_800_000L
        val now = homeBadgeNowEpochSec(nowMs)
        assertTrue(isAddedWithinLast7Days(nowMs / 1_000L - 6 * 86_400L, now))
        assertTrue(!isAddedWithinLast7Days(nowMs / 1_000L - 8 * 86_400L, now))
    }

    @Test
    fun pageFadesKeepTheirTimings() {
        val pushEnter = pageFadeSpec(enter = true, pop = false, skip = false) as TweenSpec
        assertEquals(PlexMotion.Page, pushEnter.durationMillis)
        assertEquals(0, pushEnter.delay)
        // Push exit snaps immediately so both screens never draw and alpha-blend together.
        assertTrue(pageFadeSpec(enter = false, pop = false, skip = false) is SnapSpec)
        val popEnter = pageFadeSpec(enter = true, pop = true, skip = false) as TweenSpec
        assertEquals(70, popEnter.durationMillis)
        // Back cuts the old page: it sits above the page being revealed, so a cover rect cannot cross-fade it.
        assertTrue(pageFadeSpec(enter = false, pop = true, skip = false) is SnapSpec)
        assertTrue(pageFadeSpec(enter = true, pop = false, skip = true) is SnapSpec)
        assertTrue(pageFadeSpec(enter = false, pop = false, skip = true) is SnapSpec)
    }

    @Test
    fun backdropCrossfadeIs140Ms() {
        assertEquals(140, PlexMotion.Backdrop)
    }
}
