package me.shirazu.dshmizar.localagent

import java.util.Locale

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
            if (uri.rawUserInfo != null) return null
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
