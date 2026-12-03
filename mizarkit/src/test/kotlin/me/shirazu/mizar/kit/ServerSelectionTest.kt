package me.shirazu.mizar.kit

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ServerSelectionTest {
    @Test
    fun `normalizes a bare host and strips one trailing slash`() {
        assertEquals(
            "https://relay.example.com",
            ServerSelection(mode = ServerMode.SELF_HOSTED, origin = " relay.example.com/ ").normalizedOrigin,
        )
        assertEquals(
            "https://relay.example.com:8443",
            ServerSelection(mode = ServerMode.SELF_HOSTED, origin = "https://Relay.Example.com:8443").normalizedOrigin,
        )
    }

    @Test
    fun `rejects insecure ambiguous and path bearing origins`() {
        for (origin in listOf(
            "http://relay.example.com",
            "https://relay.example.com/setup",
            "https://user:pass@relay.example.com",
            "https://relay.example.com?pin=x",
            "https://relay.example.com#fragment",
            "https://relay example.com",
        )) {
            assertNull(ServerSelection(mode = ServerMode.SELF_HOSTED, origin = origin).normalizedOrigin)
        }
    }

    @Test
    fun `storage keys include server and account identity`() {
        val host = PairedHost(
            hostId = "host-1",
            hostName = "Studio",
            baseUrl = "https://relay.example.com/r/room/",
            deviceId = "phone",
            deviceToken = "token",
            serverScope = "selfhost:https://relay.example.com",
        )
        assertEquals("selfhost:https://relay.example.com|host-1", host.storageKey)
        assertEquals("official:user-1", ServerSelection.official.scope("user-1"))
    }

    @Test
    fun `pairings and indexes written before scoping still decode`() {
        val host = WIRE_JSON.decodeFromString(
            PairedHost.serializer(),
            """
            {"hostId":"host-1","hostName":"Studio","baseUrl":"https://relay.example/r/ROOM/",
             "deviceId":"phone","deviceToken":"token","pairedAtMillis":10}
            """.trimIndent(),
        )
        val index = WIRE_JSON.decodeFromString(
            SessionIndex.serializer(),
            """{"hostId":"host-1","sessions":[],"titles":{},"workspacePaths":[],"updatedAtMillis":10}""",
        )
        assertNull(host.serverScope)
        assertEquals("host-1", host.storageKey)
        assertNull(index.storageKey)
    }
}
