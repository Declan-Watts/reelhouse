package dev.wattz.plexui

import dev.wattz.plexui.data.parsePinResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class PinResponseParsingTest {

    @Test
    fun parsesUnlinkedPinIgnoringUnknownFields() {
        val fixture = """
            {
              "id": 987654321,
              "code": "W4TZ",
              "product": "Plex UI",
              "trusted": false,
              "qr": "https://plex.tv/api/v2/pins/qr/W4TZ",
              "clientIdentifier": "00000000-0000-0000-0000-000000000001",
              "location": {
                "code": "US",
                "city": "Austin"
              },
              "expiresIn": 900,
              "createdAt": "2026-11-30T04:00:00Z",
              "expiresAt": "2026-11-30T04:15:00Z",
              "authToken": null
            }
        """.trimIndent()

        val pin = parsePinResponse(fixture)

        assertEquals(987654321L, pin.id)
        assertEquals("W4TZ", pin.code)
        assertEquals(900L, pin.expiresIn)
        assertNull(pin.authToken)
        assertFalse(pin.isLinked)
        assertFalse(pin.isExpired(Instant.parse("2026-11-30T04:05:00Z")))
    }

    @Test
    fun parsesLinkedPinWithAuthToken() {
        val fixture = """
            {
              "id": 987654321,
              "code": "W4TZ",
              "expiresIn": 840,
              "expiresAt": "2026-11-30T04:15:00Z",
              "authToken": "fake-token"
            }
        """.trimIndent()

        val pin = parsePinResponse(fixture)

        assertTrue(pin.isLinked)
        assertEquals("fake-token", pin.authToken)
    }

    @Test
    fun detectsExpiredPinByExpiresInOrTimestamp() {
        val zeroRemaining = parsePinResponse(
            """
            {
              "id": 1,
              "code": "ABCD",
              "expiresIn": 0,
              "expiresAt": "2026-11-30T05:00:00Z",
              "authToken": null
            }
            """.trimIndent(),
        )
        assertTrue(zeroRemaining.isExpired(Instant.parse("2026-11-30T04:00:00Z")))

        val pastTimestamp = parsePinResponse(
            """
            {
              "id": 2,
              "code": "EFGH",
              "expiresIn": 120,
              "expiresAt": "2026-11-30T04:15:00Z",
              "authToken": null
            }
            """.trimIndent(),
        )
        assertTrue(pastTimestamp.isExpired(Instant.parse("2026-11-30T04:15:00Z")))
        assertTrue(pastTimestamp.isExpired(Instant.parse("2026-11-30T04:16:00Z")))
        assertFalse(pastTimestamp.isExpired(Instant.parse("2026-11-30T04:14:59Z")))
    }
}
