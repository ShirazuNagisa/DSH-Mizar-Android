package me.shirazu.mizar.kit

import kotlinx.serialization.Serializable

/**
 * The host's answer to `session.goalPlan`.
 *
 * The desktop composes the goal and plan from independent projections, so every
 * field below is optional. A newer host's unknown phase or step status stays a
 * string on the wire and is mapped to the closest safe state by the app.
 */
@Serializable
data class SessionGoalPlanFrame(
    val sessionId: String,
    val goal: SessionGoal? = null,
    val plan: SessionPlan? = null,
)

/** One session goal, as far as the current host projections can describe it. */
@Serializable
data class SessionGoal(
    val id: String? = null,
    val revision: Int? = null,
    val objective: String? = null,
    val phase: String? = null,
    val blockedReason: String? = null,
    val roundsStarted: Int? = null,
    val maxGoalRounds: Int? = null,
    val createdAt: Double? = null,
    val updatedAt: Double? = null,
) {
    val normalizedPhase: SessionGoalPhase get() = SessionGoalPhase.fromWire(phase)
    val createdAtMillis: Long? get() = createdAt?.toLong()
    val updatedAtMillis: Long? get() = updatedAt?.toLong()
}

/** The goal lifecycle. Unknown wire values read as active, never as completed. */
enum class SessionGoalPhase(val wire: String) {
    ACTIVE("active"),
    PAUSED("paused"),
    BLOCKED("blocked"),
    COMPLETE("complete"),
    ;

    companion object {
        fun fromWire(value: String?): SessionGoalPhase =
            entries.firstOrNull { it.wire == value } ?: ACTIVE
    }
}

/** The host's plan object. */
@Serializable
data class SessionPlan(
    val steps: List<SessionPlanStep> = emptyList(),
) {
    val completedCount: Int get() = steps.count { it.normalizedStatus == SessionPlanStepStatus.COMPLETED }
    val hasStepInProgress: Boolean get() = steps.any { it.normalizedStatus == SessionPlanStepStatus.IN_PROGRESS }
}

/** One plan step. */
@Serializable
data class SessionPlanStep(
    val content: String? = null,
    val status: String? = null,
) {
    val normalizedStatus: SessionPlanStepStatus get() = SessionPlanStepStatus.fromWire(status)
}

/** The three statuses the desktop defines. Unknown values safely read as pending. */
enum class SessionPlanStepStatus(val wire: String) {
    PENDING("pending"),
    IN_PROGRESS("in_progress"),
    COMPLETED("completed"),
    ;

    companion object {
        fun fromWire(value: String?): SessionPlanStepStatus =
            entries.firstOrNull { it.wire == value } ?: PENDING
    }
}
