package dev.wattz.plexui

import dev.wattz.plexui.ui.kit.ToastController
import dev.wattz.plexui.ui.kit.ToastDurations
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToastControllerTest {
    @Test
    fun usesSpecDurationsAndSingleToastSlot() {
        val controller = ToastController()
        assertNull(controller.current)

        val infoId = controller.show("Saved to your watchlist")
        val first = controller.current
        assertNotNull(first)
        assertEquals(ToastDurations.InfoMs, first!!.durationMs)
        assertFalse(first.assertive)

        val undoId = controller.show("Removed from your watchlist", actionLabel = "Undo", onAction = {})
        val second = controller.current
        assertNotNull(second)
        assertEquals(undoId, second!!.id)
        assertEquals(ToastDurations.UndoMs, second.durationMs)
        assertEquals("Undo", second.actionLabel)

        // Dismissing an outdated toast id does not clear the newer toast.
        controller.dismiss(infoId)
        assertEquals(undoId, controller.current?.id)

        // Assertive failure toast replaces cleanly.
        val errId = controller.show("Couldn't remove. Retry", assertive = true)
        assertTrue(controller.current!!.assertive)
        controller.dismiss(errId)
        assertNull(controller.current)
    }
}
