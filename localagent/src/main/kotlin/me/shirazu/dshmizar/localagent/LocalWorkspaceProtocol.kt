package me.shirazu.dshmizar.localagent

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** The small `workspace.create` surface the local Android flow needs. */
object LocalWorkspaceProtocol {
    sealed interface Problem {
        data object Empty : Problem
        data object TooLong : Problem
        data object InvalidCharacters : Problem
    }

    fun validateName(raw: String): Problem? {
        val name = raw.trim()
        return when {
            name.isEmpty() -> Problem.Empty
            name.length > 64 -> Problem.TooLong
            name.startsWith(".") ||
                name.contains('/') ||
                name.contains('\\') ||
                name.any { it.code in 0..31 } -> Problem.InvalidCharacters
            else -> null
        }
    }

    fun createPayload(name: String): JsonObject = buildJsonObject {
        put("name", name.trim())
    }

    /** The folder path the kernel created, from the documented `{ workspace }` answer. */
    fun createdPath(result: JsonElement?): String? = runCatching {
        val workspace = result?.jsonObject?.get("workspace")?.jsonObject ?: return null
        val path = (workspace["path"] as? JsonPrimitive)?.content
        path?.takeIf { it.isNotBlank() }
    }.getOrNull()
}
