package me.shirazu.mizar.kit

import java.net.URI

/** Keeps stored credentials and host-local caches inside their relay/account scope. */
object ServerScope {
    fun storageKey(host: PairedHost): String {
        val localId = host.pairingId?.takeIf { it.isNotBlank() } ?: host.hostId
        return host.serverScope?.takeIf { it.isNotBlank() }?.let { "$it|$localId" } ?: localId
    }

    /**
     * Pairings that may be used by the current server and account.
     *
     * Unscoped records are intentionally excluded. They can be persisted into a
     * scope only by the app's foreground migration path, after the stored selection
     * and account session have been loaded. A cold-start notification or approval
     * action must never guess which account an old unscoped pairing belonged to.
     */
    fun currentHosts(
        hosts: List<PairedHost>,
        selection: ServerSelection,
        accountId: String?,
    ): List<PairedHost> {
        if (!selection.isSelfHosted && accountId.isNullOrBlank()) return emptyList()
        val currentScope = selection.scope(accountId)
        return hosts
            .filter { it.serverScope == currentScope }
            .sortedBy { it.pairedAtMillis }
    }

    /** Reuse an account-created pairing instead of minting a second storage identity. */
    fun accountDesktopPairing(
        hosts: List<PairedHost>,
        serverScope: String,
        accountDesktopId: String,
    ): PairedHost? = hosts
        .filter {
            it.serverScope == serverScope &&
                it.accountDesktopId == accountDesktopId
        }
        .maxByOrNull { it.pairedAtMillis }

    /** Reuse a manual pairing when the canonical host and phone identity are unchanged. */
    fun manualPairing(
        hosts: List<PairedHost>,
        serverScope: String,
        hostId: String,
        deviceId: String,
    ): PairedHost? = hosts
        .filter {
            it.serverScope == serverScope &&
                it.hostId == hostId &&
                it.deviceId == deviceId
        }
        .maxByOrNull { it.pairedAtMillis }

    /** Scope inferred for a pairing written before server scoping existed. */
    fun inferLegacy(
        host: PairedHost,
        selection: ServerSelection,
    ): String? {
        val relayOrigin = host.baseUrl?.let(::origin)
        if (!selection.isSelfHosted) return null
        return selection.normalizedOrigin
            ?.takeIf { relayOrigin == it }
            ?.let(selection::scope)
    }

    fun origin(value: String): String? {
        val uri = runCatching { URI(value.trim()) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        val host = uri.host?.lowercase() ?: return null
        val port = if (uri.port > 0) ":${uri.port}" else ""
        return "$scheme://$host$port"
    }
}
