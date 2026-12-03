package me.shirazu.mizar.kit

import java.net.URI
import java.util.Locale

/** Which relay product this client is configured to use. */
enum class ServerMode {
    OFFICIAL,
    SELF_HOSTED,
}

/**
 * The persisted relay choice.
 *
 * The origin is normalised only when it is dialled. Keeping the typed spelling in
 * settings preserves useful input while a self-hosted origin is being edited.
 */
data class ServerSelection(
    val mode: ServerMode = ServerMode.OFFICIAL,
    val origin: String = "",
    val pin: String = "",
) {
    val isSelfHosted: Boolean get() = mode == ServerMode.SELF_HOSTED

    /**
     * A canonical `https://host[:port]` origin, or `null`.
     *
     * A relay origin cannot have a path, query, fragment or user-info: every
     * contract endpoint is appended directly to this value.
     */
    val normalizedOrigin: String?
        get() {
            var value = origin.trim()
            if (value.isEmpty() || value.any(Char::isWhitespace)) return null
            if (!value.contains("://")) value = "https://$value"
            val uri = runCatching { URI(value) }.getOrNull() ?: return null
            if (uri.scheme?.lowercase(Locale.ROOT) != "https") return null
            if (uri.userInfo != null || uri.query != null || uri.fragment != null) return null
            val host = uri.host?.lowercase(Locale.ROOT)?.takeIf { it.isNotBlank() } ?: return null
            if (uri.rawPath.orEmpty().let { it.isNotEmpty() && it != "/" }) return null
            val authority = if (host.contains(':')) "[$host]" else host
            val port = if (uri.port > 0) ":${uri.port}" else ""
            return "https://$authority$port"
        }

    /** The opaque namespace used for credentials and host-local caches. */
    fun scope(accountId: String? = null): String = when (mode) {
        ServerMode.SELF_HOSTED -> "selfhost:${normalizedOrigin.orEmpty()}"
        ServerMode.OFFICIAL -> "official:${accountId?.takeIf { it.isNotBlank() } ?: "signed-out"}"
    }

    companion object {
        val official = ServerSelection()
    }
}

/** One computer currently online on a self-hosted relay. */
data class SelfHostedDesktop(
    val room: String,
    val deviceId: String = "",
    val name: String = "Computer",
    val platform: String? = null,
    val onlineSince: Long? = null,
) {
    val id: String get() = deviceId.ifBlank { room }
}
