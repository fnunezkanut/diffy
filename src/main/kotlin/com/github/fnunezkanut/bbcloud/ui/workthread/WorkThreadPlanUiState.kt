package com.github.fnunezkanut.bbcloud.ui.workthread

import com.github.fnunezkanut.bbcloud.kiro.KiroCliLoginStatus
import com.github.fnunezkanut.bbcloud.kiro.KiroCliModel
import com.github.fnunezkanut.bbcloud.kiro.KiroCliSessionOptionsState
import com.github.fnunezkanut.bbcloud.workthread.PlanQuestion
import com.github.fnunezkanut.bbcloud.workthread.SpecyPlanEntry
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadPlanFile
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadPlanRequest
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadPlanRun
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadPlanRunStatus
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadRecord
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadTurnKind
import java.nio.file.Path

/**
 * The state of a project's Specy plan. There is no stored stage: what the prompt sends follows from the plan file and
 * its name. Before the first prompt there is no [record]; once a plan is written the prompt refines it (Clarify), and
 * once the user clicked Build Plan the plan carries its slug ([WorkThreadRecord.isImplementing]) and the prompt adds
 * instructions to the implementation.
 */
data class WorkThreadPlanUiState(
    // Null until the first prompt creates the plan.
    val record: WorkThreadRecord? = null,
    // Whether the plan file holds a plan below the prompt section.
    val planWritten: Boolean = false,
    // The plan's unchecked steps; null before a plan is written. Zero means every step is checked.
    val planStepsRemaining: Int? = null,
    // The numbered questions in the plan's `## Open questions` sections; null before a plan is written.
    val planOpenQuestions: Int? = null,
    // The open questions with lettered options that parsed, for the Clarify modal; empty before a plan is written.
    val planQuestions: List<PlanQuestion> = emptyList(),
    // The plan's total checkboxes; null before a plan is written, zero for a plan without tasks.
    val planStepsTotal: Int? = null,
    // Whether the plan file is open in an editor tab of this project.
    val planOpenInEditor: Boolean = false,
    val kiroOptions: KiroCliSessionOptionsState = KiroCliSessionOptionsState.Loading,
    // The installed kiro-cli version; null until it is checked, or when kiro-cli is not found.
    val kiroCliVersion: String? = null,
    // Whether kiro-cli is logged in to Kiro; a missing login disables sending and shows the login banner.
    val kiroLogin: KiroCliLoginStatus = KiroCliLoginStatus.Unknown,
    val selectedModelId: String? = null,
    // Null when the selected model has no effort setting.
    val selectedEffort: String? = null,
    // Null when kiro-cli has no memory reflection option.
    val memoryReflection: Boolean? = null,
    val run: WorkThreadPlanRun = WorkThreadPlanRun(),
    // The last turn sent from this panel, for "Try again".
    val lastRequest: WorkThreadPlanRequest? = null,
    // The Markdown files in `.agents/plans/`, newest first; null until the folder was first listed.
    val existingPlans: List<SpecyPlanEntry>? = null,
    // Whether the project has a git repository, so a built plan offers Commit Changes.
    val hasGitRepository: Boolean = false,
    // The files added to the prompt box that are not sent yet.
    val attachments: List<Path> = emptyList(),
    // A short warning under the prompt box about files that were not added; null when there is none.
    val attachmentNotice: String? = null
) {
    /**
     * The user clicked Build Plan for this plan: a Specy plan was renamed with its slug, and a plan file without a
     * Specy name had an Implement turn.
     */
    val isImplementing: Boolean
        get() {
            val current = record ?: return false
            if (current.planFileName == null) {
                return current.isImplementing
            }
            return run.turns.any { turn -> turn.kind == WorkThreadTurnKind.Implement }
        }

    /**
     * The empty plan page shows the existing plans (or what Specy does when there are none) where the transcript goes,
     * until a turn starts or a session is replayed.
     */
    val showSessionsHeader: Boolean
        get() = existingPlans != null && run.turns.isEmpty() && run.transcript.items.isEmpty() && !run.isActive

    /** The file name of the current plan in `.agents/plans/`; null before the first prompt. */
    val currentPlanFileName: String?
        get() = record?.let { current -> WorkThreadPlanFile.fileName(workThreadName = current.name, planFileName = current.planFileName) }

    /** The page has no plan and no turn yet, so New Plan has nothing to clear. */
    val isNewPlan: Boolean
        get() = record == null && run.turns.isEmpty() && run.transcript.items.isEmpty()

    /** What the always-visible prompt sends now. */
    val promptPurpose: WorkThreadTurnKind
        get() = when {
            isImplementing -> WorkThreadTurnKind.Implement
            planWritten -> WorkThreadTurnKind.Clarify
            else -> WorkThreadTurnKind.Plan
        }

    val models: List<KiroCliModel>
        get() = (kiroOptions as? KiroCliSessionOptionsState.Loaded)?.options?.models.orEmpty()

    val selectedModel: KiroCliModel?
        get() = models.firstOrNull { model -> model.id == selectedModelId }

    /** The options are the `auto` fallback because kiro-cli sent no models in time. */
    val isFallbackOptions: Boolean
        get() = (kiroOptions as? KiroCliSessionOptionsState.Loaded)?.options?.isFallback == true

    val isRunning: Boolean
        get() = run.isActive

    /** The files-changed box shows after an Implement turn that changed files, however it ended, until the next turn. */
    val showBuildChanges: Boolean
        get() = !isRunning && run.kind == WorkThreadTurnKind.Implement && run.buildChanges != null

    /** The last Implement turn ended with every plan step checked. */
    val isImplemented: Boolean
        get() = run.kind == WorkThreadTurnKind.Implement && run.status == WorkThreadPlanRunStatus.Completed

    /** The plan has tasks and none is unchecked, so Build Plan is hidden. */
    val allStepsImplemented: Boolean
        get() = planWritten && planStepsTotal != null && planStepsTotal > 0 && planStepsRemaining == 0

    /** A plan exists and no run is active, so the status line offers Open plan. */
    val canOpenPlan: Boolean
        get() = planWritten && !isRunning

    /** kiro-cli is known not to be logged in to Kiro, so Specy shows the login banner. */
    val isKiroNotLoggedIn: Boolean
        get() = kiroLogin == KiroCliLoginStatus.NotLoggedIn

    /** Whether a prompt can be sent now (the text must also not be blank). */
    val canSend: Boolean
        get() = !isRunning && !isKiroNotLoggedIn && kiroOptions is KiroCliSessionOptionsState.Loaded

    /**
     * Once a plan is written the full-width Build Plan button shows above the prompt, until every step is checked:
     * a fully built plan has nothing left to build.
     */
    val showImplementButton: Boolean
        get() = !isRunning && record != null && planWritten && !allStepsImplemented

    /**
     * kiro-cli asked questions the user has not answered yet. Once the user clicked Build Plan, questions no longer
     * matter.
     */
    val isAwaitingClarification: Boolean
        get() = planWritten && !isImplementing && (planOpenQuestions ?: 0) > 0

    /**
     * The primary Clarify button above Build Plan opens the modal that answers kiro-cli's questions. It needs questions
     * whose options parsed; otherwise the user answers by typing in the prompt.
     */
    val showClarifyButton: Boolean
        get() = !isRunning && record != null && isAwaitingClarification && planQuestions.isNotEmpty()

    /** Build Plan is a primary button, unless kiro-cli waits for answers to its questions. */
    val isImplementButtonPrimary: Boolean
        get() = !isAwaitingClarification

    /**
     * Once every step of the plan is checked, Commit Changes takes Build Plan's place and opens the Visual Git commit
     * view. It needs a git repository in the project.
     */
    val showCommitChangesButton: Boolean
        get() = !isRunning && record != null && allStepsImplemented && hasGitRepository

    /** The button continues an implementation that was started before. */
    val isContinuingImplementation: Boolean
        get() = isImplementing

    /** "Try again" repeats the last Plan or Clarify turn; an Implement turn is continued with the button instead. */
    val canRetry: Boolean
        get() = lastRequest != null && canSend && run.kind != WorkThreadTurnKind.Implement
}