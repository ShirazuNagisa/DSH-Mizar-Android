package me.shirazu.dshmizar.domain

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import me.shirazu.dshmizar.HostEnhancementUiState
import me.shirazu.dshmizar.HostToolsUiState
import me.shirazu.mizar.kit.AgentSkillCatalog
import me.shirazu.mizar.kit.AgentSkillDelta
import me.shirazu.mizar.kit.AgentSkillFingerprint
import me.shirazu.mizar.kit.AgentSkillMerge
import me.shirazu.mizar.kit.AgentSkillStore
import me.shirazu.mizar.kit.HostInfo
import me.shirazu.mizar.kit.MizarConnection
import me.shirazu.mizar.kit.MizarError
import me.shirazu.mizar.kit.ModelSelection
import me.shirazu.mizar.kit.SessionGoalPlanFrame
import me.shirazu.mizar.kit.SessionWorkspaceGitResult

internal data class HostToolsScope(
    val hostId: String,
    val sessionId: String,
    val generation: Int,
)

internal data class HostToolsHostScope(
    val hostId: String,
    val generation: Int,
)

enum class HostFeatureSupport {
    UNKNOWN,
    SUPPORTED,
    UNSUPPORTED,
}

enum class HostEnhancementPhase {
    IDLE,
    RUNNING,
}

enum class HostEnhancementIssue {
    DISCONNECTED,
    NO_MODEL,
    UNSUPPORTED,
    INVALID_ANSWER,
    FAILED,
}

enum class HostPromptEnhanceIntent(val wire: String) {
    MORE_DETAIL("more-detail"),
    BULLET_POINTS("bullet-points"),
    FORMAL("formal"),
}

data class HostPromptSuggestion(
    val sessionId: String,
    val originalDraft: String,
    val text: String,
)

/**
 * The four host workflows that supplement a conversation.
 *
 * Every answer carries or is checked against [HostToolsScope]. A replaced socket
 * increments [epoch], a session switch changes the id, and changing computers
 * changes the host id, so none of the three can be confused with the other.
 */
internal class HostToolsCoordinator(
    private val store: StateStore,
    private val scope: CoroutineScope,
    private val epoch: () -> Int,
    private val link: () -> HostToolsLink?,
    private val skillStore: AgentSkillStore,
    private val workspaceGitPollMillis: Long = 15_000,
) {
    private var sessionJob: Job? = null
    private var skillJob: Job? = null
    private var enhancementJob: Job? = null
    private var enhancementRevision = 0L

    private fun hostScope(): HostToolsHostScope? {
        val hostId = store.state.value.host?.hostId ?: return null
        return HostToolsHostScope(hostId, epoch())
    }

    private fun sessionScope(): HostToolsScope? {
        val current = store.state.value
        val hostId = current.host?.hostId ?: return null
        val sessionId = current.selectedSessionId ?: return null
        return HostToolsScope(hostId, sessionId, epoch())
    }

    private fun hostIsCurrent(target: HostToolsHostScope, allowDisconnected: Boolean = false): Boolean {
        val current = store.state.value.hostTools
        return current.hostId == target.hostId &&
            current.generation == target.generation &&
            epoch() == target.generation &&
            (allowDisconnected || current.connected)
    }

    private fun sessionIsCurrent(target: HostToolsScope): Boolean {
        val current = store.state.value
        return current.host?.hostId == target.hostId &&
            current.selectedSessionId == target.sessionId &&
            epoch() == target.generation &&
            current.hostTools.connected
    }

    /** Start host-scoped work: cached skills first, then one incremental sync. */
    fun onConnected() {
        val target = hostScope() ?: return
        val openSessionId = store.state.value.selectedSessionId
        sessionJob?.cancel()
        skillJob?.cancel()
        enhancementJob?.cancel()
        enhancementRevision += 1
        store.update {
            val previous = it.hostTools
            it.copy(
                hostTools = HostToolsUiState(
                    hostId = target.hostId,
                    sessionId = openSessionId,
                    generation = target.generation,
                    connected = true,
                    skills = previous.skills?.takeIf { catalog -> catalog.hostId == target.hostId },
                ),
            )
        }

        skillJob = scope.launch {
            val cached = runCatching { skillStore.load(target.hostId) }.getOrNull()
            if (cached != null && hostIsCurrent(target)) {
                store.update { state ->
                    if (!hostIsCurrent(target)) return@update state
                    state.copy(
                        hostTools = state.hostTools.copy(
                            skills = cached,
                            skillsLoading = false,
                        ),
                    )
                }
            }
            syncSkills(target, cached)
        }
        if (openSessionId != null) sessionChanged()
    }

    /** Keep the cache useful while marking live-only surfaces unavailable. */
    fun onDisconnected() {
        sessionJob?.cancel()
        skillJob?.cancel()
        enhancementJob?.cancel()
        enhancementRevision += 1
        store.update { state ->
            state.copy(
                hostTools = state.hostTools.copy(
                    connected = false,
                    goalPlan = null,
                    goalPlanLoading = false,
                    goalPlanUnsupported = false,
                    workspaceGit = null,
                    workspaceGitUnsupported = false,
                    enhancement = HostEnhancementUiState(),
                ),
            )
        }
    }

    /** Open or close the session whose goal, plan and Git figures are on screen. */
    fun sessionChanged() {
        sessionJob?.cancel()
        cancelEnhancement()
        val current = store.state.value
        val hostId = current.host?.hostId
        val sessionId = current.selectedSessionId
        val generation = epoch()
        store.update {
            it.copy(
                hostTools = it.hostTools.copy(
                    hostId = hostId,
                    sessionId = sessionId,
                    generation = generation,
                    goalPlan = null,
                    goalPlanLoading = false,
                    goalPlanUnsupported = false,
                    workspaceGit = null,
                    workspaceGitUnsupported = false,
                    enhancement = HostEnhancementUiState(),
                ),
            )
        }
        val target = sessionScope() ?: return
        sessionJob = scope.launch {
            readGoalPlan(target)
            readWorkspaceGit(target)
            while (isActive) {
                delay(workspaceGitPollMillis)
                readWorkspaceGit(target)
            }
        }
    }

    /** Re-read the goal after a turn settles; a failure keeps the last card. */
    fun refreshGoalPlan() {
        val target = sessionScope() ?: return
        scope.launch { readGoalPlan(target) }
    }

    /** Re-read the Git figures now, in addition to the interval poll. */
    fun refreshWorkspaceGit() {
        val target = sessionScope() ?: return
        scope.launch { readWorkspaceGit(target) }
    }

    private suspend fun readGoalPlan(target: HostToolsScope) {
        if (!sessionIsCurrent(target)) return
        store.update { state ->
            if (!sessionIsCurrent(target)) return@update state
            state.copy(hostTools = state.hostTools.copy(goalPlanLoading = true))
        }
        val answer = try {
            link()?.goalPlan(target.sessionId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (!sessionIsCurrent(target)) return
            store.update {
                it.copy(hostTools = it.hostTools.copy(goalPlanLoading = false))
            }
            return
        }
        if (!sessionIsCurrent(target)) return
        if (answer == null) {
            store.update {
                it.copy(
                    hostTools = it.hostTools.copy(
                        goalPlan = null,
                        goalPlanLoading = false,
                        goalPlanUnsupported = true,
                    ),
                )
            }
            return
        }
        if (answer.sessionId != target.sessionId) {
            store.update {
                it.copy(hostTools = it.hostTools.copy(goalPlanLoading = false))
            }
            return
        }
        store.update {
            it.copy(
                hostTools = it.hostTools.copy(
                    goalPlan = answer.takeUnless { frame -> frame.goal == null && frame.plan == null },
                    goalPlanLoading = false,
                    goalPlanUnsupported = false,
                ),
            )
        }
    }

    private suspend fun readWorkspaceGit(target: HostToolsScope) {
        if (!sessionIsCurrent(target) || store.state.value.hostTools.workspaceGitUnsupported) return
        val answer = try {
            link()?.workspaceGit(target.sessionId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            return
        }
        if (!sessionIsCurrent(target)) return
        if (answer == null) {
            store.update {
                it.copy(
                    hostTools = it.hostTools.copy(
                        workspaceGit = null,
                        workspaceGitUnsupported = true,
                    ),
                )
            }
            return
        }
        if (answer.sessionId != target.sessionId) return
        store.update {
            it.copy(
                hostTools = it.hostTools.copy(
                    workspaceGit = answer.git,
                    workspaceGitUnsupported = false,
                ),
            )
        }
    }

    private suspend fun syncSkills(target: HostToolsHostScope, cached: AgentSkillCatalog?) {
        val socketLink = link() ?: return
        val info = try {
            socketLink.hostInfo()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            if (hostIsCurrent(target)) {
                store.update {
                    it.copy(
                        hostTools = it.hostTools.copy(
                            skillsLoading = false,
                            skillSupport = HostFeatureSupport.UNKNOWN,
                        ),
                    )
                }
            }
            return
        }
        if (!hostIsCurrent(target)) return
        val supported = info.plugin?.id == "dsh-mizar" &&
            info.supports(HostInfo.PLUGIN_CAPABILITY_AGENT_SKILLS)
        if (!supported) {
            store.update {
                it.copy(
                    hostTools = it.hostTools.copy(
                        skillsLoading = false,
                        skillSupport = HostFeatureSupport.UNSUPPORTED,
                    ),
                )
            }
            return
        }

        store.update {
            if (!hostIsCurrent(target)) return@update it
            it.copy(
                hostTools = it.hostTools.copy(
                    skills = cached,
                    skillSupport = HostFeatureSupport.SUPPORTED,
                    skillsLoading = true,
                ),
            )
        }
        val known = cached?.skills?.map { skill -> AgentSkillFingerprint(skill.id, skill.fingerprint) }.orEmpty()
        val delta = try {
            socketLink.skillCatalog(known)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: MizarError) {
            if (hostIsCurrent(target)) {
                store.update {
                    it.copy(
                        hostTools = it.hostTools.copy(
                            skillsLoading = false,
                            skillSupport = if (error.isNotImplemented) {
                                HostFeatureSupport.UNSUPPORTED
                            } else {
                                HostFeatureSupport.SUPPORTED
                            },
                        ),
                    )
                }
            }
            return
        } catch (_: Throwable) {
            if (hostIsCurrent(target)) {
                store.update { it.copy(hostTools = it.hostTools.copy(skillsLoading = false)) }
            }
            return
        }
        if (!hostIsCurrent(target)) return
        if (delta == null) {
            store.update {
                it.copy(
                    hostTools = it.hostTools.copy(
                        skillsLoading = false,
                        skillSupport = HostFeatureSupport.UNSUPPORTED,
                    ),
                )
            }
            return
        }
        val held = cached ?: AgentSkillCatalog(
            hostId = target.hostId,
            scannedAt = 0,
            complete = false,
            skills = emptyList(),
        )
        val merged = AgentSkillMerge.merge(held, delta)
        if (!hostIsCurrent(target)) return
        store.update {
            it.copy(
                hostTools = it.hostTools.copy(
                    skills = merged.catalog,
                    skillsLoading = false,
                    skillSupport = HostFeatureSupport.SUPPORTED,
                ),
            )
        }
        if (merged.changed || cached == null) {
            runCatching { skillStore.save(merged.catalog) }
        }
    }

    /**
     * Ask the host's selected model to rewrite one draft.
     *
     * The answer becomes a one-shot suggestion. The field applies it only while
     * its text is still the draft named here; editing, sending, switching sessions
     * or replacing the socket cancels the request and leaves the draft untouched.
     */
    fun enhancePrompt(draft: String, intent: HostPromptEnhanceIntent) {
        val target = sessionScope() ?: return
        val current = store.state.value
        if (!current.hostTools.connected) {
            setEnhancementIssue(HostEnhancementIssue.DISCONNECTED)
            return
        }
        val selection = current.modelChoice[target.sessionId]
            ?: current.stats?.model?.lastUsed
            ?: current.stats?.model?.next
        if (selection == null) {
            setEnhancementIssue(HostEnhancementIssue.NO_MODEL)
            return
        }
        val revision = ++enhancementRevision
        enhancementJob?.cancel()
        store.update {
            if (!sessionIsCurrent(target)) return@update it
            it.copy(
                hostTools = it.hostTools.copy(
                    enhancement = HostEnhancementUiState(
                        phase = HostEnhancementPhase.RUNNING,
                        intent = intent,
                        originalDraft = draft,
                    ),
                ),
            )
        }
        enhancementJob = scope.launch {
            val answer = try {
                link()?.enhancePrompt(
                    sessionId = target.sessionId,
                    provider = selection.provider,
                    model = selection.model,
                    system = HostPromptEnhancement.instructions(intent),
                    draft = draft,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: MizarError) {
                if (enhancementStillCurrent(target, revision, draft)) {
                    store.update {
                        it.copy(
                            hostTools = it.hostTools.copy(
                                enhancement = HostEnhancementUiState(
                                    issue = if (error.isNotImplemented) {
                                        HostEnhancementIssue.UNSUPPORTED
                                    } else {
                                        HostEnhancementIssue.FAILED
                                    },
                                    unsupported = error.isNotImplemented,
                                ),
                            ),
                        )
                    }
                }
                return@launch
            } catch (_: Throwable) {
                if (enhancementStillCurrent(target, revision, draft)) {
                    setEnhancementIssue(HostEnhancementIssue.FAILED, target, revision, draft)
                }
                return@launch
            }
            if (answer == null) {
                if (enhancementStillCurrent(target, revision, draft)) {
                    setEnhancementIssue(HostEnhancementIssue.UNSUPPORTED, target, revision, draft)
                }
                return@launch
            }
            val validation = HostPromptEnhancement.validate(draft, answer)
            if (!enhancementStillCurrent(target, revision, draft)) return@launch
            when (validation) {
                HostPromptEnhancement.Validation.OK -> {
                    store.update {
                        it.copy(
                            hostTools = it.hostTools.copy(
                                enhancement = HostEnhancementUiState(
                                    suggestion = HostPromptSuggestion(
                                        sessionId = target.sessionId,
                                        originalDraft = draft,
                                        text = answer.trim(),
                                    ),
                                ),
                            ),
                        )
                    }
                }

                HostPromptEnhancement.Validation.UNCHANGED -> {
                    store.update {
                        it.copy(
                            hostTools = it.hostTools.copy(
                                enhancement = HostEnhancementUiState(),
                            ),
                        )
                    }
                }

                HostPromptEnhancement.Validation.EMPTY,
                HostPromptEnhancement.Validation.CHANGED_ANCHOR,
                HostPromptEnhancement.Validation.WRONG_LANGUAGE,
                HostPromptEnhancement.Validation.TOO_LONG,
                -> setEnhancementIssue(HostEnhancementIssue.INVALID_ANSWER, target, revision, draft)
            }
        }
    }

    /** The operator moved the draft: a result for the old text can no longer land. */
    fun onDraftChanged(draft: String) {
        val enhancement = store.state.value.hostTools.enhancement
        if (enhancement.phase != HostEnhancementPhase.RUNNING) {
            if (enhancement.issue != null) {
                store.update {
                    it.copy(
                        hostTools = it.hostTools.copy(
                            enhancement = it.hostTools.enhancement.copy(issue = null),
                        ),
                    )
                }
            }
            return
        }
        if (enhancement.originalDraft == draft) return
        cancelEnhancement()
    }

    /** Apply the suggestion once, after the field has accepted it. */
    fun consumeSuggestion() {
        val suggestion = store.state.value.hostTools.enhancement.suggestion ?: return
        val current = store.state.value
        if (current.hostTools.sessionId != suggestion.sessionId) return
        store.update {
            it.copy(hostTools = it.hostTools.copy(enhancement = HostEnhancementUiState()))
        }
    }

    fun cancelEnhancement() {
        enhancementJob?.cancel()
        enhancementJob = null
        enhancementRevision += 1
        store.update {
            it.copy(
                hostTools = it.hostTools.copy(
                    enhancement = it.hostTools.enhancement.copy(
                        phase = HostEnhancementPhase.IDLE,
                        intent = null,
                        originalDraft = null,
                        issue = null,
                    ),
                ),
            )
        }
    }

    fun forgetHost(hostId: String) {
        scope.launch { runCatching { skillStore.remove(hostId) } }
    }

    private fun enhancementStillCurrent(
        target: HostToolsScope,
        revision: Long,
        draft: String,
    ): Boolean {
        val enhancement = store.state.value.hostTools.enhancement
        return revision == enhancementRevision &&
            sessionIsCurrent(target) &&
            enhancement.phase == HostEnhancementPhase.RUNNING &&
            enhancement.originalDraft == draft
    }

    private fun setEnhancementIssue(issue: HostEnhancementIssue) {
        store.update {
            it.copy(
                hostTools = it.hostTools.copy(
                    enhancement = HostEnhancementUiState(
                        issue = issue,
                        unsupported = issue == HostEnhancementIssue.UNSUPPORTED,
                    ),
                ),
            )
        }
    }

    private fun setEnhancementIssue(
        issue: HostEnhancementIssue,
        target: HostToolsScope,
        revision: Long,
        draft: String,
    ) {
        if (!enhancementStillCurrent(target, revision, draft)) return
        store.update {
            it.copy(
                hostTools = it.hostTools.copy(
                    enhancement = HostEnhancementUiState(
                        issue = issue,
                        unsupported = issue == HostEnhancementIssue.UNSUPPORTED,
                    ),
                ),
            )
        }
    }
}

internal interface HostToolsLink {
    suspend fun hostInfo(): HostInfo

    suspend fun goalPlan(sessionId: String): SessionGoalPlanFrame?

    suspend fun workspaceGit(sessionId: String): SessionWorkspaceGitResult?

    suspend fun skillCatalog(known: List<AgentSkillFingerprint>): AgentSkillDelta?

    suspend fun enhancePrompt(
        sessionId: String,
        provider: String,
        model: String,
        system: String,
        draft: String,
    ): String?
}

internal class SocketHostToolsLink(private val socket: MizarConnection) : HostToolsLink {
    override suspend fun hostInfo(): HostInfo = socket.call("host.info")

    override suspend fun goalPlan(sessionId: String): SessionGoalPlanFrame? =
        socket.goalPlan(sessionId)

    override suspend fun workspaceGit(sessionId: String): SessionWorkspaceGitResult? =
        socket.workspaceGit(sessionId)

    override suspend fun skillCatalog(known: List<AgentSkillFingerprint>): AgentSkillDelta? =
        socket.skillCatalog(known)

    override suspend fun enhancePrompt(
        sessionId: String,
        provider: String,
        model: String,
        system: String,
        draft: String,
    ): String? = socket.enhancePrompt(
        sessionId = sessionId,
        provider = provider,
        model = model,
        system = system,
        draft = draft,
    )
}

internal object HostPromptEnhancement {
    private val anchors = Regex("""(?:^|\s)(/[A-Za-z0-9_.:-]+|(?:~?/)?[\w.-]+(?:/[\w.-]+)+)""")
    private val numbers = Regex("""(?<![\w.])\d+(?:\.\d+)?(?![\w.])""")
    private val cjk = Regex("""[\u3400-\u9fff]""")
    private val latin = Regex("""[A-Za-z]""")

    enum class Validation { OK, EMPTY, UNCHANGED, CHANGED_ANCHOR, WRONG_LANGUAGE, TOO_LONG }

    fun instructions(intent: HostPromptEnhanceIntent): String = """
        You rewrite one draft prompt for the DSH-Mizar app.
        Keep the draft's language, facts, intent, constraints, paths and /commands.
        Never add a path, command, skill name, number or requirement absent from the draft.
        Output only the rewritten prompt, with no explanation or code fence.

        ${intentInstruction(intent)}
    """.trimIndent()

    fun validate(original: String, rewritten: String): Validation {
        val draft = original.trim()
        val answer = rewritten.trim()
        if (answer.isEmpty()) return Validation.EMPTY
        if (answer == draft) return Validation.UNCHANGED
        val originalAnchors = (
            anchors.findAll(draft).map { it.value.trim() } +
                numbers.findAll(draft).map { it.value }
            ).toSet()
        val answerAnchors = (
            anchors.findAll(answer).map { it.value.trim() } +
                numbers.findAll(answer).map { it.value }
            ).toSet()
        if (originalAnchors != answerAnchors) return Validation.CHANGED_ANCHOR
        val draftChinese = cjk.containsMatchIn(draft)
        val answerChinese = cjk.containsMatchIn(answer)
        if (draftChinese != answerChinese) return Validation.WRONG_LANGUAGE
        val draftLatin = latin.containsMatchIn(draft)
        val answerLatin = latin.containsMatchIn(answer)
        if (draftLatin && !draftChinese && !answerLatin) return Validation.WRONG_LANGUAGE
        if (answer.length > minOf(draft.length * 3L + 400L, 4096L)) return Validation.TOO_LONG
        return Validation.OK
    }

    private fun intentInstruction(intent: HostPromptEnhanceIntent): String = when (intent) {
        HostPromptEnhanceIntent.MORE_DETAIL ->
            "Intent: add detail implied by the draft's existing task. Do not add a new goal."

        HostPromptEnhanceIntent.BULLET_POINTS ->
            "Intent: turn the draft into bullet points with one existing point per line."

        HostPromptEnhanceIntent.FORMAL ->
            "Intent: make the wording more formal without changing its facts or constraints."
    }
}
