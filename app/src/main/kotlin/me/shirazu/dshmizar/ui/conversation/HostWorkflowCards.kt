package me.shirazu.dshmizar.ui.conversation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import me.shirazu.dshmizar.R
import me.shirazu.dshmizar.ui.MizarColors
import me.shirazu.dshmizar.ui.design.Corner
import me.shirazu.mizar.kit.SessionGoal
import me.shirazu.mizar.kit.SessionGoalPhase
import me.shirazu.mizar.kit.SessionGoalPlanFrame
import me.shirazu.mizar.kit.SessionPlan
import me.shirazu.mizar.kit.SessionPlanStep
import me.shirazu.mizar.kit.SessionPlanStepStatus

/**
 * Read-only projections of the goal and plan the desktop already maintains.
 *
 * The cards stay inside the transcript so they scroll with the conversation and
 * never cover the current answer. They disappear when the host no longer answers.
 */
@Composable
internal fun HostWorkflowCards(frame: SessionGoalPlanFrame, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        frame.goal?.let { GoalCard(it) }
        frame.plan?.takeIf { it.steps.isNotEmpty() }?.let { PlanCard(it) }
    }
}

@Composable
private fun GoalCard(goal: SessionGoal) {
    val phase = goal.normalizedPhase
    WorkflowCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.host_goal).uppercase(),
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                goalPhaseLabel(phase),
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = goalPhaseColor(phase),
            )
        }
        Spacer(Modifier.size(7.dp))
        Text(
            goal.objective.orEmpty(),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        goal.blockedReason?.takeIf { it.isNotBlank() }?.let { reason ->
            Spacer(Modifier.size(6.dp))
            Text(reason, style = MaterialTheme.typography.bodySmall, color = MizarColors.Waiting)
        }
    }
}

@Composable
private fun PlanCard(plan: SessionPlan) {
    WorkflowCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.host_plan).uppercase(),
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.weight(1f))
            Text(
                "${plan.completedCount}/${plan.steps.size}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.size(6.dp))
        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            plan.steps.forEach { step -> PlanRow(step) }
        }
    }
}

@Composable
private fun PlanRow(step: SessionPlanStep) {
    val status = step.normalizedStatus
    val (icon, tint, label) = when (status) {
        SessionPlanStepStatus.PENDING -> Triple(
            Icons.Default.RadioButtonUnchecked,
            MaterialTheme.colorScheme.onSurfaceVariant,
            R.string.host_plan_pending,
        )

        SessionPlanStepStatus.IN_PROGRESS -> Triple(
            Icons.Default.PlayCircle,
            MizarColors.Running,
            R.string.host_plan_in_progress,
        )

        SessionPlanStepStatus.COMPLETED -> Triple(
            Icons.Default.CheckCircle,
            MizarColors.Running,
            R.string.host_plan_completed,
        )
    }
    Row(verticalAlignment = Alignment.Top) {
        Icon(
            icon,
            contentDescription = stringResource(label),
            tint = tint,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            step.content.orEmpty(),
            style = MaterialTheme.typography.bodyMedium,
            color = if (status == SessionPlanStepStatus.COMPLETED) {
                MaterialTheme.colorScheme.onSurfaceVariant
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun WorkflowCard(content: @Composable () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = Corner.md,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), content = { content() })
    }
}

@Composable
private fun goalPhaseLabel(phase: SessionGoalPhase): String = stringResource(
    when (phase) {
        SessionGoalPhase.ACTIVE -> R.string.host_goal_active
        SessionGoalPhase.PAUSED -> R.string.host_goal_paused
        SessionGoalPhase.BLOCKED -> R.string.host_goal_blocked
        SessionGoalPhase.COMPLETE -> R.string.host_goal_complete
    },
)

@Composable
private fun goalPhaseColor(phase: SessionGoalPhase) = when (phase) {
    SessionGoalPhase.ACTIVE, SessionGoalPhase.COMPLETE -> MizarColors.Running
    SessionGoalPhase.PAUSED -> MaterialTheme.colorScheme.onSurfaceVariant
    SessionGoalPhase.BLOCKED -> MizarColors.Failure
}
