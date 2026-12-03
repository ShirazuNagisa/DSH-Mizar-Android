package me.shirazu.dshmizar.localagent

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Why a provider's `/models` credential test failed. */
sealed class LocalModelListFailure(message: String) : Exception(message) {
    data object Unauthorized : LocalModelListFailure("the API key was rejected")
    data object MissingEndpoint : LocalModelListFailure("the address has no /models endpoint")
    data object Unreachable : LocalModelListFailure("the address could not be reached")
    data class Server(val status: Int) : LocalModelListFailure("the server answered HTTP $status")
    data object Unreadable : LocalModelListFailure("the model list could not be read")
}

data class LocalModelHttpResponse(val status: Int, val body: String)

/** A seam that keeps the request/response rules testable without MockWebServer. */
fun interface LocalModelListTransport {
    @Throws(IOException::class)
    fun get(url: String, apiKey: String): LocalModelHttpResponse
}

/** GET `/models`, with the actual saved or typed credential in the bearer header. */
class ModelListClient(
    private val transport: LocalModelListTransport = OkHttpModelListTransport(),
) {
    suspend fun models(baseURL: String, apiKey: String): Result<List<String>> =
        withContext(Dispatchers.IO) {
            val normalized = LocalProviderDraft.normalizedBaseURL(baseURL)
                ?: return@withContext Result.failure(LocalModelListFailure.Unreachable)
            val response = runCatching {
                transport.get("$normalized/models", apiKey.trim())
            }.getOrElse {
                return@withContext Result.failure(LocalModelListFailure.Unreachable)
            }
            when (response.status) {
                in 200..299 -> decodeModelIds(response.body)?.let { Result.success(it) }
                    ?: Result.failure(LocalModelListFailure.Unreadable)
                401, 403 -> Result.failure(LocalModelListFailure.Unauthorized)
                404, 405 -> Result.failure(LocalModelListFailure.MissingEndpoint)
                else -> Result.failure(LocalModelListFailure.Server(response.status))
            }
        }

    companion object {
        fun decodeModelIds(body: String): List<String>? {
            val root = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
            root["data"]?.jsonOrNullArray()?.let { rows ->
                if (rows.isEmpty()) return emptyList()
                val ids = rows.mapNotNull { row ->
                    (row as? JsonObject)?.string("id")?.takeIf { it.isNotBlank() }
                }
                return ids.takeIf { it.isNotEmpty() }
            }
            root["models"]?.jsonOrNullArray()?.let { rows ->
                if (rows.isEmpty()) return emptyList()
                val ids = rows.mapNotNull { row ->
                    (row as? JsonObject)?.string("id")?.takeIf { it.isNotBlank() }
                        ?: (row as? JsonObject)?.string("name")?.takeIf { it.isNotBlank() }
                }
                return ids.takeIf { it.isNotEmpty() }
            }
            return null
        }

        private fun kotlinx.serialization.json.JsonElement.jsonOrNullArray(): JsonArray? =
            runCatching { jsonArray }.getOrNull()

        private fun JsonObject.string(key: String): String? =
            (this[key] as? JsonPrimitive)?.content
    }
}

class OkHttpModelListTransport(
    client: OkHttpClient = defaultClient(),
) : LocalModelListTransport {
    private val client = client

    override fun get(url: String, apiKey: String): LocalModelHttpResponse {
        val request = Request.Builder()
            .url(url)
            .get()
            .header("Authorization", "Bearer $apiKey")
            .header("Accept", "application/json")
            .build()
        client.newCall(request).execute().use { response ->
            return LocalModelHttpResponse(response.code, response.body?.string().orEmpty())
        }
    }

    private companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
    }
}
