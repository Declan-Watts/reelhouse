package dev.wattz.plexui.ui.title

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RequestStatusTest {
    @Test
    fun requestShowsRequestedOnlyAfterSuccess() {
        val pending = RequestStatus.Available.press()
        assertEquals(RequestStatus.Requesting, pending)
        assertTrue(pending.isUpdating)
        assertFalse(pending.isRequested)
        assertEquals(pending, pending.press())
        assertEquals(RequestStatus.Available, pending.finish(success = false))
        assertEquals(RequestStatus.Requested, pending.finish(success = true))
    }

    @Test
    fun cancellingRequiresConfirmationAndKeepsRequestedUntilSuccess() {
        val prompt = RequestStatus.Requested.press()
        assertEquals(RequestStatus.ConfirmingCancel, prompt)
        assertTrue(prompt.isRequested)
        assertEquals(RequestStatus.Requested, prompt.answerCancel(confirm = false))

        val cancelling = prompt.answerCancel(confirm = true)
        assertEquals(RequestStatus.Cancelling, cancelling)
        assertTrue(cancelling.isRequested)
        assertTrue(cancelling.isUpdating)
        assertEquals(cancelling, cancelling.press())
        assertEquals(RequestStatus.Requested, cancelling.finish(success = false))
        assertEquals(RequestStatus.Available, cancelling.finish(success = true))
    }

    @Test
    fun confirmationCannotCancelWithoutOpeningThePrompt() {
        assertEquals(RequestStatus.Requested, RequestStatus.Requested.answerCancel(confirm = true))
        assertEquals(RequestStatus.Available, RequestStatus.Available.answerCancel(confirm = true))
    }
}
