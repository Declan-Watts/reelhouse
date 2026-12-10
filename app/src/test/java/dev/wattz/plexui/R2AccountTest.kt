package dev.wattz.plexui

import dev.wattz.plexui.data.ConnectionKind
import dev.wattz.plexui.data.PlaybackQuality
import dev.wattz.plexui.data.PlexServer
import dev.wattz.plexui.data.ReduceMotion
import dev.wattz.plexui.data.update.UpdateState
import dev.wattz.plexui.ui.picker.ServerProbeStatus
import dev.wattz.plexui.ui.picker.ServerStatusTone
import dev.wattz.plexui.ui.picker.formatServerCardStatus
import dev.wattz.plexui.ui.settings.AccountCopy
import dev.wattz.plexui.ui.settings.qualityHelp
import dev.wattz.plexui.ui.settings.reduceMotionHelp
import dev.wattz.plexui.ui.settings.reduceMotionLabel
import dev.wattz.plexui.ui.settings.serverHelp
import dev.wattz.plexui.ui.settings.updateRowValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class R2AccountTest {
    private fun card(
        isCurrent: Boolean = false,
        kind: ConnectionKind? = null,
        probe: ServerProbeStatus = ServerProbeStatus.NotChecked,
        connecting: Boolean = false,
        failed: Boolean = false,
    ) = formatServerCardStatus(isCurrent, kind, probe, connecting, failed)

    @Test
    fun serverCardSplitsCurrentFromConnection() {
        assertEquals("Local", card(isCurrent = true, kind = ConnectionKind.LOCAL).text)
        assertEquals(ServerStatusTone.Current, card(isCurrent = true).tone)
        assertEquals("Connected", card(isCurrent = true).text)
    }

    @Test
    fun serverCardPrefersConnectingThenFailure() {
        assertTrue(card(connecting = true, failed = true).showSpinner)
        assertEquals("Could not connect", card(failed = true, isCurrent = true).text)
        assertEquals("Available", card(probe = ServerProbeStatus.Available).text)
        assertEquals(ServerStatusTone.Unreachable, card(probe = ServerProbeStatus.Unreachable).tone)
    }

    @Test
    fun settingsHelpLines() {
        assertTrue(qualityHelp(PlaybackQuality.P1080).title.contains("1080p"))
        assertTrue(qualityHelp(PlaybackQuality.ORIGINAL).body.contains("Applies to new streams"))
        assertEquals(listOf("System", "On", "Off"), ReduceMotion.entries.map(::reduceMotionLabel))
        assertTrue(reduceMotionHelp(ReduceMotion.On).body.startsWith("No route transitions"))
        assertEquals("OK to switch server.", serverHelp(null, null).body)
        val owned = PlexServer("s", "S", "", owned = true, connections = emptyList())
        assertEquals("Your library · Remote. OK to switch server.", serverHelp(owned, ConnectionKind.REMOTE).body)
    }

    @Test
    fun updateRowShowsCurrentVersionOrStatus() {
        assertEquals("1.0.10 is current", updateRowValue(UpdateState.UpToDate, "1.0.10"))
        assertEquals("Checking…", updateRowValue(UpdateState.Checking, "1.0.10"))
    }

    @Test
    fun copyHasNoEmDashes() {
        val text = listOf(
            AccountCopy.PROMISE, AccountCopy.PROMISE_SUB, AccountCopy.PICK_SUB, AccountCopy.NO_SERVERS_BODY,
            AccountCopy.OFFLINE_BODY, AccountCopy.menuFooter("a", "b"), AccountCopy.updateReady("1"),
        ).joinToString(" ")
        assertFalse(text.contains('—'))
    }
}
