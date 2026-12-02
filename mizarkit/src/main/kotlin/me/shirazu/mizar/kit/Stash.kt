package me.shirazu.mizar.kit

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.bouncycastle.jce.provider.BouncyCastleProvider
import java.net.URI
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Base64
import java.security.GeneralSecurityException
import javax.crypto.AEADBadTagException
import javax.crypto.BadPaddingException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The client capability the desktop needs before it writes an offline stash.
 *
 * This is sent at the top level of `hello`, not inside a payload. Advertising it
 * is also a promise that this build can process the envelope format below.
 */
const val MIZAR_STASH_CAPABILITY: String = "stash.v1"

/** Every capability this client advertises during `hello`. */
val MIZAR_CLIENT_CAPABILITIES: List<String>
    get() = if (StashEnvelope.isSupported()) listOf(MIZAR_STASH_CAPABILITY) else emptyList()

/** The room, token digest and two independent secrets derived from one pairing. */
data class StashCredentials(
    val room: String,
    val tokenHash: String,
    val key: ByteArray,
    val cred: String,
) {
    /**
     * Changes whenever the pairing token changes.
     *
     * Persistent stash records carry this value so records from a revoked or
     * re-paired credential can never be merged into the current conversation.
     */
    val credentialEpoch: String = sha256Hex("mizar/offline-stash/epoch:v1|$tokenHash|$room")

    override fun equals(other: Any?): Boolean =
        other is StashCredentials &&
            room == other.room &&
            tokenHash == other.tokenHash &&
            key.contentEquals(other.key) &&
            cred == other.cred &&
            credentialEpoch == other.credentialEpoch

    override fun hashCode(): Int {
        var result = room.hashCode()
        result = 31 * result + tokenHash.hashCode()
        result = 31 * result + key.contentHashCode()
        result = 31 * result + cred.hashCode()
        result = 31 * result + credentialEpoch.hashCode()
        return result
    }

    companion object {
        const val KEY_INFO: String = "mizar/offline-stash/v1"
        const val CRED_PREFIX: String = "mizar/offline-stash/cred:v1"

        fun from(deviceToken: String, room: String): StashCredentials? {
            if (deviceToken.isEmpty() || room.isEmpty()) return null
            val tokenHash = sha256Hex(deviceToken)
            val key = hkdfSha256(
                ikm = tokenHash.toByteArray(Charsets.UTF_8),
                salt = room.toByteArray(Charsets.UTF_8),
                info = KEY_INFO.toByteArray(Charsets.UTF_8),
                size = 32,
            )
            val cred = sha256Hex("$CRED_PREFIX$tokenHash$room")
            return StashCredentials(room = room, tokenHash = tokenHash, key = key, cred = cred)
        }

        fun fromRelayBaseUrl(relayBaseUrl: String, deviceToken: String): StashCredentials? =
            room(relayBaseUrl)?.let { from(deviceToken, it) }

        /** The final path component of a relay base URL. */
        fun room(relayBaseUrl: String): String? {
            val uri = runCatching { URI(relayBaseUrl.trim()) }.getOrNull() ?: return null
            if (uri.host.isNullOrEmpty()) return null
            return uri.path
                ?.split('/')
                ?.lastOrNull { it.isNotEmpty() }
                ?.takeIf { it.isNotEmpty() }
        }
    }
}

/** One envelope's version and AEAD binding. */
object StashEnvelope {
    const val VERSION: Int = 1
    const val NONCE_BYTES: Int = 12
    const val TAG_BYTES: Int = 16
    private const val HEADER_BYTES: Int = 2
    private val platformTransforms = listOf(
        "ChaCha20-Poly1305",
        "ChaCha20/Poly1305/NoPadding",
    )
    private val compatibilityProvider by lazy { BouncyCastleProvider() }
    @Volatile private var support: Boolean? = null

    /**
     * API 28 has the platform transform. API 26 and 27 fall back to the bundled
     * Bouncy Castle provider, which is an audited implementation of RFC 7539.
     */
    fun isSupported(): Boolean = support ?: synchronized(this) {
        support ?: run {
            val found = runCatching {
                initializeCipher(
                    mode = Cipher.ENCRYPT_MODE,
                    key = ByteArray(32),
                    nonce = ByteArray(NONCE_BYTES),
                    aad = "",
                )
            }.isSuccess
            support = found
            found
        }
    }

    fun aad(
        room: String,
        hostId: String,
        deviceId: String,
        bundleId: String,
        createdAt: Long,
    ): String = "v1|$room|$hostId|$deviceId|$bundleId|$createdAt"

    fun open(envelope: ByteArray, key: ByteArray, aad: String): ByteArray {
        if (envelope.size < HEADER_BYTES + NONCE_BYTES + TAG_BYTES) {
            throw StashException.MalformedEnvelope
        }
        if (envelope[0].toInt() and 0xff != VERSION) {
            throw StashException.UnsupportedVersion
        }
        val nonce = envelope.copyOfRange(HEADER_BYTES, HEADER_BYTES + NONCE_BYTES)
        val sealed = envelope.copyOfRange(HEADER_BYTES + NONCE_BYTES, envelope.size)
        return try {
            val cipher = initializeCipher(Cipher.DECRYPT_MODE, key, nonce, aad)
            cipher.doFinal(sealed)
        } catch (_: AEADBadTagException) {
            throw StashException.AuthenticationFailed
        } catch (_: BadPaddingException) {
            throw StashException.AuthenticationFailed
        } catch (_: java.security.NoSuchAlgorithmException) {
            throw StashException.CryptoUnavailable
        } catch (_: java.security.NoSuchProviderException) {
            throw StashException.CryptoUnavailable
        } catch (_: java.security.InvalidKeyException) {
            throw StashException.CryptoUnavailable
        } catch (_: GeneralSecurityException) {
            throw StashException.MalformedEnvelope
        }
    }

    /** Used by tests and future producers. The app itself only opens envelopes. */
    fun seal(plaintext: ByteArray, key: ByteArray, nonce: ByteArray, aad: String): ByteArray {
        require(nonce.size == NONCE_BYTES)
        val cipher = initializeCipher(Cipher.ENCRYPT_MODE, key, nonce, aad)
        val sealed = cipher.doFinal(plaintext)
        return byteArrayOf(VERSION.toByte(), 0) + nonce + sealed
    }

    internal fun hasCompatibilityProvider(): Boolean =
        runCatching {
            initializeCipher(
                mode = Cipher.ENCRYPT_MODE,
                key = ByteArray(32),
                nonce = ByteArray(NONCE_BYTES),
                aad = "",
                compatibilityOnly = true,
            )
        }.isSuccess

    internal fun sealWithCompatibilityProvider(
        plaintext: ByteArray,
        key: ByteArray,
        nonce: ByteArray,
        aad: String,
    ): ByteArray {
        require(nonce.size == NONCE_BYTES)
        val cipher = initializeCipher(
            mode = Cipher.ENCRYPT_MODE,
            key = key,
            nonce = nonce,
            aad = aad,
            compatibilityOnly = true,
        )
        return byteArrayOf(VERSION.toByte(), 0) + nonce + cipher.doFinal(plaintext)
    }

    internal fun openWithCompatibilityProvider(
        envelope: ByteArray,
        key: ByteArray,
        aad: String,
    ): ByteArray {
        val nonce = envelope.copyOfRange(HEADER_BYTES, HEADER_BYTES + NONCE_BYTES)
        val sealed = envelope.copyOfRange(HEADER_BYTES + NONCE_BYTES, envelope.size)
        val cipher = initializeCipher(
            mode = Cipher.DECRYPT_MODE,
            key = key,
            nonce = nonce,
            aad = aad,
            compatibilityOnly = true,
        )
        return cipher.doFinal(sealed)
    }

    private fun initializeCipher(
        mode: Int,
        key: ByteArray,
        nonce: ByteArray,
        aad: String,
        compatibilityOnly: Boolean = false,
    ): Cipher {
        var lastFailure: Throwable? = null
        if (!compatibilityOnly) {
            for (transform in platformTransforms) {
                try {
                    return Cipher.getInstance(transform).also { cipher ->
                        cipher.init(mode, SecretKeySpec(key, "ChaCha20"), IvParameterSpec(nonce))
                        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
                    }
                } catch (error: Throwable) {
                    lastFailure = error
                }
            }
        }
        for (transform in platformTransforms) {
            try {
                return Cipher.getInstance(transform, compatibilityProvider).also { cipher ->
                    cipher.init(mode, SecretKeySpec(key, "ChaCha20"), IvParameterSpec(nonce))
                    cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
                }
            } catch (error: Throwable) {
                lastFailure = error
            }
        }
        throw StashException.CryptoUnavailable.also { it.initCause(lastFailure) }
    }
}

/** One decrypted stash bundle, shaped like the wire document. */
@Serializable
data class StashBundle(
    val v: Int = 1,
    val bundleId: String = "",
    val room: String = "",
    val hostId: String = "",
    val deviceId: String = "",
    val epoch: Long = 0,
    val createdAt: Long = 0,
    val turns: List<StashTurn> = emptyList(),
) {
    companion object {
        /**
         * Decode the fields this client reads and tolerate newer optional keys.
         *
         * `epoch` is deliberately decoded as its signed bit pattern, matching
         * iOS: the old producer could write a full random 64-bit value, and a
         * Kotlin `Long` decoder would otherwise discard half of those bundles.
         */
        fun decode(plaintext: ByteArray): StashBundle? = runCatching {
            val root = WIRE_JSON.parseToJsonElement(plaintext.toString(Charsets.UTF_8)).jsonObject
            StashBundle(
                v = root.optionalInt("v") ?: 1,
                bundleId = root.optionalString("bundleId") ?: "",
                room = root.optionalString("room") ?: "",
                hostId = root.optionalString("hostId") ?: "",
                deviceId = root.optionalString("deviceId") ?: "",
                epoch = root.optionalLongBits("epoch") ?: 0,
                createdAt = root.optionalLong("createdAt") ?: 0,
                turns = root["turns"]?.jsonArray?.map { element ->
                    WIRE_JSON.decodeFromJsonElement<StashTurn>(element)
                }.orEmpty(),
            )
        }.getOrNull()
    }
}

/** One turn journal. `entries` is the same shape `session.stream` uses. */
@Serializable
data class StashTurn(
    val sessionId: String,
    val turn: Int,
    val startedAt: Long = 0,
    val endedAt: Long = 0,
    val state: Int = 0,
    val interval: Long = 0,
    val textSeq: Long = 0,
    val truncated: Boolean = false,
    val entries: List<StreamEntry> = emptyList(),
) {
    val replay: SessionStreamResult
        get() = SessionStreamResult(
            sessionId = sessionId,
            turn = turn,
            state = state,
            interval = interval,
            textSeq = textSeq,
            truncated = truncated,
            entries = entries,
        )

    val bodyText: String?
        get() {
            val finalEntry = entries.lastOrNull { it.isFinal } ?: return null
            return entries
                .filter { it.interval == finalEntry.interval }
                .joinToString(separator = "") { it.text }
                .takeIf { it.isNotEmpty() }
        }
}

/** One envelope as the relay hands it to a pull. */
data class StashPulledEnvelope(
    val bundleId: String,
    val sessionId: String,
    val createdAt: Long,
    val bytes: Int = 0,
    val envelope: ByteArray,
) {
    override fun equals(other: Any?): Boolean =
        other is StashPulledEnvelope &&
            bundleId == other.bundleId &&
            sessionId == other.sessionId &&
            createdAt == other.createdAt &&
            bytes == other.bytes &&
            envelope.contentEquals(other.envelope)

    override fun hashCode(): Int {
        var result = bundleId.hashCode()
        result = 31 * result + sessionId.hashCode()
        result = 31 * result + createdAt.hashCode()
        result = 31 * result + bytes
        result = 31 * result + envelope.contentHashCode()
        return result
    }
}

sealed interface StashPullResult {
    data class Bundles(val items: List<StashPulledEnvelope>) : StashPullResult

    /** Old relay, no room, no credential, or no letters. All mean "carry on". */
    data object NotAvailable : StashPullResult
}

sealed class StashException(message: String) : Exception(message) {
    data object BadUrl : StashException("the relay URL has no stash endpoint")
    data object MalformedEnvelope : StashException("the stash envelope is too short")
    data object UnsupportedVersion : StashException("the stash envelope version is unknown")
    data object AuthenticationFailed : StashException("the stash envelope did not authenticate")
    data object MalformedResponse : StashException("the stash response is malformed")
    data object ResponseTooLarge : StashException("the stash response exceeds the pull budget")
    data object CryptoUnavailable : StashException("ChaCha20-Poly1305 is unavailable")
    data object IdentityMismatch : StashException("the stash bundle belongs to another identity")
    data class HttpStatus(val status: Int) : StashException("the stash endpoint answered $status")
}

/** Why one envelope could not become a usable replay. */
sealed interface StashOpenResult {
    data class Opened(val bundle: StashBundle) : StashOpenResult

    /** This build can never use the letter, so a committed ACK may retire it. */
    data class PermanentFailure(val reason: String) : StashOpenResult

    /** The local crypto/key environment is temporarily unavailable; keep the letter. */
    data class Deferred(val reason: String) : StashOpenResult
}

/** A transport boundary so tests never open a socket. */
interface StashHttpTransport {
    suspend fun execute(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: ByteArray? = null,
    ): StashHttpResponse
}

data class StashHttpResponse(
    val status: Int,
    val body: ByteArray,
)

/** OkHttp implementation, with the same no-cache rule as the iOS client. */
class OkHttpStashTransport(
    client: OkHttpClient = OkHttpClient(),
    private val maxBodyBytes: Long = STASH_MAX_RESPONSE_BYTES,
) : StashHttpTransport {
    /**
     * Stash headers include a device-scoped credential and, on official relays,
     * account identity. Redirects are never allowed to carry either to another
     * origin, even when the caller supplied a client that follows them.
     */
    private val client = client.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    override suspend fun execute(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: ByteArray?,
    ): StashHttpResponse = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(url)
            .header("cache-control", "no-cache")
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .method(
                method,
                body?.toRequestBody("application/json".toMediaType()),
            )
            .build()
        client.newCall(request).execute().use { response ->
            val declaredBytes = response.header("content-length")?.toLongOrNull()
                ?: response.body?.contentLength()
            if (declaredBytes != null && declaredBytes > maxBodyBytes) {
                throw StashException.ResponseTooLarge
            }
            val body = response.body?.byteStream()?.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (output.size().toLong() + read > maxBodyBytes) {
                        throw StashException.ResponseTooLarge
                    }
                    output.write(buffer, 0, read)
                }
                output.toByteArray()
            } ?: ByteArray(0)
            StashHttpResponse(
                status = response.code,
                body = body,
            )
        }
    }
}

/**
 * The relay half of one pairing.
 *
 * The AAD is built only from paired identities and relay-owned pull metadata.
 * A decrypted bundle is accepted only when its own room and identities agree and
 * every turn belongs to the canonical session named by the pull entry.
 */
class StashClient(
    private val relayBaseUrl: String,
    val credentials: StashCredentials,
    val hostId: String,
    val deviceId: String,
    private val sessionHeaders: Map<String, String> = emptyMap(),
    private val transport: StashHttpTransport = OkHttpStashTransport(),
) {
    constructor(
        relayBaseUrl: String,
        hostId: String,
        deviceId: String,
        deviceToken: String,
        sessionHeaders: Map<String, String> = emptyMap(),
        transport: StashHttpTransport = OkHttpStashTransport(),
    ) : this(
        relayBaseUrl = relayBaseUrl.trimEnd('/'),
        credentials = requireNotNull(StashCredentials.fromRelayBaseUrl(relayBaseUrl, deviceToken)),
        hostId = requireNotNull(canonicalIdentity(hostId)),
        deviceId = requireNotNull(canonicalIdentity(deviceId)),
        sessionHeaders = sessionHeaders,
        transport = transport,
    )

    fun aad(pulled: StashPulledEnvelope): String = StashEnvelope.aad(
        room = credentials.room,
        hostId = hostId,
        deviceId = deviceId,
        bundleId = pulled.bundleId,
        createdAt = pulled.createdAt,
    )

    suspend fun pull(max: Int = MAX_PULL): StashPullResult {
        if (credentials.room.isEmpty()) throw StashException.BadUrl
        val bounded = max.coerceIn(1, MAX_PULL)
        val url = endpoint("/stash/v1/pull?max=$bounded") ?: throw StashException.BadUrl
        val response = transport.execute(
            method = "GET",
            url = url,
            headers = sessionHeaders + ("x-stash-cred" to credentials.cred),
        )
        if (response.status == 404) return StashPullResult.NotAvailable
        if (response.status !in 200..299) throw StashException.HttpStatus(response.status)
        if (response.body.size > STASH_MAX_RESPONSE_BYTES) throw StashException.ResponseTooLarge
        val root = runCatching {
            WIRE_JSON.parseToJsonElement(response.body.toString(Charsets.UTF_8)).jsonObject
        }.getOrNull() ?: throw StashException.MalformedResponse
        val bundles = root["bundles"]?.jsonArray ?: throw StashException.MalformedResponse
        return StashPullResult.Bundles(
            bundles.mapNotNull { element ->
                val entry = element as? JsonObject ?: return@mapNotNull null
                val bundleId = entry.optionalString("bundleId")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val sessionId = entry.optionalString("sessionId")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val createdAt = entry.optionalLong("createdAt") ?: return@mapNotNull null
                val encoded = entry.optionalString("envelope") ?: return@mapNotNull null
                val envelope = runCatching { Base64.getDecoder().decode(encoded) }.getOrNull()
                    ?: return@mapNotNull null
                if (envelope.size > MAX_ENVELOPE_BYTES) return@mapNotNull null
                StashPulledEnvelope(
                    bundleId = bundleId,
                    sessionId = sessionId,
                    createdAt = createdAt,
                    bytes = entry.optionalInt("bytes") ?: envelope.size,
                    envelope = envelope,
                )
            },
        )
    }

    /**
     * Decrypt and validate one pulled letter.
     *
     * Unreadable bytes return `null`, because the wire contract acknowledges an
     * unknown format instead of retrying it for seven days. Callers still keep
     * the raw id in their durable ACK queue.
     */
    fun openResult(pulled: StashPulledEnvelope): StashOpenResult {
        if (canonicalIdentity(pulled.sessionId) == null) {
            return StashOpenResult.PermanentFailure("invalid session binding")
        }
        val plaintext = try {
            StashEnvelope.open(pulled.envelope, credentials.key, aad(pulled))
        } catch (error: StashException.CryptoUnavailable) {
            return StashOpenResult.Deferred(error.message.orEmpty())
        } catch (error: StashException) {
            return StashOpenResult.PermanentFailure(error.message.orEmpty())
        }
        val bundle = StashBundle.decode(plaintext)
            ?: return StashOpenResult.PermanentFailure("malformed bundle")
        if (bundle.v != 1) return StashOpenResult.PermanentFailure("unsupported bundle version")
        if (bundle.room != credentials.room) return StashOpenResult.PermanentFailure("room mismatch")
        if (bundle.hostId != hostId || bundle.deviceId != deviceId) {
            return StashOpenResult.PermanentFailure("identity mismatch")
        }
        // The relay id and the desktop's id intentionally need not be equal. The
        // fixture and existing producers keep both names; authentication already
        // binds this envelope to the relay id and creation time.
        if (bundle.createdAt != pulled.createdAt) {
            return StashOpenResult.PermanentFailure("creation time mismatch")
        }
        if (bundle.turns.any { it.sessionId != pulled.sessionId }) {
            return StashOpenResult.PermanentFailure("session mismatch")
        }
        return StashOpenResult.Opened(bundle)
    }

    fun open(pulled: StashPulledEnvelope): StashBundle? =
        (openResult(pulled) as? StashOpenResult.Opened)?.bundle

    suspend fun ack(bundleIds: Collection<String>) {
        val canonical = bundleIds.filter { it.isNotBlank() }.distinct()
        if (canonical.isEmpty()) return
        val url = endpoint("/stash/v1/ack") ?: throw StashException.BadUrl
        val body = buildJsonObject {
            put("bundleIds", JsonArray(canonical.map(::JsonPrimitive)))
        }.toString().toByteArray(Charsets.UTF_8)
        val response = transport.execute(
            method = "POST",
            url = url,
            headers = sessionHeaders + mapOf(
                "x-stash-cred" to credentials.cred,
                "content-type" to "application/json",
            ),
            body = body,
        )
        if (response.status !in 200..299) throw StashException.HttpStatus(response.status)
    }

    private fun endpoint(path: String): String? =
        PairingUri.relayHttpUrl(relayBaseUrl.trimEnd('/'), path)

    private companion object {
        const val MAX_PULL = 32
        const val MAX_ENVELOPE_BYTES = 512 * 1024
    }
}

/** Relay pull ceiling is 2 MiB; no stash HTTP body may be buffered past it. */
const val STASH_MAX_RESPONSE_BYTES: Long = 2L * 1024 * 1024

private fun canonicalIdentity(value: String): String? =
    value.takeIf { it.isNotEmpty() && it == value.trim() && it.none { ch -> ch.isISOControl() } }

private fun JsonObject.optionalString(key: String): String? =
    this[key]?.jsonPrimitive?.takeIf { it.isString }?.content

private fun JsonObject.optionalInt(key: String): Int? =
    this[key]?.jsonPrimitive?.content?.toIntOrNull()

private fun JsonObject.optionalLong(key: String): Long? =
    this[key]?.jsonPrimitive?.content?.toLongOrNull()

private fun JsonObject.optionalLongBits(key: String): Long? {
    val raw = this[key] ?: return null
    if (raw !is JsonPrimitive || raw.isString) return null
    return raw.content.toLongOrNull() ?: raw.content.toULongOrNull()?.toLong()
}

private fun sha256Hex(value: String): String =
    MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString(separator = "") { byte -> "%02x".format(byte.toInt() and 0xff) }

private fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, size: Int): ByteArray {
    require(size > 0 && size <= 255 * 32)
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(salt, "HmacSHA256"))
    val prk = mac.doFinal(ikm)
    mac.init(SecretKeySpec(prk, "HmacSHA256"))
    val output = ByteArray(size)
    var previous = ByteArray(0)
    var offset = 0
    var counter = 1
    while (offset < size) {
        mac.reset()
        mac.update(previous)
        mac.update(info)
        mac.update(counter.toByte())
        previous = mac.doFinal()
        val take = minOf(previous.size, size - offset)
        previous.copyInto(output, destinationOffset = offset, endIndex = take)
        offset += take
        counter++
    }
    return output
}
