package me.shirazu.dshmizar.push

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import me.shirazu.dshmizar.domain.InteractionsLink
import me.shirazu.mizar.kit.AcceptanceResult
import me.shirazu.mizar.kit.ApprovalOutcome
import me.shirazu.mizar.kit.InMemoryCredentialStore
import me.shirazu.mizar.kit.MizarConnection
import me.shirazu.mizar.kit.PairedHost
import me.shirazu.mizar.kit.PendingApproval
import me.shirazu.mizar.kit.PendingInteractions
import me.shirazu.mizar.kit.QuestionAnswer
import me.shirazu.mizar.kit.ServerFrame
import me.shirazu.mizar.kit.account.InMemoryAccountStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class PushApprovalExecutorTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val pairing = PairedHost(
        hostId = "host-1",
        hostName = "Desk",
        authority = "desk.local:19390",
        deviceId = "device-1",
        deviceToken = "pair-token",
    )
    private val identity = pairing.pushIdentity()
    private val pending = PendingInteractions(
        approvals = listOf(
            PendingApproval(
                requestId = "request-1",
                sessionId = "session-1",
                toolName = "shell",
            ),
        ),
    )

    @Test
    fun `failure before pending verification does not consume the action`() = runBlocking {
        val state = stateStore()
        val executor = executor(
            state = state,
            connector = connector(
                FakeLink(pendingResult = { throw IOException("offline") }),
            ),
        )

        executor.execute(target())

        assertTrue("a pre-submit network failure remains retryable", state.claimAction(identity, "event-1"))
    }

    @Test
    fun `an unconfirmed answer keeps the claim to prevent a second outcome`() = runBlocking {
        val state = stateStore()
        val executor = executor(
            state = state,
            connector = connector(
                FakeLink(
                    pendingResult = { pending },
                    answerResult = { throw IOException("connection lost after send") },
                ),
            ),
        )

        assertEquals(PushApprovalResult.NeedsReview, executor.execute(target()))

        assertTrue("the uncertain answer stays claimed", !state.claimAction(identity, "event-1"))
    }

    @Test
    fun `an explicit non-acceptance releases the claim`() = runBlocking {
        val state = stateStore()
        val executor = executor(
            state = state,
            connector = connector(
                FakeLink(
                    pendingResult = { pending },
                    answerResult = { AcceptanceResult(accepted = false) },
                ),
            ),
        )

        assertEquals(PushApprovalResult.NotPending, executor.execute(target()))

        assertTrue("an answer the host refused can be retried", state.claimAction(identity, "event-1"))
    }

    private fun target() = PushApprovalTarget(
        identity = identity,
        eventId = "event-1",
        sessionId = "session-1",
        requestId = "request-1",
        outcome = ApprovalOutcome.ALLOWED_ONCE,
    )

    private fun executor(
        state: PushStateStore,
        connector: PushApprovalConnector,
    ) = PushApprovalExecutor(
        credentials = InMemoryCredentialStore(listOf(pairing)),
        accounts = InMemoryAccountStore(),
        stateStore = state,
        connector = connector,
    )

    private fun stateStore() = PushStateStore(temporaryFolder.newFile("approval-state.json"))

    private fun connector(link: FakeLink) = object : PushApprovalConnector {
        override suspend fun connect(
            host: PairedHost,
            endpoint: MizarConnection.Endpoint,
            headers: Map<String, String>,
        ): PushApprovalConnection = object : PushApprovalConnection {
            override val welcome = ServerFrame.Welcome(
                hostId = pairing.hostId,
                hostName = pairing.hostName,
                protocolVersion = 1,
                home = "/workspace",
                deviceId = pairing.deviceId,
            )
            override val interactions: InteractionsLink = link
            override suspend fun close() = Unit
        }
    }

    private class FakeLink(
        private val pendingResult: suspend () -> PendingInteractions,
        private val answerResult: suspend (JsonObject) -> AcceptanceResult = { AcceptanceResult(true) },
    ) : InteractionsLink {
        override suspend fun pending(): PendingInteractions = pendingResult()

        override suspend fun answerApproval(payload: JsonObject): AcceptanceResult = answerResult(payload)

        override suspend fun answerQuestions(payload: JsonObject): AcceptanceResult = AcceptanceResult()
    }
}
