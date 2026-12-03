package me.shirazu.mizar.kit

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import java.io.IOException
import java.util.concurrent.TimeUnit

/** What `/healthz` must say before a self-hosted relay may be used. */
@Serializable
data class RelayHealth(
    val product: String,
    val relayVersion: String? = null,
    val version: Int? = null,
    val selfHost: Boolean? = null,
    val pinRequired: Boolean? = null,
) {
    val requiresPin: Boolean get() = pinRequired == true
}

/** A connectivity check failure with an actionable reason. */
class ServerProbeError(
    val code: String,
    override val message: String,
    val status: Int = 0,
) : Exception(message)

/** The optional-PIN directory endpoint. */
class SelfHostedDirectoryClient(
    private val selection: ServerSelection,
    private val transport: HttpTransport = relayTransport(),
) {
    suspend fun list(): List<SelfHostedDesktop> {
        val origin = selection.normalizedOrigin
            ?: throw ServerProbeError("INVALID_ORIGIN", "Enter an HTTPS relay origin.")
        val response = request(
            transport = transport,
            url = "$origin/selfhost/v1/desktops",
            pin = selection.pin,
        )
        if (response.status != 200) throw statusError(response.status)
        val envelope = runCatching {
            WIRE_JSON.decodeFromString(SelfHostedDirectoryEnvelope.serializer(), response.body)
        }.getOrNull() ?: throw ServerProbeError(
            "INVALID_RESPONSE",
            "The relay returned a computer list this app could not read.",
            response.status,
        )
        return envelope.desktops.mapNotNull { desktop ->
            desktop.room.trim().takeIf { it.isNotEmpty() }?.let { room ->
                SelfHostedDesktop(
                    room = room,
                    deviceId = desktop.deviceId,
                    name = desktop.name.ifBlank { "Computer" },
                    platform = desktop.platform,
                    onlineSince = desktop.onlineSince,
                )
            }
        }
    }
}

/** HTTPS identity, health and optional-PIN verification for a self-hosted relay. */
object ServerProbe {
    const val TIMEOUT_SECONDS: Long = 10

    suspend fun check(
        selection: ServerSelection,
        transport: HttpTransport = relayTransport(),
    ): RelayHealth {
        val origin = selection.normalizedOrigin
            ?: throw ServerProbeError("INVALID_ORIGIN", "Enter an HTTPS relay origin without a path.")
        val healthResponse = request(transport, "$origin/healthz", pin = null)
        if (healthResponse.status != 200) throw statusError(healthResponse.status)
        val health = runCatching {
            WIRE_JSON.decodeFromString(RelayHealth.serializer(), healthResponse.body)
        }.getOrNull() ?: throw ServerProbeError(
            "NOT_RELAY",
            "This address answered, but it is not a DSH-Mizar relay.",
            healthResponse.status,
        )
        if (health.product != "dsh-mizar-relay") {
            throw ServerProbeError("NOT_RELAY", "This address answered, but it is not a DSH-Mizar relay.")
        }
        if ((health.version ?: 0) < 1) {
            throw ServerProbeError("PROTOCOL_TOO_OLD", "This relay is too old for this Android client.")
        }
        if (health.requiresPin) {
            if (selection.pin.trim().isEmpty()) {
                throw ServerProbeError("PIN_REQUIRED", "This relay needs its server PIN.")
            }
            SelfHostedDirectoryClient(
                selection = selection.copy(pin = selection.pin.trim()),
                transport = transport,
            ).list()
        }
        return health
    }

    private suspend fun request(
        transport: HttpTransport,
        url: String,
        pin: String?,
    ): HttpResponse {
        val response = try {
            transport.send(
                HttpRequest(
                    method = "GET",
                    url = url,
                    headers = buildMap {
                        put("accept", "application/json")
                        pin?.trim()?.takeIf { it.isNotEmpty() }?.let { put(PIN_HEADER, it) }
                    },
                    timeoutMillis = TIMEOUT_SECONDS * 1_000,
                ),
            )
        } catch (error: IOException) {
            throw ServerProbeError("NETWORK", "The relay could not be reached. Check DNS, TLS and the port.")
        }
        return response
    }
}

private suspend fun SelfHostedDirectoryClient.request(
    transport: HttpTransport,
    url: String,
    pin: String,
): HttpResponse = try {
    transport.send(
        HttpRequest(
            method = "GET",
            url = url,
            headers = buildMap {
                put("accept", "application/json")
                pin.trim().takeIf { it.isNotEmpty() }?.let { put(PIN_HEADER, it) }
            },
            timeoutMillis = ServerProbe.TIMEOUT_SECONDS * 1_000,
        ),
    )
} catch (error: IOException) {
    throw ServerProbeError("NETWORK", "The relay could not be reached. Check DNS, TLS and the port.")
}

private fun statusError(status: Int): ServerProbeError = when (status) {
    401 -> ServerProbeError("PIN_REQUIRED", "This relay needs its server PIN.", status)
    403 -> ServerProbeError("PIN_INVALID", "The server PIN is incorrect.", status)
    429 -> ServerProbeError("RATE_LIMITED", "Too many incorrect PIN attempts. Wait and try again.", status)
    else -> ServerProbeError("HTTP_$status", "The relay answered with HTTP $status.", status)
}

private fun relayTransport(): OkHttpHttpTransport = OkHttpHttpTransport(
    OkHttpClient.Builder()
        .connectTimeout(ServerProbe.TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(ServerProbe.TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .callTimeout(ServerProbe.TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .build(),
)

private const val PIN_HEADER = "x-mizar-server-pin"

@Serializable
private data class SelfHostedDirectoryEnvelope(
    val desktops: List<SelfHostedDesktopWire> = emptyList(),
)

@Serializable
private data class SelfHostedDesktopWire(
    val room: String,
    val deviceId: String = "",
    val name: String = "",
    val platform: String? = null,
    @SerialName("onlineSince") val onlineSince: Long? = null,
)
