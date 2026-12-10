package dev.wattz.plexui.data.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateNoticeMemoryTest {
    @Test
    fun laterShowsOncePerLaunchAndAgainNextLaunch() {
        val launch1 = UpdateNoticeMemory(hiddenVersion = 0)
        assertTrue(launch1.claim(11))
        assertFalse(launch1.claim(11)) // resume in the same launch: no second bar
        // Later stores nothing, so the next launch (fresh memory, same saved value) shows it again.
        val launch2 = UpdateNoticeMemory(hiddenVersion = launch1.hiddenVersion)
        assertTrue(launch2.claim(11))
    }

    @Test
    fun hideStopsThatVersionUntilANewerOne() {
        val memory = UpdateNoticeMemory()
        assertTrue(memory.claim(11))
        assertTrue(memory.hide(11))
        assertEquals(11L, memory.hiddenVersion)
        val nextLaunch = UpdateNoticeMemory(hiddenVersion = memory.hiddenVersion)
        assertFalse(nextLaunch.claim(11))
        assertTrue(nextLaunch.claim(12))
    }

    @Test
    fun hideNeverMovesBackwards() {
        val memory = UpdateNoticeMemory(hiddenVersion = 12)
        assertFalse(memory.hide(11))
        assertEquals(12L, memory.hiddenVersion)
    }
}
