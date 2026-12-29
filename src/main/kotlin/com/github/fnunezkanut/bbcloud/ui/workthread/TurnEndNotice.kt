package com.github.fnunezkanut.bbcloud.ui.workthread

import com.github.fnunezkanut.bbcloud.workthread.WorkThreadPlanRun
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadPlanRunStatus
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadTurnKind

/** What a balloon reports when a work thread turn ends while the user is not looking at Specy. */
internal sealed interface TurnEndNotice {
    data object QuestionsReady : TurnEndNotice

    data object Implemented : TurnEndNotice

    data class PartlyImplemented(val remainingSteps: Int) : TurnEndNotice

    data object ImplementationFailed : TurnEndNotice
}

/**
 * The balloon for the change from [previous] to [current], or null. Only a turn that was running and then ended counts
 * (a replay after a restart, or a turn the user stopped, reports nothing): a completed Plan or Clarify turn (both end
 * with questions about the plan), and an Implement turn that completed, left steps unchecked, failed or timed out.
 */
internal fun turnEndNotice(previous: WorkThreadPlanRun, current: WorkThreadPlanRun): TurnEndNotice? {
    if (previous.status !in RUNNING || current.status in RUNNING) {
        return null
    }
    return when (current.kind) {
        WorkThreadTurnKind.Plan,
        WorkThreadTurnKind.Clarify -> {
            if (current.status == WorkThreadPlanRunStatus.Completed) TurnEndNotice.QuestionsReady else null
        }
        WorkThreadTurnKind.Implement -> {
            when (current.status) {
                WorkThreadPlanRunStatus.Completed -> TurnEndNotice.Implemented
                WorkThreadPlanRunStatus.PartlyImplemented -> TurnEndNotice.PartlyImplemented(remainingSteps = current.remainingSteps ?: 0)
                WorkThreadPlanRunStatus.Failed,
                WorkThreadPlanRunStatus.TimedOut -> TurnEndNotice.ImplementationFailed
                else -> null
            }
        }
    }
}

private val RUNNING = setOf(
    WorkThreadPlanRunStatus.Starting,
    WorkThreadPlanRunStatus.Compacting,
    WorkThreadPlanRunStatus.Running,
    WorkThreadPlanRunStatus.Cancelling
)