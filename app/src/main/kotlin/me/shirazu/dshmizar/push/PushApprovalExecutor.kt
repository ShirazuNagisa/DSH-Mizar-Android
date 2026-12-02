package me.shirazu.dshmizar.push

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.shirazu.dshmizar.domain.InteractionsLink
import me.shirazu.dshmizar.domain.SocketInteractionsLink
import me.shirazu.dshmizar.store.ActivityStore
import me.shirazu.dshmizar.store.EncryptedAccountStore
import me.shirazu.dshmizar.store.EncryptedCredentialStore
import me.shirazu.mizar.kit.AcceptanceResult
import me.shirazu.mizar.kit.ApprovalOutcome
import me.shirazu.mizar.kit.CredentialStore
import me.shirazu.mizar.kit.MizarConnection
import me.shirazu.mizar.kit.PairedHost
import me.shirazu.mizar.kit.PendingInteractions
import me.shirazu.mizar.kit.ServerFrame
import me.shirazu.mizar.kit.ServerScope
import me.shirazu.mizar.kit.ServerSelection
import me.shirazu.mizar.kit.account.AccountIdentity
import me.shirazu.mizar.kit.account.AccountStoring

private const val EXECUTION_TIMEOUT_MILLIS = 25_000L
private const val REQUEST_TIMEOUT_MILLIS = 6_000L
private const val HANDSHAKE_TIMEOUT_MILLIS = 7_000L

data class PushApprovalTarget(
    val identity: PushPairIdentity,
    val eventId: String,
    val sessionId: String?,
    val requestId: String,
    val outcome: ApprovalOutcome,
)

sealed interface PushApprovalResult {
    data object Answered : PushApprovalResult

    data object AlreadyHandled : PushApprovalResult

    data object NotPending : PushApprovalResult

    /** The request still exists but submission is already claimed or unconfirmed. */
    data object NeedsReview : PushApprovalResult

    data object PairingMissing : PushApprovalResult

    data object HostUnreachable : PushApprovalResult

    data class Failed(val message: String) : PushApprovalResult
}

/**
 * Executes one authenticated lock-screen answer.
 *
 * This never sends the v1 payload back to the host. It loads the existing local
 * pairing, opens a short-lived socket, verifies the canonical host and device, reads
 * the host's current interactions, and only then sends `approval.answer`.
 */
class PushApprovalExecutor internal constructor(
    private val credentials: CredentialStore,
    private val accounts: AccountStoring,
    private val stateStore: PushStateStore,
    private val connector: PushApprovalConnector = MizarPushApprovalConnector(),
    private val selection: () -> ServerSelection = { ServerSelection.official },
) {
    constructor(context: Context) : this(
        credentials = EncryptedCredentialStore(context),
        accounts = EncryptedAccountStore(context),
        stateStore = pushStateStore(context),
        selection = { ActivityStore(context).serverSelection() },
    )

    suspend fun execute(target: PushApprovalTarget): PushApprovalResult {
        val currentSelection = selection()
        val account = accounts.load()
        val host = ServerScope.currentHosts(
            hosts = credentials.loadAll(),
            selection = currentSelection,
            accountId = account?.profile?.id,
        ).singleOrNull { pairing ->
            pairing.pushIdentity() == target.identity
        } ?: return PushApprovalResult.PairingMissing
        val headers = if (currentSelection.isSelfHosted) {
            emptyMap()
        } else {
            AccountIdentity.headers(
                installId = accounts.installId,
                token = account?.token,
                relayBaseUrl = host.baseUrl,
            )
        }
        suspend fun pairingStillCurrent(): Boolean {
            val current = ServerScope.currentHosts(
                hosts = credentials.loadAll(),
                selection = selection(),
                accountId = accounts.load()?.profile?.id,
            ).singleOrNull { it.pushIdentity() == target.identity }
            return current?.storageKey == host.storageKey
        }

        var lastFailure: Throwable? = null
        return try {
            withTimeout(EXECUTION_TIMEOUT_MILLIS) {
                for (endpoint in host.endpoints) {
                    var connection: PushApprovalConnection? = null
                    try {
                        connection = connector.connect(host, endpoint, headers)
                        val welcome = connection.welcome
                        if (welcome.hostId != target.identity.hostId ||
                            welcome.deviceId != target.identity.deviceId
                        ) {
                            return@withTimeout PushApprovalResult.NotPending
                        }
                        val link = connection.interactions
                        val pending = link.pending()
                        if (!PushApprovalVerifier.contains(pending, target)) {
                            return@withTimeout PushApprovalResult.NotPending
                        }
                        if (!pairingStillCurrent()) {
                            return@withTimeout PushApprovalResult.PairingMissing
                        }
                        // Claim only after the fresh pending read proves the request
                        // still exists. A network failure before this line leaves the
                        // event retryable instead of silently consuming the action.
                        if (!stateStore.claimAction(target.identity, target.eventId)) {
                            return@withTimeout PushApprovalResult.NeedsReview
                        }
                        if (!pairingStillCurrent()) {
                            stateStore.releaseAction(target.identity, target.eventId)
                            return@withTimeout PushApprovalResult.PairingMissing
                        }
                        val payload = buildJsonObject {
                            put("requestId", target.requestId)
                            put("outcome", target.outcome.wire)
                        }
                        val answer = try {
                            link.answerApproval(payload)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            // The request may have reached the host. Keep the claim so
                            // a second notification action cannot submit another
                            // outcome; route the operator to the live pending card.
                            return@withTimeout PushApprovalResult.NeedsReview
                        }
                        return@withTimeout if (answer.accepted) {
                            PushApprovalResult.Answered
                        } else {
                            stateStore.releaseAction(target.identity, target.eventId)
                            PushApprovalResult.NotPending
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        lastFailure = error
                    } finally {
                        connection?.close()
                    }
                }
                PushApprovalResult.Failed(lastFailure?.toString() ?: "no address answered")
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            PushApprovalResult.HostUnreachable
        }
    }

}

internal interface PushApprovalConnector {
    suspend fun connect(
        host: PairedHost,
        endpoint: MizarConnection.Endpoint,
        headers: Map<String, String>,
    ): PushApprovalConnection
}

internal interface PushApprovalConnection {
    val welcome: ServerFrame.Welcome
    val interactions: InteractionsLink

    suspend fun close()
}

private class MizarPushApprovalConnector : PushApprovalConnector {
    override suspend fun connect(
        host: PairedHost,
        endpoint: MizarConnection.Endpoint,
        headers: Map<String, String>,
    ): PushApprovalConnection {
        val configuration = host.configurationFor(
            endpoint = endpoint,
            appVersion = null,
            deviceModel = "android-push-action",
            headers = headers,
        ).copy(
            requestTimeoutMillis = REQUEST_TIMEOUT_MILLIS,
            handshakeTimeoutMillis = HANDSHAKE_TIMEOUT_MILLIS,
        )
        val socket = MizarConnection(configuration)
        return try {
            val welcome = socket.connect()
            object : PushApprovalConnection {
                override val welcome: ServerFrame.Welcome = welcome
                override val interactions: InteractionsLink = SocketInteractionsLink(socket)
                override suspend fun close() = socket.disconnect()
            }
        } catch (error: Exception) {
            socket.disconnect()
            throw error
        }
    }
}

object PushApprovalVerifier {
    fun contains(pending: PendingInteractions, target: PushApprovalTarget): Boolean =
        pending.approvals.any { approval ->
            approval.requestId == target.requestId &&
                (target.sessionId == null || approval.sessionId == target.sessionId)
        }
}
