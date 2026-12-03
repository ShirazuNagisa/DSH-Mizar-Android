package me.shirazu.dshmizar.ui.conversation

import me.shirazu.dshmizar.Phase
import me.shirazu.dshmizar.domain.AgentCatalog
import me.shirazu.mizar.kit.ContextBreakdown
import me.shirazu.mizar.kit.ContextPressure
import me.shirazu.mizar.kit.ModelCatalog
import me.shirazu.mizar.kit.ModelSelection
import me.shirazu.mizar.kit.ModelSelectionPair
import me.shirazu.mizar.kit.SessionRow
import me.shirazu.mizar.kit.SessionStatsFrame
import me.shirazu.mizar.kit.TokenUsage
import me.shirazu.mizar.kit.WorkspaceRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class SessionInfoProjectionTest {

    private val row = SessionRow(
        sessionId = "session-a",
        updatedAt = 1.0,
        running = false,
        blank = false,
        agentAvailable = true,
        cwd = "/work/project-a",
    )

    @Test
    fun unknownFiguresStayUnknownWhileReportedZeroStaysZero() {
        val snapshot = project(
            stats = SessionStatsFrame(
                tokenUsage = TokenUsage(
                    uncachedInputTokens = 0,
                    outputTokens = 0,
                    cacheReadTokens = 0,
                    cacheWriteTokens = 0,
                    billedInputTokens = 0,
                ),
            ),
        )

        assertEquals(0L, snapshot.inputTokens)
        assertEquals(0L, snapshot.totalTokens)
        assertNull(snapshot.contextWindow)
        assertNull(snapshot.contextPercent)
        assertEquals(SessionInfoStatus.READY, snapshot.status)
    }

    @Test
    fun contextBreakdownIsReducedToCategoriesAndRemainingBudget() {
        val snapshot = project(
            stats = SessionStatsFrame(
                context = ContextPressure(
                    window = 1_000,
                    projectedTokens = 500,
                    percent = 50,
                    breakdown = ContextBreakdown(
                        systemTokens = 100,
                        toolsTokens = 150,
                        messageTokens = 200,
                    ),
                ),
            ),
        )

        assertEquals(50L, snapshot.uncategorizedTokens)
        assertEquals(500L, snapshot.remainingTokens)
        assertEquals(50, snapshot.contextPercent)
    }

    @Test
    fun modelFallsBackFromStatsToPendingChoiceToCatalogDefault() {
        val stats = SessionStatsFrame(
            model = ModelSelectionPair(
                lastUsed = ModelSelection("provider", "last-used"),
                next = ModelSelection("provider", "next"),
            ),
        )
        assertEquals("last-used", project(stats = stats).model)

        val choice = ModelSelection("provider", "chosen")
        assertEquals(
            "chosen",
            project(
                stats = SessionStatsFrame(),
                modelChoice = choice,
                catalog = ModelCatalog(defaultSelection = ModelSelection("provider", "default")),
            ).model,
        )
    }

    @Test
    fun aDifferentSessionIdDoesNotBorrowTheSelectedRowsData() {
        val snapshot = SessionInfoProjection.build(
            hostId = "host",
            sessionId = "session-b",
            sessions = listOf(row),
            titles = mapOf("session-a" to "Project A"),
            workspaces = listOf(WorkspaceRow("workspace-a", "/work/project-a", "Project A")),
            groups = emptyList(),
            stats = null,
            modelChoice = null,
            modelCatalog = null,
            agentCatalog = AgentCatalog(),
            hasPendingInteraction = false,
            phase = Phase.READY,
            reconnecting = false,
            offline = false,
        )

        assertFalse(snapshot.hasSession && snapshot.title == "Project A")
        assertNull(snapshot.directory)
        assertEquals(SessionInfoStatus.UNKNOWN, snapshot.status)
    }

    private fun project(
        stats: SessionStatsFrame?,
        modelChoice: ModelSelection? = null,
        catalog: ModelCatalog? = null,
    ): SessionInfoSnapshot = SessionInfoProjection.build(
        hostId = "host",
        sessionId = "session-a",
        sessions = listOf(row),
        titles = mapOf("session-a" to "Project A"),
        workspaces = listOf(WorkspaceRow("workspace-a", "/work/project-a", "Project A")),
        groups = emptyList(),
        stats = stats,
        modelChoice = modelChoice,
        modelCatalog = catalog,
        agentCatalog = AgentCatalog(),
        hasPendingInteraction = false,
        phase = Phase.READY,
        reconnecting = false,
        offline = false,
    )
}
