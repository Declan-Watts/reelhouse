package dev.wattz.plexui

import com.google.zxing.BinaryBitmap
import com.google.zxing.LuminanceSource
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import dev.wattz.plexui.data.ConnectionKind
import dev.wattz.plexui.data.PlexConnectionDto
import dev.wattz.plexui.data.PlexPinResponse
import dev.wattz.plexui.data.PlexServer
import dev.wattz.plexui.data.SelectedServer
import dev.wattz.plexui.ui.picker.PickerMode
import dev.wattz.plexui.ui.picker.ServerProbeStatus
import dev.wattz.plexui.ui.picker.applyProbeOutcome
import dev.wattz.plexui.ui.picker.formatServerOwnership
import dev.wattz.plexui.ui.picker.formatServerRowStatus
import dev.wattz.plexui.ui.picker.resolveCurrentConnectionKind
import dev.wattz.plexui.ui.picker.shouldAutoConnect
import dev.wattz.plexui.ui.signin.DEFAULT_PIN_LIFETIME_MS
import dev.wattz.plexui.ui.signin.PLEX_LINK_QR_URL
import dev.wattz.plexui.ui.signin.computePinDeadlineMs
import dev.wattz.plexui.ui.signin.formatPinCountdown
import dev.wattz.plexui.ui.signin.generateQrMatrix
import dev.wattz.plexui.ui.signin.remainingPinMs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class S5SignInAndPickerTest {

    @Test
    fun pinDeadlineUsesExpiresAtElseExpiresInAndFormatsCountdown() {
        val created = 1_700_000_000_000L
        val targetIso = Instant.ofEpochMilli(created + 272_000L).toString()
        val withIso = PlexPinResponse(id = 1L, code = "ABCD", expiresIn = 900L, expiresAt = targetIso)
        assertEquals(created + 272_000L, computePinDeadlineMs(withIso, created))
        assertEquals("Code refreshes in 4:32", formatPinCountdown(remainingPinMs(created + 272_000L, created)))

        val withExpiresInOnly = PlexPinResponse(id = 2L, code = "WXYZ", expiresIn = 180L, expiresAt = null)
        assertEquals(created + 180_000L, computePinDeadlineMs(withExpiresInOnly, created))
        assertEquals("Code refreshes in 1:00", formatPinCountdown(remainingPinMs(created + 180_000L, created + 120_000L)))

        val neither = PlexPinResponse(id = 3L, code = "QWER", expiresIn = null, expiresAt = null)
        assertEquals(created + DEFAULT_PIN_LIFETIME_MS, computePinDeadlineMs(neither, created))
        assertEquals("Code refreshes in 0:00", formatPinCountdown(remainingPinMs(created, created + 5_000L)))
    }

    @Test
    fun qrCodeMatrixDecodesBackToPlainPlexLinkUrl() {
        val matrix = generateQrMatrix(PLEX_LINK_QR_URL, 220)
        val decoded = QRCodeReader().decode(BinaryBitmap(HybridBinarizer(BitMatrixLuminanceSource(matrix))))
        assertEquals(PLEX_LINK_QR_URL, decoded.text)
    }

    @Test
    fun pickerOwnershipFormatsOwnedSharedWithOwnerAndSharedFallback() {
        val owned = PlexServer("1", "Living Room", "t", owned = true, connections = emptyList(), sourceTitle = "Me")
        val sharedNamed = PlexServer("2", "Cinema", "t", owned = false, connections = emptyList(), sourceTitle = "Sam")
        val sharedAnon = PlexServer("3", "Backup", "t", owned = false, connections = emptyList(), sourceTitle = " ")
        val sharedNull = PlexServer("4", "Archive", "t", owned = false, connections = emptyList(), sourceTitle = null)

        assertEquals("Yours", formatServerOwnership(owned))
        assertEquals("Shared by Sam", formatServerOwnership(sharedNamed))
        assertEquals("Shared", formatServerOwnership(sharedAnon))
        assertEquals("Shared", formatServerOwnership(sharedNull))
    }

    @Test
    fun pickerModesStatusesAndProbeGenerationsBehaveCorrectly() {
        assertTrue(shouldAutoConnect(PickerMode.Onboarding, 1))
        assertFalse(shouldAutoConnect(PickerMode.Onboarding, 2))
        assertFalse(shouldAutoConnect(PickerMode.Switch, 1))

        assertEquals(
            "Current · Local",
            formatServerRowStatus(true, ConnectionKind.LOCAL, ServerProbeStatus.Available, false, false).text,
        )
        assertEquals(
            "Current · Remote",
            formatServerRowStatus(true, ConnectionKind.REMOTE, ServerProbeStatus.Available, false, false).text,
        )
        assertEquals(
            "Current · Relay",
            formatServerRowStatus(true, ConnectionKind.RELAY, ServerProbeStatus.Available, false, false).text,
        )
        assertEquals(
            "Current",
            formatServerRowStatus(true, null, ServerProbeStatus.Available, false, false).text,
        )
        assertEquals(
            "Connecting…",
            formatServerRowStatus(false, null, ServerProbeStatus.Available, true, false).text,
        )
        assertEquals(
            "Could not connect · Try again",
            formatServerRowStatus(false, null, ServerProbeStatus.Unreachable, false, true).text,
        )
        assertEquals(
            "Checking…",
            formatServerRowStatus(false, null, ServerProbeStatus.Checking, false, false).text,
        )
        assertEquals(
            "Available",
            formatServerRowStatus(false, null, ServerProbeStatus.Available, false, false).text,
        )
        assertEquals(
            "Could not connect",
            formatServerRowStatus(false, null, ServerProbeStatus.Unreachable, false, false).text,
        )
        assertEquals(
            "Not checked",
            formatServerRowStatus(false, null, ServerProbeStatus.NotChecked, false, false).text,
        )

        val initial = mapOf("s1" to ServerProbeStatus.Checking)
        val ignoredStale = applyProbeOutcome(initial, activeGeneration = 3L, resultGeneration = 2L, "s1", ServerProbeStatus.Available)
        assertEquals(ServerProbeStatus.Checking, ignoredStale["s1"])

        val acceptedCurrent = applyProbeOutcome(initial, activeGeneration = 3L, resultGeneration = 3L, "s1", ServerProbeStatus.Available)
        assertEquals(ServerProbeStatus.Available, acceptedCurrent["s1"])
    }

    @Test
    fun resolveCurrentConnectionKindPrefersStoredKindThenMatchesServerConnections() {
        val server = PlexServer(
            id = "srv-1",
            name = "Home",
            accessToken = "tok",
            owned = false,
            sourceTitle = "Sam",
            connections = listOf(
                PlexConnectionDto(uri = "https://10-0-0-5.abc.plex.direct:32400", local = true, relay = false),
                PlexConnectionDto(uri = "https://203-0-113-7.abc.plex.direct:32400/", local = false, relay = false),
                PlexConnectionDto(uri = "https://relay.plex.direct:8443", local = false, relay = true),
            ),
        )

        val storedLocal = SelectedServer("srv-1", "Home", "https://unknown.example:32400", "tok", ConnectionKind.LOCAL)
        assertEquals(ConnectionKind.LOCAL, resolveCurrentConnectionKind(storedLocal, emptyList()))

        val legacyLocal = SelectedServer("srv-1", "Home", "HTTPS://10-0-0-5.abc.plex.direct:32400/", "tok", null)
        assertEquals(ConnectionKind.LOCAL, resolveCurrentConnectionKind(legacyLocal, listOf(server)))

        val legacyRemote = SelectedServer("srv-1", "Home", "https://203-0-113-7.abc.plex.direct:32400", "tok", null)
        assertEquals(ConnectionKind.REMOTE, resolveCurrentConnectionKind(legacyRemote, listOf(server)))

        val legacyRelay = SelectedServer("srv-1", "Home", "https://relay.plex.direct:8443", "tok", null)
        assertEquals(ConnectionKind.RELAY, resolveCurrentConnectionKind(legacyRelay, listOf(server)))

        val trulyUnknown = SelectedServer("srv-1", "Home", "https://custom.example:32400", "tok", null)
        assertEquals(null, resolveCurrentConnectionKind(trulyUnknown, listOf(server)))
        assertEquals(
            "Current",
            formatServerRowStatus(
                isCurrent = true,
                currentKind = resolveCurrentConnectionKind(trulyUnknown, listOf(server)),
                probeStatus = ServerProbeStatus.Available,
                isConnecting = false,
                failedConnect = false,
            ).text,
        )
    }

    private class BitMatrixLuminanceSource(private val matrix: BitMatrix) :
        LuminanceSource(matrix.width, matrix.height) {
        override fun getRow(y: Int, row: ByteArray?): ByteArray {
            val out = if (row == null || row.size < width) ByteArray(width) else row
            for (x in 0 until width) {
                out[x] = if (matrix.get(x, y)) 0 else 0xFF.toByte()
            }
            return out
        }

        override fun getMatrix(): ByteArray {
            val out = ByteArray(width * height)
            for (y in 0 until height) {
                val offset = y * width
                for (x in 0 until width) {
                    out[offset + x] = if (matrix.get(x, y)) 0 else 0xFF.toByte()
                }
            }
            return out
        }
    }
}
