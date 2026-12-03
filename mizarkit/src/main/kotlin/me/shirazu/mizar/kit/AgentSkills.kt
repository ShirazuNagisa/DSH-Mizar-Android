package me.shirazu.mizar.kit

import kotlinx.serialization.Serializable

/** One skill as the computer reports it. */
@Serializable
data class AgentSkill(
    val id: String,
    val name: String = "",
    val description: String = "",
    val fingerprint: String,
    val engine: String? = null,
)

/** What the phone already holds, for one delta request. */
@Serializable
data class AgentSkillFingerprint(
    val id: String,
    val fingerprint: String,
)

/** One engine's contribution to a scan. */
@Serializable
data class AgentSkillEngineStatus(
    val id: String,
    val count: Int? = null,
    val error: String? = null,
)

/**
 * `skill.catalog`'s incremental answer.
 *
 * Defaults make an omitted additive field mean "nothing changed" rather than
 * failing the whole scan. A malformed required field still fails decoding.
 */
@Serializable
data class AgentSkillDelta(
    val skills: List<AgentSkill> = emptyList(),
    val removed: List<String> = emptyList(),
    val complete: Boolean = false,
    val scannedAt: Long = 0,
    val engines: List<AgentSkillEngineStatus> = emptyList(),
    val truncated: Boolean = false,
)

/** Everything the phone holds for one computer. */
@Serializable
data class AgentSkillCatalog(
    val hostId: String,
    val scannedAt: Long,
    val complete: Boolean,
    val skills: List<AgentSkill>,
)

/** The result of folding a delta into the cached catalog. */
data class AgentSkillMergeResult(
    val catalog: AgentSkillCatalog,
    val changed: Boolean,
)

/**
 * Fold a host delta into a host-specific catalog.
 *
 * Skills changed or added by the delta win. Removals are applied only when the
 * scan is complete: an unread directory and a deleted skill are the same empty
 * spot on an incomplete wire answer.
 */
object AgentSkillMerge {
    fun merge(catalog: AgentSkillCatalog, delta: AgentSkillDelta): AgentSkillMergeResult {
        require(catalog.hostId.isNotBlank()) { "a skill catalog belongs to a host" }
        val byId = catalog.skills.associateByTo(LinkedHashMap()) { it.id }
        for (skill in delta.skills) byId[skill.id] = skill
        if (delta.complete) {
            for (id in delta.removed) byId.remove(id)
        }
        val skills = byId.values.sortedBy { it.id }
        val merged = catalog.copy(
            scannedAt = delta.scannedAt,
            complete = delta.complete,
            skills = skills,
        )
        return AgentSkillMergeResult(merged, changed = skills != catalog.skills)
    }
}

/** Host-scoped skill cache, implemented by the Android storage layer. */
interface AgentSkillStore {
    suspend fun load(hostId: String): AgentSkillCatalog?

    suspend fun save(catalog: AgentSkillCatalog)

    suspend fun remove(hostId: String)
}
