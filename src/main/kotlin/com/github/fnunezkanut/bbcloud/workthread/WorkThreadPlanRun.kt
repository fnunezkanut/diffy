package com.github.fnunezkanut.bbcloud.workthread

import com.github.fnunezkanut.bbcloud.kiro.acp.KiroTranscript
import java.nio.file.Path

/**
 * The state of a work thread's kiro-cli turns, as Specy shows them. [kind] is the kind of the latest turn, [turns] has
 * one summary per prompt in the [transcript], in the same order, and [credits] and [elapsedMillis] are the latest
 * turn's values. [remainingSteps] is set for [WorkThreadPlanRunStatus.PartlyImplemented]. [buildChanges] lists the files
 * the latest Implement turn changed.
 */
data class WorkThreadPlanRun(
    val status: WorkThreadPlanRunStatus = WorkThreadPlanRunStatus.Idle,
    val transcript: KiroTranscript = KiroTranscript(),
    // A user-facing message for the failure statuses.
    val errorMessage: String? = null,
    // From kiro-cli's turn completion; null when it did not report them.
    val credits: Double? = null,
    val elapsedMillis: Long? = null,
    val kind: WorkThreadTurnKind = WorkThreadTurnKind.Plan,
    val turns: List<WorkThreadTurnSummary> = emptyList(),
    val remainingSteps: Int? = null,
    // Set when an Implement turn ended and changed at least one file; cleared when the next turn starts.
    val buildChanges: BuildChanges? = null
) {
    val isActive: Boolean
        get() = status in ACTIVE

    /** The sum of the known credits of [turns]; null when no turn reported any. */
    val totalCredits: Double?
        get() {
            val known = turns.mapNotNull { turn -> turn.credits }
            return if (known.isEmpty()) null else known.sum()
        }

    private companion object {
        val ACTIVE = setOf(
            WorkThreadPlanRunStatus.Restoring,
            WorkThreadPlanRunStatus.Starting,
            WorkThreadPlanRunStatus.Compacting,
            WorkThreadPlanRunStatus.Running,
            WorkThreadPlanRunStatus.Cancelling
        )
    }
}

enum class WorkThreadPlanRunStatus {
    Idle,
    Restoring,
    Starting,

    // kiro-cli summarizes the conversation before an Implement turn.
    Compacting,
    Running,
    Cancelling,
    Completed,

    // An Implement turn ended normally while the plan still has unchecked steps.
    PartlyImplemented,
    NoPlanWritten,
    Rejected,
    TimedOut,
    Failed
}

/**
 * What a work thread turn sends: the kind, the text and the kiro-cli choices, for one work thread. For a
 * [WorkThreadTurnKind.Plan] turn [prompt] is the plan prompt; for Clarify and Implement it is the user's extra text, blank
 * for an automatic turn. [saveChoices] is false when the choices come from the `auto` fallback (kiro-cli sent no models
 * in time), so the work thread keeps its saved choices.
 */
data class WorkThreadPlanRequest(
    val worktreePath: Path,
    val projectRoot: Path,
    val workThreadName: String,
    val prompt: String,
    val modelId: String?,
    val effort: String?,
    val memoryReflection: Boolean?,
    val saveChoices: Boolean = true,
    val kind: WorkThreadTurnKind = WorkThreadTurnKind.Plan,
    // The plan's own file name when it is not `<workThreadName>.plan.md` (see WorkThreadRecord.planFileName).
    val planFileName: String? = null,
    // The files the user attached to the prompt, already stored where kiro-cli can read them.
    val attachments: List<SpecyPromptAttachment> = emptyList(),
    // The Kiro skill the prompt starts with (`/<name>`), sent to kiro-cli as a leading slash command.
    val skillName: String? = null
) {
    /** A Clarify or Implement turn Diffy sends without user text. */
    val isAutomatic: Boolean
        get() = kind != WorkThreadTurnKind.Plan && prompt.isBlank()

    /** The conversation is compacted before every Implement turn; the plan file carries the context. */
    val compactsFirst: Boolean
        get() = kind == WorkThreadTurnKind.Implement
}