package me.shirazu.dshmizar.push

import me.shirazu.mizar.kit.ApprovalOutcome
import me.shirazu.mizar.kit.PendingApproval
import me.shirazu.mizar.kit.PendingInteractions
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PushApprovalVerifierTest {

    private val identity = PushPairIdentity(
        server = "relay:https://relay.example",
        hostId = "host-1",
        deviceId = "device-1",
    )

    @Test
    fun `requires the request and its session to still be pending`() {
        val pending = PendingInteractions(
            approvals = listOf(
                PendingApproval(
                    requestId = "request-1",
                    sessionId = "session-1",
                    toolName = "shell",
                ),
            ),
        )

        assertTrue(PushApprovalVerifier.contains(pending, target(sessionId = "session-1")))
        assertFalse(PushApprovalVerifier.contains(pending, target(requestId = "request-2")))
        assertFalse(PushApprovalVerifier.contains(pending, target(sessionId = "session-2")))
    }

    @Test
    fun `an omitted session still requires the exact request id`() {
        val pending = PendingInteractions(
            approvals = listOf(
                PendingApproval(
                    requestId = "request-1",
                    sessionId = "session-1",
                    toolName = "shell",
                ),
            ),
        )

        assertTrue(PushApprovalVerifier.contains(pending, target(sessionId = null)))
        assertFalse(PushApprovalVerifier.contains(pending, target(requestId = "other", sessionId = null)))
    }

    private fun target(
        requestId: String = "request-1",
        sessionId: String? = "session-1",
    ) = PushApprovalTarget(
        identity = identity,
        eventId = "event-1",
        sessionId = sessionId,
        requestId = requestId,
        outcome = ApprovalOutcome.ALLOWED_ONCE,
    )
}
