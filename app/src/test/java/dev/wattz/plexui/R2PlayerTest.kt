package dev.wattz.plexui

import dev.wattz.plexui.ui.player.PlayerCopy
import dev.wattz.plexui.ui.player.PlayerMoreItem
import dev.wattz.plexui.ui.player.nearChapterBreaks
import dev.wattz.plexui.ui.player.playerMoreItems
import dev.wattz.plexui.ui.player.previewStart
import dev.wattz.plexui.ui.player.transportStart
import org.junit.Assert.assertEquals
import org.junit.Test

class R2PlayerTest {
    private val minute = 60_000L

    @Test
    fun chapterGapsOnlyNearThePlayhead() {
        val starts = listOf(0L, 5 * minute, 20 * minute, 34 * minute, 36 * minute, 90 * minute, 120 * minute)
        assertEquals(listOf(20 * minute, 34 * minute, 36 * minute), nearChapterBreaks(starts, 21 * minute, 120 * minute))
        assertEquals(emptyList<Long>(), nearChapterBreaks(starts, 21 * minute, 0))
        // The first chapter (0) and the end are never gaps.
        assertEquals(listOf(5 * minute), nearChapterBreaks(starts, 0, 120 * minute))
    }

    @Test
    fun moreMenuHidesWhatTheTitleLacks() {
        assertEquals(
            listOf(PlayerMoreItem.QUALITY, PlayerMoreItem.INFO, PlayerMoreItem.START_OVER),
            playerMoreItems(hasChapters = false, hasEpisodes = false),
        )
        assertEquals(PlayerMoreItem.entries.toList(), playerMoreItems(hasChapters = true, hasEpisodes = true))
    }

    @Test
    fun playStaysCentredUntilTheGroupWouldOverlap() {
        // 864 wide row, 204 wide centre cluster: centred when the group is small.
        assertEquals(330, transportStart(864, 204, 300, 16))
        // A wide group pushes the cluster left instead of overlapping it.
        assertEquals(864 - 460 - 16 - 204, transportStart(864, 204, 460, 16))
        assertEquals(0, transportStart(300, 204, 400, 16))
    }

    @Test
    fun previewFrameFollowsTheHeadInsideTheBar() {
        assertEquals(0, previewStart(0.05f, 864, 400))
        assertEquals(232, previewStart(0.5f, 864, 400))
        assertEquals(464, previewStart(0.98f, 864, 400))
    }

    @Test
    fun copyReadsPlainly() {
        assertEquals("Holding Right · 2x", PlayerCopy.holding(1, 2))
        assertEquals("Holding Left · 6x", PlayerCopy.holding(-1, 6))
        assertEquals("Up next · S1 E5", PlayerCopy.upNextLine("S1 E5"))
        assertEquals("You've watched 4 episodes of Below Deck in a row.", PlayerCopy.stillWatchingBody(4, "Below Deck"))
    }
}
