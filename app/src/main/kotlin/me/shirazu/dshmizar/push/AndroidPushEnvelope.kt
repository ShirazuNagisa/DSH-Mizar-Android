package me.shirazu.dshmizar.push

import me.shirazu.mizar.kit.PairedHost
import me.shirazu.mizar.kit.RelayTier
import java.net.URI

const val ANDROID_PUSH_SCHEMA = "android-push-v1"

/**
 * The data-only push contract introduced for Android.
 *
 * Unknown schemas and malformed v1 events are ignored. That keeps a newer relay's
 * additive payload from turning into a misleading notification on an older app.
 */
sealed interface AndroidPushEvent {
    val hostId: String
    val deviceId: String
    val eventId: String
    val sentAtMillis: Long

    sealed interface Alert : AndroidPushEvent {
        val kind: Kind
        val title: String
        val body: String
        val revision: Long?
        val sessionId: String?
        val requestId: String?
        val callId: String?
        val reason: TurnReason?

        enum class Kind {
            APPROVAL,
            QUESTION,
            TURN_COMPLETE,
        }

        enum class TurnReason {
            COMPLETED,
            INTERRUPTED,
        }
    }

    data class AlertEvent(
        override val hostId: String,
        override val deviceId: String,
        override val eventId: String,
        override val sentAtMillis: Long,
        override val revision: Long?,
        override val kind: Alert.Kind,
        override val title: String,
        override val body: String,
        override val sessionId: String?,
        override val requestId: String?,
        override val callId: String?,
        override val reason: Alert.TurnReason?,
    ) : Alert

    data class ActivityEvent(
        override val hostId: String,
        override val deviceId: String,
        override val eventId: String,
        override val sentAtMillis: Long,
        val revision: Long,
        val state: State,
        val title: String?,
        val startedAtMillis: Long?,
        val sessionId: String?,
    ) : AndroidPushEvent {
        enum class State {
            ACTIVE,
            IDLE,
        }
    }
}

sealed interface AndroidPushDecode {
    data class Decoded(val event: AndroidPushEvent) : AndroidPushDecode

    data object Ignored : AndroidPushDecode
}

object AndroidPushDecoder {
    fun decode(data: Map<String, String>): AndroidPushDecode {
        if (data["schema"] != ANDROID_PUSH_SCHEMA) return AndroidPushDecode.Ignored

        val hostId = data.required("hostId", MAX_ID_LENGTH) ?: return AndroidPushDecode.Ignored
        val deviceId = data.required("deviceId", MAX_ID_LENGTH) ?: return AndroidPushDecode.Ignored
        val eventId = data.required("eventId", MAX_ID_LENGTH) ?: return AndroidPushDecode.Ignored
        val sentAtMillis = data.nonNegativeLong("sentAt") ?: return AndroidPushDecode.Ignored
        val sessionId = data.optional("sessionId", MAX_ID_LENGTH)

        return when (data["type"]) {
            "alert" -> decodeAlert(
                data = data,
                hostId = hostId,
                deviceId = deviceId,
                eventId = eventId,
                sentAtMillis = sentAtMillis,
                sessionId = sessionId,
            )

            "activity" -> decodeActivity(
                data = data,
                hostId = hostId,
                deviceId = deviceId,
                eventId = eventId,
                sentAtMillis = sentAtMillis,
                sessionId = sessionId,
            )

            else -> AndroidPushDecode.Ignored
        }
    }

    private fun decodeAlert(
        data: Map<String, String>,
        hostId: String,
        deviceId: String,
        eventId: String,
        sentAtMillis: Long,
        sessionId: String?,
    ): AndroidPushDecode {
        val kind = when (data["kind"]) {
            "approval" -> AndroidPushEvent.Alert.Kind.APPROVAL
            "question" -> AndroidPushEvent.Alert.Kind.QUESTION
            "turn-complete" -> AndroidPushEvent.Alert.Kind.TURN_COMPLETE
            else -> return AndroidPushDecode.Ignored
        }
        val title = data.required("title", MAX_TITLE_LENGTH) ?: return AndroidPushDecode.Ignored
        val body = data.requiredAllowEmpty("body", MAX_BODY_LENGTH) ?: return AndroidPushDecode.Ignored
        val revision = data.optionalNonNegativeLong("revision")
            ?: if (data.containsKey("revision")) return AndroidPushDecode.Ignored else null
        val requestId = data.optional("requestId", MAX_ID_LENGTH)
        val callId = data.optional("callId", MAX_ID_LENGTH)
        if (kind == AndroidPushEvent.Alert.Kind.APPROVAL && requestId == null) {
            return AndroidPushDecode.Ignored
        }
        if (kind == AndroidPushEvent.Alert.Kind.QUESTION && callId == null) {
            return AndroidPushDecode.Ignored
        }
        val reason = when (data["reason"]) {
            null -> null
            "completed" -> AndroidPushEvent.Alert.TurnReason.COMPLETED
            "interrupted" -> AndroidPushEvent.Alert.TurnReason.INTERRUPTED
            // Additive optional values are ignored, not allowed to invalidate the event.
            else -> null
        }
        return AndroidPushDecode.Decoded(
            AndroidPushEvent.AlertEvent(
                hostId = hostId,
                deviceId = deviceId,
                eventId = eventId,
                sentAtMillis = sentAtMillis,
                revision = revision,
                kind = kind,
                title = title,
                body = body,
                sessionId = sessionId,
                requestId = requestId,
                callId = callId,
                reason = reason,
            ),
        )
    }

    private fun decodeActivity(
        data: Map<String, String>,
        hostId: String,
        deviceId: String,
        eventId: String,
        sentAtMillis: Long,
        sessionId: String?,
    ): AndroidPushDecode {
        val revision = data.optionalNonNegativeLong("revision")
            ?: return AndroidPushDecode.Ignored
        val state = when (data["state"]) {
            "active" -> AndroidPushEvent.ActivityEvent.State.ACTIVE
            "idle" -> AndroidPushEvent.ActivityEvent.State.IDLE
            else -> return AndroidPushDecode.Ignored
        }
        val title = data.optional("title", MAX_TITLE_LENGTH)
        val startedAtMillis = data.optionalNonNegativeLong("startedAt")
            ?: if (data.containsKey("startedAt")) return AndroidPushDecode.Ignored else null
        return AndroidPushDecode.Decoded(
            AndroidPushEvent.ActivityEvent(
                hostId = hostId,
                deviceId = deviceId,
                eventId = eventId,
                sentAtMillis = sentAtMillis,
                revision = revision,
                state = state,
                title = title,
                startedAtMillis = startedAtMillis,
                sessionId = sessionId,
            ),
        )
    }

    private fun Map<String, String>.required(key: String, maxLength: Int): String? =
        optional(key, maxLength)?.takeIf { it.isNotBlank() }

    private fun Map<String, String>.requiredAllowEmpty(key: String, maxLength: Int): String? {
        val value = this[key] ?: return null
        if (value.length > maxLength) return null
        return value
    }

    private fun Map<String, String>.optional(key: String, maxLength: Int): String? {
        val value = this[key]?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return value.takeIf { it.length <= maxLength }
    }

    private fun Map<String, String>.nonNegativeLong(key: String): Long? =
        this[key]?.trim()?.toLongOrNull()?.takeIf { it >= 0L }

    private fun Map<String, String>.optionalNonNegativeLong(key: String): Long? =
        this[key]?.trim()?.takeIf { it.isNotEmpty() }?.toLongOrNull()?.takeIf { it >= 0L }

    private const val MAX_ID_LENGTH = 256
    private const val MAX_TITLE_LENGTH = 2_048
    private const val MAX_BODY_LENGTH = 8_192
}

data class PushPairIdentity(
    val server: String,
    val hostId: String,
    val deviceId: String,
) {
    val key: String get() = "$server\u0000$hostId\u0000$deviceId"

    val activityTag: String get() = "mizar-push-activity:$key"
}

sealed interface PushPairingResolution {
    data class Resolved(val pairing: PairedHost, val identity: PushPairIdentity) : PushPairingResolution

    data object Missing : PushPairingResolution

    data object Ambiguous : PushPairingResolution
}

object PushPairingResolver {
    fun resolve(
        hosts: List<PairedHost>,
        hostId: String,
        deviceId: String,
    ): PushPairingResolution {
        val matches = hosts.filter { it.hostId == hostId && it.deviceId == deviceId }
        return when (matches.size) {
            0 -> PushPairingResolution.Missing
            1 -> matches.single().let {
                PushPairingResolution.Resolved(it, it.pushIdentity())
            }

            else -> PushPairingResolution.Ambiguous
        }
    }
}

fun PairedHost.pushIdentity(): PushPairIdentity =
    PushPairIdentity(
        server = serverIdentity(),
        hostId = hostId,
        deviceId = deviceId,
    )

private fun PairedHost.serverIdentity(): String {
    val endpointIdentity = endpointIdentity()
    return serverScope
        ?.takeIf { it.isNotBlank() }
        ?.let { "$it@$endpointIdentity" }
        ?: endpointIdentity
}

private fun PairedHost.endpointIdentity(): String {
    val relayOrigin = baseUrl?.let(RelayTier::canonicalOrigin)
    if (relayOrigin != null) return "relay:$relayOrigin"

    val direct = authority?.trim()?.lowercase()?.trimEnd('/')
    if (!direct.isNullOrEmpty()) return "direct:$direct"

    val fallback = runCatching {
        URI(baseUrl).let { uri ->
            val scheme = uri.scheme?.lowercase() ?: "https"
            val host = uri.host?.lowercase()
            if (host == null) null else {
                val port = if (uri.port == -1) "" else ":${uri.port}"
                "$scheme://$host$port"
            }
        }
    }.getOrNull()
    return "endpoint:${fallback ?: "unknown"}"
}
