package me.shirazu.dshmizar.domain

import kotlinx.coroutines.test.runTest
import me.shirazu.mizar.kit.PairedHost
import me.shirazu.mizar.kit.StashCacheState
import me.shirazu.mizar.kit.StashHttpResponse
import me.shirazu.mizar.kit.StashHttpTransport
import me.shirazu.mizar.kit.StashIngestBatch
import me.shirazu.mizar.kit.StashPersistence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Base64

class StashCoordinatorTest {
    @Test
    fun `local persistence failure is deferred without ACK`() = runTest {
        val transport = RecordingTransport(pullBody(permanentlyInvalidEnvelope()))
        val coordinator = StashCoordinator(
            store = FailingPersistence,
            sessionHeaders = { emptyMap() },
            note = {},
            transport = transport,
        )

        val result = coordinator.pull(
            host = host(),
            knownHostSessionIds = emptySet(),
            force = true,
        )

        assertEquals(StashDeferredReason.PERSISTENCE_FAILURE, result?.deferred)
        assertEquals(0, transport.ackCalls)
    }

    @Test
    fun `permanent bad format is ACKed only after committed ingest`() = runTest {
        val transport = RecordingTransport(pullBody(permanentlyInvalidEnvelope()))
        val store = MemoryPersistence()
        val coordinator = StashCoordinator(
            store = store,
            sessionHeaders = { emptyMap() },
            note = {},
            transport = transport,
        )

        val result = coordinator.pull(
            host = host(),
            knownHostSessionIds = emptySet(),
            force = true,
        )

        assertEquals(1, store.ingestCalls)
        assertEquals(1, transport.ackCalls)
        assertNull(result?.deferred)
        assertEquals(emptyList<String>(), store.pendingAckIds(host().hostId, store.epoch))
    }

    @Test
    fun `missing credential is deferred before any HTTP request`() = runTest {
        val transport = RecordingTransport(ByteArray(0))
        val coordinator = StashCoordinator(
            store = MemoryPersistence(),
            sessionHeaders = { emptyMap() },
            note = {},
            transport = transport,
        )
        val invalid = host().copy(deviceToken = "")

        val result = coordinator.pull(
            host = invalid,
            knownHostSessionIds = emptySet(),
            force = true,
        )

        assertEquals(StashDeferredReason.CREDENTIAL_UNAVAILABLE, result?.deferred)
        assertEquals(0, transport.calls)
    }

    @Test
    fun `ACK failure after commit is retried on the next launch`() = runTest {
        val store = MemoryPersistence()
        val firstTransport = RecordingTransport(
            pullBody = pullBody(permanentlyInvalidEnvelope()),
            ackStatus = 503,
        )
        StashCoordinator(
            store = store,
            sessionHeaders = { emptyMap() },
            note = {},
            transport = firstTransport,
        ).pull(host(), emptySet(), force = true)
        assertEquals(listOf("relay-1"), store.pendingAckIds(host().hostId, store.epoch))

        val retryTransport = RecordingTransport(
            pullBody = ByteArray(0),
            pullStatus = 404,
        )
        StashCoordinator(
            store = store,
            sessionHeaders = { emptyMap() },
            note = {},
            transport = retryTransport,
        ).pull(host(), emptySet(), force = true)

        assertEquals(1, retryTransport.ackCalls)
        assertEquals(emptyList<String>(), store.pendingAckIds(host().hostId, store.epoch))
    }

    @Test
    fun `the same host id loads separate stash state for each server scope`() = runTest {
        val store = ScopeRecordingPersistence()
        val coordinator = StashCoordinator(
            store = store,
            sessionHeaders = { emptyMap() },
            note = {},
            transport = RecordingTransport(ByteArray(0)),
        )
        val first = host().copy(serverScope = "official:user-1")
        val second = host().copy(serverScope = "official:user-2")

        coordinator.restore(first)
        coordinator.restore(second)

        assertEquals(listOf(first.storageKey, second.storageKey), store.loadedKeys)
    }

    private fun host() = PairedHost(
        hostId = "host-1",
        hostName = "Host",
        baseUrl = "https://relay.example/r/X43A3N64Q9FE",
        deviceId = "device-1",
        deviceToken = "mz_fixture000000000000000000000000000000000000000000",
    )

    private fun permanentlyInvalidEnvelope(): ByteArray =
        byteArrayOf(1, 0) + ByteArray(40)

    private fun pullBody(envelope: ByteArray): ByteArray = """
        {"bundles":[{
          "bundleId":"relay-1",
          "sessionId":"dsh:session",
          "createdAt":1795088046248,
          "bytes":${envelope.size},
          "envelope":"${Base64.getEncoder().encodeToString(envelope)}"
        }]}
    """.trimIndent().toByteArray()

    private class RecordingTransport(
        private val pullBody: ByteArray,
        private val pullStatus: Int = 200,
        private val ackStatus: Int = 200,
    ) : StashHttpTransport {
        var calls = 0
        var ackCalls = 0

        override suspend fun execute(
            method: String,
            url: String,
            headers: Map<String, String>,
            body: ByteArray?,
        ): StashHttpResponse {
            calls += 1
            return if (url.contains("/stash/v1/pull")) {
                StashHttpResponse(pullStatus, pullBody)
            } else {
                ackCalls += 1
                StashHttpResponse(ackStatus, "{\"deleted\":1}".toByteArray())
            }
        }
    }

    private object FailingPersistence : StashPersistence {
        override suspend fun load(hostId: String, credentialEpoch: String) =
            StashCacheState(hostId = hostId, credentialEpoch = credentialEpoch)

        override suspend fun ingest(
            hostId: String,
            credentialEpoch: String,
            batch: StashIngestBatch,
        ): StashCacheState = error("disk full")

        override suspend fun pruneIndex(
            hostId: String,
            credentialEpoch: String,
            knownHostSessionIds: Set<String>,
        ) = StashCacheState(hostId = hostId, credentialEpoch = credentialEpoch)

        override suspend fun pendingAckIds(hostId: String, credentialEpoch: String) = emptyList<String>()

        override suspend fun acknowledge(
            hostId: String,
            credentialEpoch: String,
            bundleIds: Collection<String>,
        ) = StashCacheState(hostId = hostId, credentialEpoch = credentialEpoch)

        override suspend fun remove(hostId: String) = Unit
    }

    private class MemoryPersistence : StashPersistence {
        val epoch = me.shirazu.mizar.kit.StashCredentials
            .from("mz_fixture000000000000000000000000000000000000000000", "X43A3N64Q9FE")!!
            .credentialEpoch
        private var state = StashCacheState(hostId = "host-1", credentialEpoch = epoch)
        var ingestCalls = 0

        override suspend fun load(hostId: String, credentialEpoch: String) = state

        override suspend fun ingest(
            hostId: String,
            credentialEpoch: String,
            batch: StashIngestBatch,
        ): StashCacheState {
            ingestCalls += 1
            state = me.shirazu.mizar.kit.StashCache.merge(
                current = state,
                hostId = hostId,
                credentialEpoch = credentialEpoch,
                batch = batch,
            )
            return state
        }

        override suspend fun pruneIndex(
            hostId: String,
            credentialEpoch: String,
            knownHostSessionIds: Set<String>,
        ): StashCacheState {
            state = me.shirazu.mizar.kit.StashCache.pruneIndex(state, knownHostSessionIds)
            return state
        }

        override suspend fun pendingAckIds(hostId: String, credentialEpoch: String) =
            state.pendingAcks.map { it.bundleId }

        override suspend fun acknowledge(
            hostId: String,
            credentialEpoch: String,
            bundleIds: Collection<String>,
        ): StashCacheState {
            state = state.copy(pendingAcks = state.pendingAcks.filterNot { it.bundleId in bundleIds })
            return state
        }

        override suspend fun remove(hostId: String) {
            state = StashCacheState(hostId = hostId, credentialEpoch = epoch)
        }
    }

    private class ScopeRecordingPersistence : StashPersistence {
        val loadedKeys = mutableListOf<String>()

        override suspend fun load(hostId: String, credentialEpoch: String): StashCacheState {
            loadedKeys += hostId
            return StashCacheState(hostId = hostId, credentialEpoch = credentialEpoch)
        }

        override suspend fun ingest(
            hostId: String,
            credentialEpoch: String,
            batch: StashIngestBatch,
        ) = StashCacheState(hostId = hostId, credentialEpoch = credentialEpoch)

        override suspend fun pruneIndex(
            hostId: String,
            credentialEpoch: String,
            knownHostSessionIds: Set<String>,
        ) = StashCacheState(hostId = hostId, credentialEpoch = credentialEpoch)

        override suspend fun pendingAckIds(hostId: String, credentialEpoch: String) = emptyList<String>()

        override suspend fun acknowledge(
            hostId: String,
            credentialEpoch: String,
            bundleIds: Collection<String>,
        ) = StashCacheState(hostId = hostId, credentialEpoch = credentialEpoch)

        override suspend fun remove(hostId: String) = Unit
    }
}
