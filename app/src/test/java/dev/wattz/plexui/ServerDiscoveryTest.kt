package dev.wattz.plexui

import dev.wattz.plexui.data.ConnectionOrdering
import dev.wattz.plexui.data.PlexConnectionDto
import dev.wattz.plexui.data.parseServerResources
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerDiscoveryTest {

    @Test
    fun filtersOnlyServerResourcesAndPreservesAccessTokens() {
        val fixture = """
            [
              {
                "name": "Living Room TV",
                "product": "Plex for Android (TV)",
                "provides": "client,player",
                "clientIdentifier": "client-1",
                "accessToken": "fake-client-token",
                "owned": true,
                "connections": [
                  {
                    "protocol": "http",
                    "address": "10.0.0.25",
                    "port": 32500,
                    "uri": "http://10.0.0.25:32500",
                    "local": true,
                    "relay": false
                  }
                ]
              },
              {
                "name": "Home NAS",
                "product": "Plex Media Server",
                "provides": "server",
                "clientIdentifier": "server-1",
                "accessToken": "fake-server-token-1",
                "owned": true,
                "publicAddressMatches": true,
                "connections": [
                  {
                    "protocol": "https",
                    "address": "10.0.0.50",
                    "port": 32400,
                    "uri": "https://192-168-1-50.example.plex.direct:32400",
                    "local": true,
                    "relay": false,
                    "IPv6": false
                  }
                ]
              },
              {
                "name": "Friend Box",
                "product": "Plex Media Server",
                "provides": "server,controller",
                "clientIdentifier": "server-2",
                "accessToken": "fake-server-token-2",
                "owned": false,
                "connections": [
                  {
                    "protocol": "https",
                    "address": "203.0.113.10",
                    "port": 32400,
                    "uri": "https://203-0-113-10.example.plex.direct:32400",
                    "local": false,
                    "relay": false
                  }
                ]
              },
              {
                "name": "Offline Server",
                "product": "Plex Media Server",
                "provides": "server",
                "clientIdentifier": "server-3",
                "accessToken": "fake-server-token-3",
                "owned": true,
                "connections": []
              }
            ]
        """.trimIndent()

        val servers = parseServerResources(fixture)

        assertEquals(2, servers.size)
        assertEquals("server-1", servers[0].id)
        assertEquals("Home NAS", servers[0].name)
        assertEquals("fake-server-token-1", servers[0].accessToken)
        assertTrue(servers[0].owned)

        assertEquals("server-2", servers[1].id)
        assertEquals("Friend Box", servers[1].name)
        assertEquals("fake-server-token-2", servers[1].accessToken)
        assertFalse(servers[1].owned)
    }

    @Test
    fun ordersConnectionsLocalThenRemoteThenRelay() {
        val connections = listOf(
            PlexConnectionDto(
                protocol = "https",
                uri = "https://relay.plex.direct:443",
                local = false,
                relay = true,
            ),
            PlexConnectionDto(
                protocol = "http",
                uri = "http://203.0.113.10:32400",
                local = false,
                relay = false,
            ),
            PlexConnectionDto(
                protocol = "http",
                uri = "http://10.0.0.50:32400",
                local = true,
                relay = false,
            ),
            PlexConnectionDto(
                protocol = "https",
                uri = "https://203-0-113-10.plex.direct:32400",
                local = false,
                relay = false,
            ),
            PlexConnectionDto(
                protocol = "https",
                uri = "https://192-168-1-50.plex.direct:32400",
                local = true,
                relay = false,
                ipv6 = false,
            ),
            PlexConnectionDto(
                protocol = "https",
                uri = "https://local-v6.plex.direct:32400",
                local = true,
                relay = false,
                ipv6 = true,
            ),
            PlexConnectionDto(
                protocol = "https",
                uri = "https://weird-local-relay.plex.direct:443",
                local = true,
                relay = true,
            ),
        )

        val orderedUris = ConnectionOrdering.sort(connections).map { it.uri }

        assertEquals(
            listOf(
                "https://192-168-1-50.plex.direct:32400",
                "https://local-v6.plex.direct:32400",
                "http://10.0.0.50:32400",
                "https://203-0-113-10.plex.direct:32400",
                "http://203.0.113.10:32400",
                "https://relay.plex.direct:443",
                "https://weird-local-relay.plex.direct:443",
            ),
            orderedUris,
        )
    }
}
