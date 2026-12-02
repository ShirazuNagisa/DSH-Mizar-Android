package me.shirazu.mizar.kit

import kotlinx.coroutines.runBlocking
import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files
import java.net.InetSocketAddress
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StashTest {
    @Serializable
    private data class Vectors(
        val derivation: Derivation,
        val envelopes: List<Envelope>,
    )

    @Serializable
    private data class Derivation(
        val token: String,
        val room: String,
        val tokenHash: String,
        val key: String,
        val cred: String,
    )

    @Serializable
    private data class Envelope(
        val name: String,
        val bundleId: String,
        val createdAt: Long,
        val nonce: String,
        val aad: String,
        val plaintext: String,
        val envelope: String,
    )

    private val vectors: Vectors by lazy {
        val path = System.getProperty("mizar.stash.vectors")
            ?: error("mizar.stash.vectors is not configured")
        WIRE_JSON.decodeFromString<Vectors>(File(path).readText())
    }

    private fun credentials() = requireNotNull(
        StashCredentials.from(vectors.derivation.token, vectors.derivation.room),
    )

    @Test
    fun `derivation matches the shared golden vector`() {
        val credentials = credentials()
        assertEquals(vectors.derivation.tokenHash, credentials.tokenHash)
        assertEquals(vectors.derivation.cred, credentials.cred)
        assertEquals(vectors.derivation.key, credentials.key.toHex())
    }

    @Test
    fun `sealing and opening reproduce the shared envelope bytes`() {
        val credentials = credentials()
        for (vector in vectors.envelopes) {
            val sealed = StashEnvelope.seal(
                plaintext = vector.plaintext.toByteArray(),
                key = credentials.key,
                nonce = vector.nonce.hexBytes(),
                aad = vector.aad,
            )
            assertEquals(vector.envelope, Base64.getEncoder().encodeToString(sealed), vector.name)
            val opened = StashEnvelope.open(
                Base64.getDecoder().decode(vector.envelope),
                credentials.key,
                vector.aad,
            )
            assertEquals(vector.plaintext, opened.toString(Charsets.UTF_8), vector.name)
        }
    }

    @Test
    fun `API 26 compatibility provider reproduces the same golden bytes`() {
        assertTrue(StashEnvelope.hasCompatibilityProvider())
        val credentials = credentials()
        for (vector in vectors.envelopes) {
            val sealed = StashEnvelope.sealWithCompatibilityProvider(
                plaintext = vector.plaintext.toByteArray(),
                key = credentials.key,
                nonce = vector.nonce.hexBytes(),
                aad = vector.aad,
            )
            assertEquals(vector.envelope, Base64.getEncoder().encodeToString(sealed), vector.name)
            assertEquals(
                vector.plaintext,
                StashEnvelope.openWithCompatibilityProvider(
                    envelope = sealed,
                    key = credentials.key,
                    aad = vector.aad,
                ).toString(Charsets.UTF_8),
            )
        }
    }

    @Test
    fun `bad AAD and unknown versions are rejected`() {
        val vector = vectors.envelopes.first()
        val credentials = credentials()
        val envelope = Base64.getDecoder().decode(vector.envelope)
        val wrongAad = runCatching {
            StashEnvelope.open(envelope, credentials.key, vector.aad + "|x")
        }
        assertEquals(StashException.AuthenticationFailed, wrongAad.exceptionOrNull())

        val newer = envelope.copyOf().also { it[0] = 2 }
        val unsupported = runCatching {
            StashEnvelope.open(newer, credentials.key, vector.aad)
        }
        assertEquals(StashException.UnsupportedVersion, unsupported.exceptionOrNull())
    }

    @Test
    fun `bundle decodes full width epoch and canonical session binding`() {
        val vector = vectors.envelopes.first()
        val credentials = credentials()
        val pulled = StashPulledEnvelope(
            bundleId = vector.bundleId,
            sessionId = "dsh:session-76fadc3d-4383-4ede-8bbf-39b0fcdea9fd",
            createdAt = vector.createdAt,
            envelope = Base64.getDecoder().decode(vector.envelope),
        )
        val client = StashClient(
            relayBaseUrl = "https://relay.example.com/r/${credentials.room}",
            credentials = credentials,
            hostId = "host-fixture-0001",
            deviceId = "dev-fixture-0001",
            transport = StubTransport(200, "{}".toByteArray()),
        )
        val bundle = assertNotNull(client.open(pulled))
        assertEquals(7, bundle.epoch)
        assertEquals("改好了。", bundle.turns.single().bodyText)

        assertNull(client.open(pulled.copy(sessionId = "dsh:another-session")))
        assertNull(client.open(pulled.copy(createdAt = vector.createdAt + 1)))
    }

    @Test
    fun `pull is bounded and ack posts the durable ids`() = runBlocking {
        val vector = vectors.envelopes.first()
        val credentials = credentials()
        val transport = RecordingTransport(
            pullBody = """
                {"bundles":[{
                  "bundleId":"${vector.bundleId}",
                  "sessionId":"dsh:session-76fadc3d-4383-4ede-8bbf-39b0fcdea9fd",
                  "createdAt":${vector.createdAt},
                  "bytes":1,
                  "envelope":"${vector.envelope}"
                }]}
            """.trimIndent().toByteArray(),
        )
        val client = StashClient(
            relayBaseUrl = "https://relay.example.com/r/${credentials.room}/",
            credentials = credentials,
            hostId = "host-fixture-0001",
            deviceId = "dev-fixture-0001",
            transport = transport,
        )

        val result = assertIs<StashPullResult.Bundles>(client.pull(max = 999))
        assertEquals(1, result.items.size)
        assertTrue(transport.requests.single().url.endsWith("/stash/v1/pull?max=32"))
        assertEquals(credentials.cred, transport.requests.single().headers["x-stash-cred"])

        client.ack(listOf(vector.bundleId, vector.bundleId, " "))
        val ack = transport.requests.last()
        assertTrue(java.net.URI(ack.url).path.endsWith("/stash/v1/ack"))
        assertEquals(
            vector.bundleId,
            WIRE_JSON.parseToJsonElement(ack.body!!.toString(Charsets.UTF_8))
                .jsonObject["bundleIds"]!!.jsonArray.single().jsonPrimitive.content,
        )
    }

    @Test
    fun `a 404 is quiet and temporary failure remains retryable`() = runBlocking {
        val credentials = credentials()
        val quiet = StashClient(
            relayBaseUrl = "https://relay.example.com/r/${credentials.room}",
            credentials = credentials,
            hostId = "host-fixture-0001",
            deviceId = "dev-fixture-0001",
            transport = StubTransport(404, ByteArray(0)),
        )
        assertEquals(StashPullResult.NotAvailable, quiet.pull())

        val failing = StashClient(
            relayBaseUrl = "https://relay.example.com/r/${credentials.room}",
            credentials = credentials,
            hostId = "host-fixture-0001",
            deviceId = "dev-fixture-0001",
            transport = StubTransport(503, ByteArray(0)),
        )
        val error = runCatching { failing.pull() }.exceptionOrNull()
        assertEquals(StashException.HttpStatus(503), error)
    }

    @Test
    fun `hello advertises stash capability and can omit it explicitly`() {
        val withIt = WIRE_JSON.parseToJsonElement(Frames.encodeHello("mz_x")).jsonObject
        assertEquals(
            listOf("stash.v1"),
            withIt["capabilities"]!!.jsonArray.map { it.jsonPrimitive.content },
        )
        val without = WIRE_JSON.parseToJsonElement(
            Frames.encodeHello("mz_x", capabilities = emptyList()),
        ).jsonObject
        assertFalse(without.containsKey("capabilities"))
    }

    @Test
    fun `cache merge is idempotent and projects only missing turns`() {
        val bundle = StashBundle(
            bundleId = "desktop-bundle",
            room = vectors.derivation.room,
            hostId = "host-fixture-0001",
            deviceId = "dev-fixture-0001",
            epoch = 7,
            createdAt = 1_795_088_046_248,
            turns = listOf(
                StashTurn(
                    sessionId = "dsh:session",
                    turn = 12,
                    startedAt = 1_795_087_000_000,
                    endedAt = 1_795_088_000_000,
                    state = 11,
                    entries = listOf(
                        StreamEntry(55, 5, "我先看一下…"),
                        StreamEntry(58, 6, "改好了。", isFinal = true),
                    ),
                ),
            ),
        )
        val batch = StashIngestBatch(
            bundles = listOf(bundle),
            pulledIds = listOf("relay-bundle"),
            now = 1_795_088_100_000,
        )
        val first = StashCache.merge(
            current = null,
            hostId = "host-fixture-0001",
            credentialEpoch = "epoch-a",
            batch = batch,
        )
        val second = StashCache.merge(
            current = first,
            hostId = "host-fixture-0001",
            credentialEpoch = "epoch-a",
            batch = batch,
        )
        assertEquals(1, second.replays.size)
        assertEquals(1, second.sessionIndex.size)
        assertEquals(listOf("relay-bundle"), second.pendingAcks.map { it.bundleId })

        val restored = StashCache.restoredPage(first, "dsh:session", emptySet(), batch.now)
        val turn = Conversation.turns(restored).single()
        assertEquals(12, turn.turn)
        assertEquals("completed", turn.endedReason)
        assertEquals(listOf("改好了。"), turn.steps.mapNotNull { (it as? ConversationItem.Message)?.text })

        assertTrue(StashCache.restoredPage(first, "dsh:session", setOf(12), batch.now).records.isEmpty())
        assertEquals(
            listOf("我先看一下…"),
            StashCache.processItems(first, "dsh:session", setOf(12), batch.now)
                .mapNotNull { (it as? ConversationItem.Activity)?.label },
        )
    }

    @Test
    fun `atomic stash commit survives reload and ACK clears only after success`() = runBlocking {
        val directory = Files.createTempDirectory("android-stash-store").toFile()
        val store = StashFileStore(directory)
        val bundle = StashBundle(
            bundleId = "desktop",
            room = vectors.derivation.room,
            hostId = "host",
            deviceId = "device",
            createdAt = 10,
            turns = emptyList(),
        )
        store.ingest(
            hostId = "host",
            credentialEpoch = "epoch-a",
            batch = StashIngestBatch(
                bundles = listOf(bundle),
                pulledIds = listOf("relay-id"),
                now = 100,
            ),
        )

        val reloaded = StashFileStore(directory)
        assertEquals(listOf("relay-id"), reloaded.pendingAckIds("host", "epoch-a"))
        assertEquals(emptyList(), reloaded.pendingAckIds("host", "epoch-b"))
        reloaded.acknowledge("host", "epoch-a", listOf("relay-id"))
        assertEquals(emptyList(), StashFileStore(directory).pendingAckIds("host", "epoch-a"))
        directory.deleteRecursively()
    }

    @Test
    fun `stash transport refuses redirects and bounds reads without content length`() = runBlocking {
        val stolenHits = AtomicInteger()
        val target = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        target.createContext("/stolen") { exchange ->
            stolenHits.incrementAndGet()
            exchange.sendResponseHeaders(200, -1)
            exchange.close()
        }
        target.start()

        val source = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        source.createContext("/redirect") { exchange ->
            exchange.responseHeaders.add(
                "Location",
                "http://127.0.0.1:${target.address.port}/stolen",
            )
            exchange.sendResponseHeaders(302, -1)
            exchange.close()
        }
        source.createContext("/large") { exchange ->
            exchange.sendResponseHeaders(200, 0)
            exchange.responseBody.write(ByteArray(32) { it.toByte() })
            exchange.close()
        }
        source.createContext("/declared") { exchange ->
            exchange.sendResponseHeaders(200, 32)
            exchange.responseBody.write(ByteArray(32) { it.toByte() })
            exchange.close()
        }
        source.start()
        try {
            val transport = OkHttpStashTransport(
                client = okhttp3.OkHttpClient.Builder()
                    .followRedirects(true)
                    .followSslRedirects(true)
                    .build(),
                maxBodyBytes = 16,
            )
            val redirected = transport.execute(
                method = "GET",
                url = "http://127.0.0.1:${source.address.port}/redirect",
                headers = mapOf(
                    "authorization" to "Bearer account",
                    "x-stash-cred" to "stash-credential",
                ),
            )
            assertEquals(302, redirected.status)
            assertEquals(0, stolenHits.get())

            val error = runCatching {
                transport.execute(
                    method = "GET",
                    url = "http://127.0.0.1:${source.address.port}/large",
                    headers = emptyMap(),
                )
            }.exceptionOrNull()
            assertEquals(StashException.ResponseTooLarge, error)

            val declared = runCatching {
                transport.execute(
                    method = "GET",
                    url = "http://127.0.0.1:${source.address.port}/declared",
                    headers = emptyMap(),
                )
            }.exceptionOrNull()
            assertEquals(StashException.ResponseTooLarge, declared)
        } finally {
            source.stop(0)
            target.stop(0)
        }
    }

    private class StubTransport(
        private val status: Int,
        private val body: ByteArray,
    ) : StashHttpTransport {
        override suspend fun execute(
            method: String,
            url: String,
            headers: Map<String, String>,
            body: ByteArray?,
        ) = StashHttpResponse(status, this.body)
    }

    private class RecordingTransport(private val pullBody: ByteArray) : StashHttpTransport {
        data class Seen(val method: String, val url: String, val headers: Map<String, String>, val body: ByteArray?)
        val requests = mutableListOf<Seen>()

        override suspend fun execute(
            method: String,
            url: String,
            headers: Map<String, String>,
            body: ByteArray?,
        ): StashHttpResponse {
            requests += Seen(method, url, headers, body)
            return when {
                url.contains("/stash/v1/pull") -> StashHttpResponse(200, pullBody)
                url.contains("/stash/v1/ack") -> StashHttpResponse(200, "{\"deleted\":1}".toByteArray())
                else -> StashHttpResponse(404, ByteArray(0))
            }
        }
    }

    private fun String.hexBytes(): ByteArray =
        chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
