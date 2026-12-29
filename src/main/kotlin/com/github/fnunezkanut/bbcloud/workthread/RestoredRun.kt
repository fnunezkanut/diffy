package com.github.fnunezkanut.bbcloud.workthread

/** The kind and status a replayed work thread session ends in after an IDE restart. */
data class RestoredRun(val kind: WorkThreadTurnKind, val status: WorkThreadPlanRunStatus)

/**
 * The restored kind and status from the kind of the last replayed turn ([lastKind], null when nothing was replayed),
 * whether the plan file [hasPlan], and its [uncheckedSteps]: a Plan or Clarify turn with a written plan counts as
 * completed; an Implement turn is completed only when no plan step is left unchecked, and otherwise idle, so Specy
 * offers to continue the implementation.
 */
internal fun restoredRun(lastKind: WorkThreadTurnKind?, hasPlan: Boolean, uncheckedSteps: Int): RestoredRun {
    val kind = lastKind ?: WorkThreadTurnKind.Plan
    val status = when {
        kind == WorkThreadTurnKind.Implement -> if (hasPlan && uncheckedSteps == 0) WorkThreadPlanRunStatus.Completed else WorkThreadPlanRunStatus.Idle
        hasPlan -> WorkThreadPlanRunStatus.Completed
        else -> WorkThreadPlanRunStatus.Idle
    }
    return RestoredRun(kind = kind, status = status)
}