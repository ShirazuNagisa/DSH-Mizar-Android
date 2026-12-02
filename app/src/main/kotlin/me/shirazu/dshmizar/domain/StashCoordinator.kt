package me.shirazu.dshmizar.domain

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.shirazu.mizar.kit.PairedHost
import me.shirazu.mizar.kit.StashCache
import me.shirazu.mizar.kit.StashCacheState
import me.shirazu.mizar.kit.StashClient
import me.shirazu.mizar.kit.StashCredentials
import me.shirazu.mizar.kit.StashEnvelope
import me.shirazu.mizar.kit.StashException
import me.shirazu.mizar.kit.StashHttpTransport
import me.shirazu.mizar.kit.StashIngestBatch
import me.shirazu.mizar.kit.StashOpenResult
import me.shirazu.mizar.kit.StashPersistence
import me.shirazu.mizar.kit.StashPullResult

enum class StashDeferredReason {
    CREDENTIAL_UNAVAILABLE,
    CRYPTO_UNAVAILABLE,
    PERSISTENCE_FAILURE,
    NETWORK_TEMPORARY,
}

/** What one opportunistic stash reconciliation did. */
data class StashSyncResult(
    val state: StashCacheState?,
    val pulled: Int = 0,
    val opened: Int = 0,
    val ackPending: Boolean = false,
    val deferred: StashDeferredReason? = null,
)

/**
 * The phone-side transaction around stash.
 *
 * The bytes are committed (replay, inferred index, pending ACK) before the ACK
 * request is attempted. A failed ACK therefore leaves a replayable obligation for
 * the next launch instead of losing a letter the relay still considers unread.
 */
internal class StashCoordinator(
    private val store: StashPersistence,
    private val sessionHeaders: (PairedHost) -> Map<String, String>,
    private val note: (String) -> Unit,
    private val transport: StashHttpTransport,
    private val now: () -> Long = System::currentTimeMillis,
    private val pullIntervalMillis: Long = 60_000,
) {
    private val mutex = Mutex()
    private val lastPullAt = mutableMapOf<String, Long>()
    private val states = mutableMapOf<String, StashCacheState>()

    suspend fun restore(host: PairedHost): StashCacheState? {
        val epoch = epoch(host) ?: return null
        return store.load(host.storageKey, epoch).also { states[host.storageKey] = it }
    }

    fun state(storageKey: String): StashCacheState? = states[storageKey]

    /**
     * Flush ACK obligations, then optionally pull one bounded batch.
     *
     * [force] is used by the explicit recovery control. Ordinary launches,
     * reconnects and foreground returns share the per-host 60 second throttle.
     */
    suspend fun pull(
        host: PairedHost,
        knownHostSessionIds: Set<String>,
        force: Boolean = false,
    ): StashSyncResult? = mutex.withLock {
        if (!StashEnvelope.isSupported()) {
            return@withLock StashSyncResult(
                state = state(host.storageKey),
                deferred = StashDeferredReason.CRYPTO_UNAVAILABLE,
            )
        }
        if (host.baseUrl.isNullOrBlank()) {
            return@withLock state(host.storageKey)?.let(::StashSyncResult)
        }
        val client = client(host)
        if (client == null) {
            return@withLock StashSyncResult(
                state = state(host.storageKey),
                deferred = StashDeferredReason.CREDENTIAL_UNAVAILABLE,
            )
        }
        val epoch = client.credentials.credentialEpoch
        val started = now()
        val previous = lastPullAt[host.storageKey]
        if (!force && previous != null && started - previous in 0 until pullIntervalMillis) {
            return@withLock state(host.storageKey)?.let(::StashSyncResult)
        }
        lastPullAt[host.storageKey] = started

        var ackPending = false
        try {
            ackPending = flushPendingAcksLocked(host, client, epoch)
            val pulled = try {
                client.pull()
            } catch (_: Throwable) {
                note("stash: temporary network failure; pending work kept")
                return@withLock StashSyncResult(
                    state = state(host.storageKey),
                    ackPending = ackPending,
                    deferred = StashDeferredReason.NETWORK_TEMPORARY,
                )
            }
            when (pulled) {
                StashPullResult.NotAvailable -> Unit
                is StashPullResult.Bundles -> {
                    val results = pulled.items.map { it to client.openResult(it) }
                    if (results.any { (_, result) -> result is StashOpenResult.Deferred }) {
                        note("stash: local crypto/key unavailable; relay letters kept")
                        return@withLock StashSyncResult(
                            state = state(host.storageKey),
                            pulled = pulled.items.size,
                            ackPending = ackPending,
                            deferred = StashDeferredReason.CRYPTO_UNAVAILABLE,
                        )
                    }
                    val opened = results.mapNotNull { (_, result) ->
                        (result as? StashOpenResult.Opened)?.bundle
                    }
                    val maxBundleId = pulled.items.map { it.bundleId }.filter(String::isNotBlank).toSet()
                    val openIdSet = opened.mapTo(HashSet()) { it.bundleId }
                    // Persist all recovered data and every pulled id together. This
                    // is the commit point after which an ACK is allowed.
                    val next = try {
                        store.ingest(
                            hostId = host.storageKey,
                            credentialEpoch = epoch,
                            batch = StashIngestBatch(
                                bundles = opened,
                                pulledIds = maxBundleId.toList(),
                                knownHostSessionIds = knownHostSessionIds,
                                now = now(),
                            ),
                        )
                    } catch (_: Throwable) {
                        // The relay still owns every letter: no commit, no ACK.
                        note("stash: local persistence failed; relay letters kept")
                        return@withLock StashSyncResult(
                            state = state(host.storageKey),
                            pulled = pulled.items.size,
                            opened = opened.size,
                            ackPending = ackPending,
                            deferred = StashDeferredReason.PERSISTENCE_FAILURE,
                        )
                    }
                    states[host.storageKey] = next
                    if (maxBundleId.isNotEmpty()) {
                        ackPending = sendAck(client, epoch, host.storageKey, maxBundleId)
                    }
                    note(
                        "stash: ${pulled.items.size} pulled, ${opened.size} opened, " +
                            "${openIdSet.size} desktop ids",
                    )
                    return@withLock StashSyncResult(
                        state = next,
                        pulled = pulled.items.size,
                        opened = opened.size,
                        ackPending = ackPending,
                    )
                }
            }
            val current = store.load(host.storageKey, epoch)
            states[host.storageKey] = current
            StashSyncResult(state = current, ackPending = ackPending)
        } catch (_: Throwable) {
            note("stash: local state read failed; work kept")
            StashSyncResult(
                state = state(host.storageKey),
                ackPending = true,
                deferred = StashDeferredReason.PERSISTENCE_FAILURE,
            )
        }
    }

    suspend fun pruneIndex(host: PairedHost, knownHostSessionIds: Set<String>): StashCacheState? {
        val epoch = epoch(host) ?: return null
        val current = store.pruneIndex(host.storageKey, epoch, knownHostSessionIds)
        states[host.storageKey] = current
        return current
    }

    suspend fun remove(storageKey: String) {
        store.remove(storageKey)
        states.remove(storageKey)
        lastPullAt.remove(storageKey)
    }

    private suspend fun flushPendingAcksLocked(
        host: PairedHost,
        client: StashClient,
        epoch: String,
    ): Boolean {
        val pending = store.pendingAckIds(host.storageKey, epoch)
        if (pending.isEmpty()) return false
        return sendAck(client, epoch, host.storageKey, pending.toSet())
    }

    private suspend fun sendAck(
        client: StashClient,
        epoch: String,
        storageKey: String,
        ids: Set<String>,
    ): Boolean {
        if (ids.isEmpty()) return false
        return try {
            client.ack(ids)
            states[storageKey] = store.acknowledge(storageKey, epoch, ids)
            false
        } catch (error: StashException.HttpStatus) {
            if (error.status == 404) {
                // The relay has already forgotten the room or letters.
                states[storageKey] = store.acknowledge(storageKey, epoch, ids)
                false
            } else {
                note("stash: ACK failed temporarily (${error.status}); queue kept")
                true
            }
        } catch (_: Throwable) {
            note("stash: ACK failed temporarily; queue kept")
            true
        }
    }

    private fun client(host: PairedHost): StashClient? {
        val baseUrl = host.baseUrl?.takeIf { it.isNotBlank() } ?: return null
        return runCatching {
            StashClient(
                relayBaseUrl = baseUrl,
                hostId = host.hostId,
                deviceId = host.deviceId,
                deviceToken = host.deviceToken,
                sessionHeaders = sessionHeaders(host),
                transport = transport,
            )
        }.getOrNull()
    }

    private fun epoch(host: PairedHost): String? =
        host.baseUrl
            ?.let { base -> StashCredentials.fromRelayBaseUrl(base, host.deviceToken)?.credentialEpoch }
}
