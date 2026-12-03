package me.shirazu.dshmizar

import me.shirazu.dshmizar.domain.HostEnhancementIssue
import me.shirazu.dshmizar.domain.HostEnhancementPhase
import me.shirazu.dshmizar.domain.HostFeatureSupport
import me.shirazu.dshmizar.domain.HostPromptEnhanceIntent
import me.shirazu.dshmizar.domain.HostPromptSuggestion
import me.shirazu.mizar.kit.AgentSkillCatalog
import me.shirazu.mizar.kit.SessionGoalPlanFrame
import me.shirazu.mizar.kit.WorkspaceGitStatus

/**
 * The remote-workflow features on one connection.
 *
 * This state is kept separate from conversation and composer state because every
 * answer belongs to a host, session and connection generation. A late answer can
 * be rejected by comparing those three values without disturbing unrelated UI.
 */
data class HostToolsUiState(
    val hostId: String? = null,
    val sessionId: String? = null,
    val generation: Int = 0,
    val connected: Boolean = false,
    val goalPlan: SessionGoalPlanFrame? = null,
    val goalPlanUnsupported: Boolean = false,
    val goalPlanLoading: Boolean = false,
    val workspaceGit: WorkspaceGitStatus? = null,
    val workspaceGitUnsupported: Boolean = false,
    val skills: AgentSkillCatalog? = null,
    val skillSupport: HostFeatureSupport = HostFeatureSupport.UNKNOWN,
    val skillsLoading: Boolean = false,
    val enhancement: HostEnhancementUiState = HostEnhancementUiState(),
) {
    fun belongsTo(hostId: String?, sessionId: String?, generation: Int): Boolean =
        this.hostId == hostId && this.sessionId == sessionId && this.generation == generation
}

/** The one explicit rewrite request and its resulting suggestion. */
data class HostEnhancementUiState(
    val phase: HostEnhancementPhase = HostEnhancementPhase.IDLE,
    val intent: HostPromptEnhanceIntent? = null,
    val originalDraft: String? = null,
    val suggestion: HostPromptSuggestion? = null,
    val issue: HostEnhancementIssue? = null,
    val unsupported: Boolean = false,
)
