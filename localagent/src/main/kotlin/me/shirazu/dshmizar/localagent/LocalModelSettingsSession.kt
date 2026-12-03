package me.shirazu.dshmizar.localagent

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put
import me.shirazu.mizar.kit.MizarConnection
import org.json.JSONArray
import org.json.JSONObject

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
            runBlocking { runCatching { closing.disconnect() } }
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
