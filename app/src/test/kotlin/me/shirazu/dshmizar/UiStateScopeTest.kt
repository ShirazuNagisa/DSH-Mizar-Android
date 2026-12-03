package me.shirazu.dshmizar

import me.shirazu.mizar.kit.PairedHost
import me.shirazu.mizar.kit.ServerMode
import me.shirazu.mizar.kit.ServerSelection
import me.shirazu.mizar.kit.SessionRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UiStateScopeTest {
    @Test
    fun `clearing a host scope keeps account server and preferences`() {
        val account = AccountUiState(
            phase = AccountPhase.READY,
            screenOpen = true,
        )
        val server = ServerSelection(mode = ServerMode.SELF_HOSTED, origin = "https://relay.example")
        val state = UiState(
            phase = Phase.READY,
            host = PairedHost(
                hostId = "host",
                hostName = "Studio",
                baseUrl = "https://relay.example/r/ROOM/",
                deviceId = "phone",
                deviceToken = "token",
                serverScope = server.scope(),
            ),
            sessions = listOf(
                SessionRow(
                    sessionId = "session",
                    updatedAt = 1.0,
                    running = false,
                    blank = false,
                    agentAvailable = true,
                ),
            ),
            selectedSessionId = "session",
            account = account,
            serverSelection = server,
            hapticsEnabled = false,
        )

        val cleared = state.withoutHostScope()

        assertEquals(account, cleared.account)
        assertEquals(server, cleared.serverSelection)
        assertEquals(false, cleared.hapticsEnabled)
        assertEquals(Phase.UNPAIRED, cleared.phase)
        assertNull(cleared.host)
        assertTrue(cleared.sessions.isEmpty())
        assertNull(cleared.selectedSessionId)
    }
}
