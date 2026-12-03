package me.shirazu.dshmizar.store

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.shirazu.mizar.kit.AgentSkillCatalog
import me.shirazu.mizar.kit.AgentSkillStore
import me.shirazu.mizar.kit.WIRE_JSON
import java.io.File

/**
 * One cached skill catalog per host.
 *
 * Host ids arrive from the wire and are escaped before becoming file names. The
 * file is written through a temporary sibling so a process death cannot leave a
 * half JSON document in place of the last complete catalog.
 */
class FileAgentSkillStore(context: Context) : AgentSkillStore {
    private val directory = File(context.filesDir, "MizarSkills")

    override suspend fun load(hostId: String): AgentSkillCatalog? = withContext(Dispatchers.IO) {
        val file = fileFor(hostId)
        if (!file.isFile) return@withContext null
        runCatching {
            WIRE_JSON.decodeFromString(AgentSkillCatalog.serializer(), file.readText())
        }.getOrNull()?.takeIf { it.hostId == hostId }
    }

    override suspend fun save(catalog: AgentSkillCatalog) = withContext(Dispatchers.IO) {
        directory.mkdirs()
        val target = fileFor(catalog.hostId)
        val temporary = File(directory, target.name + ".tmp")
        temporary.writeText(WIRE_JSON.encodeToString(AgentSkillCatalog.serializer(), catalog))
        if (!temporary.renameTo(target)) {
            target.delete()
            if (!temporary.renameTo(target)) throw IllegalStateException("could not replace skill cache")
        }
    }

    override suspend fun remove(hostId: String) {
        withContext(Dispatchers.IO) { fileFor(hostId).delete() }
    }

    private fun fileFor(hostId: String): File =
        File(directory, hostId.replace(Regex("[^A-Za-z0-9-]"), "_").ifEmpty { "unknown" } + ".json")
}
