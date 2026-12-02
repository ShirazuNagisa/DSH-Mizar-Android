package me.shirazu.dshmizar.push

import android.content.Context
import com.google.firebase.messaging.RemoteMessage
import me.shirazu.dshmizar.store.ActivityStore
import me.shirazu.dshmizar.store.EncryptedAccountStore
import me.shirazu.dshmizar.store.EncryptedCredentialStore
import me.shirazu.dshmizar.store.FileSessionIndexStore
import me.shirazu.mizar.kit.CredentialStore
import me.shirazu.mizar.kit.ServerScope
import me.shirazu.mizar.kit.ServerSelection
import me.shirazu.mizar.kit.account.AccountStoring

/**
 * Receives one push event without opening a host socket.
 *
 * The caller must supply the matching local pairing before anything is persisted or
 * displayed. The payload carries no account or device token, and notification extras
 * carry only stable routing ids.
 */
class AndroidPushRouter(
    private val context: Context,
    private val credentials: CredentialStore = EncryptedCredentialStore(context),
    private val stateStore: PushStateStore = pushStateStore(context),
    private val accounts: AccountStoring = EncryptedAccountStore(context),
    private val selection: () -> ServerSelection = { ActivityStore(context).serverSelection() },
    private val now: () -> Long = System::currentTimeMillis,
) {
    suspend fun receive(data: Map<String, String>): PushRoutingResult {
        when (val decoded = AndroidPushDecoder.decode(data)) {
            AndroidPushDecode.Ignored -> return PushRoutingResult.Ignored
            is AndroidPushDecode.Decoded -> {
                val event = decoded.event
                val currentHosts = ServerScope.currentHosts(
                    hosts = credentials.loadAll(),
                    selection = selection(),
                    accountId = accounts.load()?.profile?.id,
                )
                val identity = when (
                    val pairing = PushPairingResolver.resolve(
                        hosts = currentHosts,
                        hostId = event.hostId,
                        deviceId = event.deviceId,
                    )
                ) {
                    PushPairingResolution.Missing -> return PushRoutingResult.Unmatched
                    PushPairingResolution.Ambiguous -> return PushRoutingResult.Unmatched
                    is PushPairingResolution.Resolved -> pairing.identity
                }
                val accepted = stateStore.accept(identity, event)
                if (accepted == PushAcceptResult.Duplicate) return PushRoutingResult.Duplicate
                accepted as PushAcceptResult.Accepted

                return when (event) {
                    is AndroidPushEvent.AlertEvent -> {
                        if (!isFresh(event.sentAtMillis)) {
                            PushRoutingResult.Stale
                        } else if (alertAllowed(context, event)) {
                            val posted = AndroidPushNotifications.show(context, identity, event)
                            PushRoutingResult.ShowAlert(posted)
                        } else {
                            PushRoutingResult.Suppressed
                        }
                    }

                    is AndroidPushEvent.ActivityEvent -> {
                        accepted.projection?.let { projection ->
                            if (accepted.projectionChanged) {
                                PushActivityNotification.render(context, identity, projection)
                            }
                        }
                        PushRoutingResult.Projection(accepted.projectionChanged)
                    }
                }
            }
        }
    }

    suspend fun receiveLegacy(message: RemoteMessage): Boolean {
        // A payload with a schema belongs to the v1 decoder. Silently ignoring a
        // future schema is safer than treating a status projection as a human alert.
        if (message.data.containsKey("schema")) return false

        val title = message.notification?.title ?: message.data["kind"] ?: "DSH-Mizar"
        val body = message.notification?.body ?: ""
        val sessionId = message.data["sessionId"]?.takeIf { it.isNotEmpty() }
        val currentHosts = ServerScope.currentHosts(
            hosts = credentials.loadAll(),
            selection = selection(),
            accountId = accounts.load()?.profile?.id,
        )
        if (currentHosts.isEmpty()) return false
        if (sessionId != null) {
            val indexStore = FileSessionIndexStore(context)
            val matchingHosts = currentHosts.count { host ->
                indexStore.load(host.storageKey)
                    ?.sessions
                    ?.any { it.sessionId == sessionId } == true
            }
            if (matchingHosts != 1 && !(matchingHosts == 0 && currentHosts.size == 1)) return false
        }
        val store = ActivityStore(context)
        when (message.data["kind"]) {
            "approval" -> if (!store.notifyApprovals()) return false
            "question" -> if (!store.notifyQuestions()) return false
            "turn-complete" -> if (!store.notifyCompleted() && !store.notifyInterrupted()) return false
        }
        Notifications.ensureChannel(context)
        return Notifications.show(context, title, body, sessionId)
    }

    private fun isFresh(sentAtMillis: Long): Boolean {
        val age = now() - sentAtMillis
        return age in -FUTURE_TOLERANCE_MILLIS..MAX_ALERT_AGE_MILLIS
    }

    private fun alertAllowed(context: Context, event: AndroidPushEvent.AlertEvent): Boolean {
        val store = ActivityStore(context)
        return when (event.kind) {
            AndroidPushEvent.Alert.Kind.APPROVAL -> store.notifyApprovals()
            AndroidPushEvent.Alert.Kind.QUESTION -> store.notifyQuestions()
            AndroidPushEvent.Alert.Kind.TURN_COMPLETE -> when (event.reason) {
                AndroidPushEvent.Alert.TurnReason.COMPLETED -> store.notifyCompleted()
                AndroidPushEvent.Alert.TurnReason.INTERRUPTED -> store.notifyInterrupted()
                null -> store.notifyCompleted() || store.notifyInterrupted()
            }
        }
    }

    private companion object {
        const val MAX_ALERT_AGE_MILLIS = 15 * 60 * 1_000L
        const val FUTURE_TOLERANCE_MILLIS = 5 * 60 * 1_000L
    }
}

sealed interface PushRoutingResult {
    data class ShowAlert(val posted: Boolean) : PushRoutingResult

    data class Projection(val changed: Boolean) : PushRoutingResult

    data object Duplicate : PushRoutingResult

    data object Ignored : PushRoutingResult

    data object Unmatched : PushRoutingResult

    data object Stale : PushRoutingResult

    data object Suppressed : PushRoutingResult
}
