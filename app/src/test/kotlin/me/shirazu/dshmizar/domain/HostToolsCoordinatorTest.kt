package me.shirazu.dshmizar.domain

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import me.shirazu.dshmizar.HostEnhancementUiState
import me.shirazu.dshmizar.HostToolsUiState
import me.shirazu.dshmizar.UiState
import me.shirazu.mizar.kit.AgentSkill
import me.shirazu.mizar.kit.AgentSkillCatalog
import me.shirazu.mizar.kit.AgentSkillDelta
import me.shirazu.mizar.kit.AgentSkillFingerprint
import me.shirazu.mizar.kit.AgentSkillStore
import me.shirazu.mizar.kit.HostInfo
import me.shirazu.mizar.kit.HostPlugin
import me.shirazu.mizar.kit.MizarError
import me.shirazu.mizar.kit.ModelSelection
import me.shirazu.mizar.kit.PairedHost
import me.shirazu.mizar.kit.SessionGoal
import me.shirazu.mizar.kit.SessionGoalPlanFrame
import me.shirazu.mizar.kit.SessionWorkspaceGitResult
import me.shirazu.mizar.kit.WorkspaceGitStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HostToolsCoordinatorTest {

    private class Fixture {
        var epoch = 1
        var connected = true
        val link = FakeLink()
        val skillStore = FakeSkillStore()
        val state = MutableStateFlow(
            UiState(
                host = PairedHost(
                    hostId = "h1",
                    hostName = "studio",
                    deviceId = "d1",
                    deviceToken = "t1",
                ),
                selectedSessionId = "s1",
                modelChoice = mapOf("s1" to ModelSelection("deepseek", "chat")),
                hostTools = HostToolsUiState(
                    hostId = "h1",
                    sessionId = "s1",
                    generation = 1,
                    connected = true,
                ),
            ),
        )
        val coordinator = HostToolsCoordinator(
            store = FlowStateStore(state),
            scope = CoroutineScope(Dispatchers.Unconfined),
            epoch = { epoch },
            link = { if (connected) link else null },
            skillStore = skillStore,
            workspaceGitPollMillis = 60_000,
        )

        val ui get() = state.value
    }

    private class FakeSkillStore : AgentSkillStore {
        val held = mutableMapOf<String, AgentSkillCatalog>()
        val saved = mutableListOf<AgentSkillCatalog>()

        override suspend fun load(hostId: String): AgentSkillCatalog? = held[hostId]

        override suspend fun save(catalog: AgentSkillCatalog) {
            held[catalog.hostId] = catalog
            saved += catalog
        }

        override suspend fun remove(hostId: String) {
            held.remove(hostId)
        }
    }

    private class FakeLink : HostToolsLink {
        var goal = SessionGoalPlanFrame(
            sessionId = "s1",
            goal = SessionGoal(id = "g1", objective = "Ship it"),
        )
        var goalWhileAnswering: (() -> Unit)? = null
        var gitAnswer = SessionWorkspaceGitResult(
            sessionId = "s1",
            git = WorkspaceGitStatus(files = 2, additions = 7, deletions = 1),
        )
        var gitWhileAnswering: (() -> Unit)? = null
        var hostInfo = HostInfo(
            hostId = "h1",
            hostName = "studio",
            home = "/Users/test",
            protocolVersion = 1,
            plugin = HostPlugin(
                id = "dsh-mizar",
                capabilities = listOf(HostInfo.PLUGIN_CAPABILITY_AGENT_SKILLS),
            ),
        )
        var skillDelta: AgentSkillDelta? = AgentSkillDelta(
            skills = listOf(AgentSkill("review", name = "review", fingerprint = "r1", engine = "codex")),
            complete = true,
            scannedAt = 2,
        )
        var skillWhileAnswering: (() -> Unit)? = null
        var known: List<AgentSkillFingerprint> = emptyList()
        var enhanceGate: CompletableDeferred<String?>? = null
        var enhanceFailure: Throwable? = null
        var enhanceAnswer: String? = "Please fix this."
        var enhanceWhileAnswering: (() -> Unit)? = null

        override suspend fun hostInfo(): HostInfo = hostInfo

        override suspend fun goalPlan(sessionId: String): SessionGoalPlanFrame? {
            goalWhileAnswering?.invoke()
            return goal
        }

        override suspend fun workspaceGit(sessionId: String): SessionWorkspaceGitResult? {
            gitWhileAnswering?.invoke()
            return gitAnswer
        }

        override suspend fun skillCatalog(known: List<AgentSkillFingerprint>): AgentSkillDelta? {
            this.known = known
            skillWhileAnswering?.invoke()
            return skillDelta
        }

        override suspend fun enhancePrompt(
            sessionId: String,
            provider: String,
            model: String,
            system: String,
            draft: String,
        ): String? {
            enhanceWhileAnswering?.invoke()
            enhanceFailure?.let { throw it }
            return enhanceGate?.await() ?: enhanceAnswer
        }
    }

    @Test
    fun `goal and git answers land for the current host session generation`() {
        val f = Fixture()
        try {
            f.coordinator.sessionChanged()

            assertEquals("Ship it", f.ui.hostTools.goalPlan?.goal?.objective)
            assertEquals(2, f.ui.hostTools.workspaceGit?.files)
            assertFalse(f.ui.hostTools.goalPlanLoading)
        } finally {
            f.coordinator.onDisconnected()
        }
    }

    @Test
    fun `an answer for another session is discarded`() {
        val f = Fixture()
        f.link.goal = SessionGoalPlanFrame(
            sessionId = "other",
            goal = SessionGoal(id = "g2", objective = "Wrong session"),
        )
        try {
            f.coordinator.sessionChanged()

            assertNull(f.ui.hostTools.goalPlan)
            assertFalse(f.ui.hostTools.goalPlanLoading)
        } finally {
            f.coordinator.onDisconnected()
        }
    }

    @Test
    fun `a replaced connection generation rejects a late goal`() {
        val f = Fixture()
        f.link.goalWhileAnswering = { f.epoch = 2 }
        try {
            f.coordinator.sessionChanged()

            assertNull(f.ui.hostTools.goalPlan)
        } finally {
            f.coordinator.onDisconnected()
        }
    }

    @Test
    fun `disconnect hides live cards but keeps cached skills`() {
        val f = Fixture()
        f.skillStore.held["h1"] = AgentSkillCatalog(
            hostId = "h1",
            scannedAt = 1,
            complete = true,
            skills = listOf(AgentSkill("held", fingerprint = "one")),
        )
        f.coordinator.onConnected()
        f.coordinator.sessionChanged()
        f.coordinator.onDisconnected()

        assertNull(f.ui.hostTools.goalPlan)
        assertNull(f.ui.hostTools.workspaceGit)
        assertTrue(f.ui.hostTools.skills?.skills?.any { it.id == "held" } == true)
    }

    @Test
    fun `skill catalog is loaded from cache then incrementally merged`() {
        val f = Fixture()
        val held = AgentSkillCatalog(
            hostId = "h1",
            scannedAt = 1,
            complete = true,
            skills = listOf(AgentSkill("held", fingerprint = "one")),
        )
        f.skillStore.held["h1"] = held

        f.coordinator.onConnected()

        assertEquals(
            listOf(AgentSkillFingerprint("held", "one")),
            f.link.known,
        )
        assertEquals(listOf("held", "review"), f.ui.hostTools.skills?.skills?.map { it.id })
        assertEquals(HostFeatureSupport.SUPPORTED, f.ui.hostTools.skillSupport)
        assertTrue(f.skillStore.saved.single().skills.any { it.id == "review" })
    }

    @Test
    fun `a replaced connection generation rejects a late skill delta`() {
        val f = Fixture()
        f.skillStore.held["h1"] = AgentSkillCatalog(
            hostId = "h1",
            scannedAt = 1,
            complete = true,
            skills = listOf(AgentSkill("held", fingerprint = "one")),
        )
        f.link.skillWhileAnswering = { f.epoch = 2 }

        f.coordinator.onConnected()

        assertEquals(listOf("held"), f.ui.hostTools.skills?.skills?.map { it.id })
        assertTrue(f.skillStore.saved.isEmpty())
    }

    @Test
    fun `host rewrite becomes a suggestion only for the unchanged draft`() {
        val f = Fixture()
        f.coordinator.enhancePrompt("fix this", HostPromptEnhanceIntent.FORMAL)

        val suggestion = f.ui.hostTools.enhancement.suggestion
        assertNotNull(suggestion)
        assertEquals("fix this", suggestion?.originalDraft)
        assertEquals("Please fix this.", suggestion?.text)
        f.coordinator.consumeSuggestion()
        assertEquals(HostEnhancementUiState(), f.ui.hostTools.enhancement)
    }

    @Test
    fun `editing the draft cancels the host rewrite and keeps the answer out`() {
        val f = Fixture()
        val gate = CompletableDeferred<String?>()
        f.link.enhanceGate = gate
        f.coordinator.enhancePrompt("fix this", HostPromptEnhanceIntent.FORMAL)

        f.coordinator.onDraftChanged("fix this now")
        gate.complete("Please fix this.")

        assertNull(f.ui.hostTools.enhancement.suggestion)
        assertEquals(HostEnhancementPhase.IDLE, f.ui.hostTools.enhancement.phase)
    }

    @Test
    fun `rewrite failure and old host leave the draft without a suggestion`() {
        val failed = Fixture()
        failed.link.enhanceFailure = MizarError("REMOTE_ERROR", "provider failed")
        failed.coordinator.enhancePrompt("fix this", HostPromptEnhanceIntent.FORMAL)
        assertEquals(HostEnhancementIssue.FAILED, failed.ui.hostTools.enhancement.issue)
        assertNull(failed.ui.hostTools.enhancement.suggestion)

        val old = Fixture()
        old.link.enhanceAnswer = null
        old.coordinator.enhancePrompt("fix this", HostPromptEnhanceIntent.FORMAL)
        assertEquals(HostEnhancementIssue.UNSUPPORTED, old.ui.hostTools.enhancement.issue)
        assertTrue(old.ui.hostTools.enhancement.unsupported)
    }
}
