package me.shirazu.dshmizar.localagent

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import me.shirazu.mizar.kit.MizarConnection
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

/** One model entry stored by the local kernel. */
data class LocalModelConfig(
    val id: String,
    val name: String,
    val description: String? = null,
    val efforts: List<LocalModelEffort> = emptyList(),
    val defaultEffort: String? = null,
)

/** One reasoning-effort choice stored with a model. */
data class LocalModelEffort(
    val id: String,
    val name: String,
    val description: String? = null,
)

/** One OpenAI-compatible provider in `kernel.config`. */
data class LocalProviderConfig(
    val id: String,
    val name: String,
    val baseUrl: String,
    val path: String? = null,
    val usage: Boolean? = null,
    val models: List<LocalModelConfig>,
)

/** The route new local sessions use. */
data class LocalModelRef(
    val provider: String,
    val model: String,
    val reasoningEffort: String? = null,
)

/** The complete model configuration persisted by the local kernel. */
data class LocalKernelConfig(
    val providers: List<LocalProviderConfig>,
    val defaultModel: LocalModelRef,
    val contextWindow: Int? = null,
    val systemPromptAddendum: String? = null,
    val defaultPreset: String? = null,
)

/** The filled-in provider form, before it is written to the kernel. */
data class LocalProviderDraft(
    val name: String = "",
    val baseURL: String = "",
    val apiKey: String = "",
    val modelIDs: List<String> = emptyList(),
    val existingID: String? = null,
) {
    enum class Problem {
        MISSING_ADDRESS,
        INVALID_ADDRESS,
        MISSING_KEY,
        MISSING_MODEL,
    }

    fun validate(requiringKey: Boolean = true): Problem? {
        if (baseURL.trim().isEmpty()) return Problem.MISSING_ADDRESS
        if (LocalProviderDraft.normalizedBaseURL(baseURL) == null) return Problem.INVALID_ADDRESS
        if (requiringKey && apiKey.trim().isEmpty()) return Problem.MISSING_KEY
        if (LocalProviderDraft.modelsFrom(modelIDs).isEmpty()) return Problem.MISSING_MODEL
        return null
    }

    fun provider(id: String): LocalProviderConfig {
        val address = LocalProviderDraft.normalizedBaseURL(baseURL) ?: baseURL
        val host = runCatching { java.net.URI(address).host }.getOrNull().orEmpty()
        val displayName = name.trim().ifEmpty { host.ifEmpty { address } }
        return LocalProviderConfig(
            id = id,
            name = displayName,
            baseUrl = address,
            path = "/chat/completions",
            usage = false,
            models = LocalProviderDraft.modelsFrom(modelIDs),
        )
    }

    companion object {
        /**
         * The address written to config and dialled by the credential test.
         *
         * A bare host gets HTTPS, path-preserving addresses are allowed, and the
         * trailing slash is removed on both paths so `/models` is never doubled.
         */
        fun normalizedBaseURL(raw: String): String? {
            var text = raw.trim()
            if (text.isEmpty()) return null
            if ("://" !in text) text = "https://$text"
            val uri = runCatching { java.net.URI(text) }.getOrNull() ?: return null
            val scheme = uri.scheme?.lowercase(Locale.ROOT)
            if (scheme != "http" && scheme != "https") return null
            if (uri.host.isNullOrBlank()) return null
            if (uri.rawQuery != null || uri.rawFragment != null) return null
            return text.trimEnd('/')
        }

        /** Stable `custom-*` id. Renaming a provider must not move its saved key. */
        fun makeID(name: String, baseURL: String, taken: Set<String>): String {
            val host = normalizedBaseURL(baseURL)?.let {
                runCatching { java.net.URI(it).host }.getOrNull()
            }.orEmpty()
            val seed = name.trim().ifEmpty { host }
            val slug = buildString {
                var lastWasDash = false
                for (character in seed.lowercase(Locale.ROOT)) {
                    if (character.isLetterOrDigit()) {
                        append(character)
                        lastWasDash = false
                    } else if (!lastWasDash && isNotEmpty()) {
                        append('-')
                        lastWasDash = true
                    }
                }
            }.trimEnd('-').take(32).trimEnd('-').ifEmpty { "provider" }
            var candidate = "custom-$slug"
            var suffix = 2
            while (candidate in taken) {
                candidate = "custom-$slug-$suffix"
                suffix += 1
            }
            return candidate
        }

        fun modelsFrom(ids: List<String>): List<LocalModelConfig> {
            val seen = LinkedHashSet<String>()
            for (raw in ids) {
                val id = raw.trim()
                if (id.isNotEmpty()) seen += id
            }
            return seen.map { id -> LocalModelConfig(id = id, name = id) }
        }
    }
}

/** The list edits the configuration without knowing how it is persisted. */
object LocalModelSetup {
    fun upserting(
        provider: LocalProviderConfig,
        config: LocalKernelConfig,
        defaultModel: LocalModelRef? = null,
    ): LocalKernelConfig {
        val providers = config.providers.toMutableList()
        val index = providers.indexOfFirst { it.id == provider.id }
        if (index >= 0) providers[index] = provider else providers += provider
        val route = when {
            defaultModel != null && routeIsValid(defaultModel, providers) -> defaultModel
            existingRoute(config.defaultModel, providers) != null -> existingRoute(config.defaultModel, providers)!!
            provider.models.isNotEmpty() -> LocalModelRef(provider.id, provider.models.first().id)
            else -> config.defaultModel
        }
        return config.copy(providers = providers, defaultModel = route)
    }

    fun removing(providerID: String, config: LocalKernelConfig): LocalKernelConfig {
        val providers = config.providers.filterNot { it.id == providerID }
        val route = if (config.defaultModel.provider == providerID) {
            providers.firstOrNull()?.models?.firstOrNull()?.let {
                LocalModelRef(providers.first().id, it.id)
            } ?: config.defaultModel
        } else {
            config.defaultModel
        }
        return config.copy(providers = providers, defaultModel = route)
    }

    fun isUsable(config: LocalKernelConfig): Boolean =
        config.providers.any { provider ->
            provider.id == config.defaultModel.provider &&
                provider.models.any { model -> model.id == config.defaultModel.model }
        }

    private fun routeIsValid(route: LocalModelRef, providers: List<LocalProviderConfig>): Boolean =
        providers.any { provider ->
            provider.id == route.provider && provider.models.any { it.id == route.model }
        }

    private fun existingRoute(
        route: LocalModelRef,
        providers: List<LocalProviderConfig>,
    ): LocalModelRef? = route.takeIf { routeIsValid(it, providers) }
}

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

/**
 * One admin connection to the local kernel, used by the model settings page.
 *
 * It owns a second kernel connection so editing providers does not disturb the
 * conversation socket. The page closes it when dismissed; leaving local mode
 * closes the engine underneath it.
 */
class LocalModelSettingsSession(
    private val host: LocalAgentHost,
    private val modelList: ModelListClient = ModelListClient(),
) : AutoCloseable {
    private var connection: MizarConnection? = null

    var config: LocalKernelConfig? = null
        private set
    var keyedProviderIDs: Set<String> = emptySet()
        private set

    suspend fun open(): LocalKernelConfig {
        if (connection == null) {
            val opened = host.adminConnection()
            try {
                opened.connect()
                connection = opened
            } catch (error: Throwable) {
                runCatching { opened.disconnect() }
                throw error
            }
        }
        return reload()
    }

    suspend fun reload(): LocalKernelConfig {
        val socket = connection ?: throw LocalAgentException("the model settings connection is not open")
        val configResult = socket.request(CONFIG_GET)?.toString()
            ?: throw LocalAgentException("$CONFIG_GET answered without a result")
        val root = JSONObject(configResult)
        val parsed = parseConfig(root.getJSONObject("config"))
        val status = socket.request(API_KEY_STATUS)?.toString()
            ?.let(::JSONObject)
            ?.optJSONArray("providers")
            .orEmptyProviderRows()
        keyedProviderIDs = buildSet {
            for (index in 0 until status.length()) {
                val row = status.optJSONObject(index) ?: continue
                if (row.optBoolean("hasKey")) add(row.optString("id"))
            }
        }
        config = parsed
        return parsed
    }

    suspend fun save(draft: LocalProviderDraft, defaultModelID: String? = null) {
        val socket = connection ?: throw LocalAgentException("the model settings connection is not open")
        val current = config ?: reload()
        val taken = current.providers.mapTo(mutableSetOf()) { it.id }
        val id = draft.existingID ?: LocalProviderDraft.makeID(draft.name, draft.baseURL, taken)
        val provider = draft.provider(id)
        val route = defaultModelID?.let { LocalModelRef(provider = id, model = it) }
        val updated = LocalModelSetup.upserting(provider, current, route)
        socket.request(CONFIG_SET, configPatch(updated))
        val key = draft.apiKey.trim()
        if (key.isNotEmpty()) {
            socket.request(
                API_KEY_SET,
                obj {
                    put("provider", id)
                    put("key", key)
                },
            )
        }
        reload()
    }

    suspend fun remove(providerID: String) {
        val socket = connection ?: throw LocalAgentException("the model settings connection is not open")
        val current = config ?: reload()
        socket.request(CONFIG_SET, configPatch(LocalModelSetup.removing(providerID, current)))
        socket.request(API_KEY_CLEAR, obj { put("provider", providerID) })
        reload()
    }

    suspend fun setDefault(provider: String, model: String) {
        val socket = connection ?: throw LocalAgentException("the model settings connection is not open")
        currentConfigOrReload()
        socket.request(
            CONFIG_SET,
            obj {
                put("defaultModel", JSONObject().put("provider", provider).put("model", model))
            },
        )
        reload()
    }

    suspend fun testModels(
        baseURL: String,
        typedKey: String,
        existingProviderID: String? = null,
    ): Result<List<String>> {
        val effectiveKey = typedKey.trim().ifEmpty {
            existingProviderID?.let(host::storedApiKey).orEmpty()
        }
        if (effectiveKey.isEmpty()) {
            return Result.failure(LocalModelListFailure.Unauthorized)
        }
        return modelList.models(baseURL, effectiveKey)
    }

    override fun close() {
        val closing = connection
        connection = null
        config = null
        keyedProviderIDs = emptySet()
        if (closing != null) {
            kotlinx.coroutines.runBlocking { runCatching { closing.disconnect() } }
        }
    }

    private suspend fun currentConfigOrReload(): LocalKernelConfig = config ?: reload()

    private fun configPatch(config: LocalKernelConfig): JsonObject = obj {
        put("providers", JSONArray().apply {
            config.providers.forEach { provider -> put(providerJson(provider)) }
        })
        put("defaultModel", JSONObject().apply {
            put("provider", config.defaultModel.provider)
            put("model", config.defaultModel.model)
            config.defaultModel.reasoningEffort?.let { put("reasoningEffort", it) }
        })
        config.contextWindow?.let { put("contextWindow", it) }
        config.systemPromptAddendum?.let { put("systemPromptAddendum", it) }
        config.defaultPreset?.let { put("defaultPreset", it) }
    }

    private fun providerJson(provider: LocalProviderConfig): JSONObject = JSONObject().apply {
        put("id", provider.id)
        put("name", provider.name)
        put("baseUrl", provider.baseUrl)
        provider.path?.let { put("path", it) }
        provider.usage?.let { put("usage", it) }
        put("models", JSONArray().apply {
            provider.models.forEach { model ->
                put(JSONObject().apply {
                    put("id", model.id)
                    put("name", model.name)
                    model.description?.let { put("description", it) }
                    if (model.efforts.isNotEmpty()) {
                        put("efforts", JSONArray().apply {
                            model.efforts.forEach { effort ->
                                put(JSONObject().apply {
                                    put("id", effort.id)
                                    put("name", effort.name)
                                    effort.description?.let { put("description", it) }
                                })
                            }
                        })
                    }
                    model.defaultEffort?.let { put("defaultEffort", it) }
                })
            }
        })
    }

    private fun parseConfig(json: JSONObject): LocalKernelConfig {
        val providersJson = json.optJSONArray("providers") ?: JSONArray()
        val providers = buildList {
            for (index in 0 until providersJson.length()) {
                val provider = providersJson.optJSONObject(index) ?: continue
                val modelsJson = provider.optJSONArray("models") ?: JSONArray()
                val models = buildList {
                    for (modelIndex in 0 until modelsJson.length()) {
                        val model = modelsJson.optJSONObject(modelIndex) ?: continue
                        val effortsJson = model.optJSONArray("efforts") ?: JSONArray()
                        val efforts = buildList {
                            for (effortIndex in 0 until effortsJson.length()) {
                                val effort = effortsJson.optJSONObject(effortIndex) ?: continue
                                add(
                                    LocalModelEffort(
                                        id = effort.optString("id"),
                                        name = effort.optString("name", effort.optString("id")),
                                        description = effort.optString("description").takeIf { it.isNotEmpty() },
                                    ),
                                )
                            }
                        }
                        add(
                            LocalModelConfig(
                                id = model.optString("id"),
                                name = model.optString("name", model.optString("id")),
                                description = model.optString("description").takeIf { it.isNotEmpty() },
                                efforts = efforts,
                                defaultEffort = model.optString("defaultEffort").takeIf { it.isNotEmpty() },
                            ),
                        )
                    }
                }
                add(
                    LocalProviderConfig(
                        id = provider.optString("id"),
                        name = provider.optString("name", provider.optString("id")),
                        baseUrl = provider.optString("baseUrl"),
                        path = provider.optString("path").takeIf { it.isNotEmpty() },
                        usage = if (provider.has("usage")) provider.optBoolean("usage") else null,
                        models = models,
                    ),
                )
            }
        }
        val route = json.optJSONObject("defaultModel")
        return LocalKernelConfig(
            providers = providers,
            defaultModel = LocalModelRef(
                provider = route?.optString("provider").orEmpty(),
                model = route?.optString("model").orEmpty(),
                reasoningEffort = route?.optString("reasoningEffort")?.takeIf { it.isNotEmpty() },
            ),
            contextWindow = json.takeIf { it.has("contextWindow") }?.optInt("contextWindow"),
            systemPromptAddendum = json.optString("systemPromptAddendum").takeIf { it.isNotEmpty() },
            defaultPreset = json.optString("defaultPreset").takeIf { it.isNotEmpty() },
        )
    }

    private fun JSONArray?.orEmptyProviderRows(): JSONArray = this ?: JSONArray()

    private fun obj(block: JSONObject.() -> Unit): JsonObject =
        Json.parseToJsonElement(JSONObject().apply(block).toString()) as JsonObject

    private companion object {
        const val CONFIG_GET = "kernel.config.get"
        const val CONFIG_SET = "kernel.config.set"
        const val API_KEY_SET = "kernel.apiKey.set"
        const val API_KEY_CLEAR = "kernel.apiKey.clear"
        const val API_KEY_STATUS = "kernel.apiKey.status"
    }
}
