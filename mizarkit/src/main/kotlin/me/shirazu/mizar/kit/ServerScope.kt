package me.shirazu.mizar.kit

import java.net.URI

/** Keeps stored credentials and host-local caches inside their relay/account scope. */
object ServerScope {
    fun storageKey(host: PairedHost): String =
        host.serverScope?.takeIf { it.isNotBlank() }?.let { "$it|${host.hostId}" } ?: host.hostId

    /** Scope inferred for a pairing written before server scoping existed. */
    fun inferLegacy(
        host: PairedHost,
        selection: ServerSelection,
        accountId: String?,
    ): String? {
        val relayOrigin = host.baseUrl?.let(::origin)
        return when {
            selection.isSelfHosted -> selection.normalizedOrigin?.takeIf { relayOrigin == it }?.let(selection::scope)
            relayOrigin == null || RelayTier.isPublicRelay(relayOrigin) -> selection.scope(accountId)
            else -> "selfhost:$relayOrigin"
        }
    }

    fun origin(value: String): String? {
        val uri = runCatching { URI(value.trim()) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        val host = uri.host?.lowercase() ?: return null
        val port = if (uri.port > 0) ":${uri.port}" else ""
        return "$scheme://$host$port"
    }
}
