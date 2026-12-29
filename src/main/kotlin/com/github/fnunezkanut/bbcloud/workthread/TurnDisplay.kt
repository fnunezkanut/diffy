package com.github.fnunezkanut.bbcloud.workthread

/** How a replayed user message of a work thread's kiro-cli session is shown (see [WorkThreadTurnInstructions.replayDisplay]). */
sealed interface TurnDisplay {
    /** The plan instructions, shown as the plan prompt from the plan file. */
    data object PlanPrompt : TurnDisplay

    /** A Clarify or Implement turn Diffy sent without user text. */
    data class Automatic(val kind: WorkThreadTurnKind) : TurnDisplay

    /** A Clarify or Implement turn that carried the user's [text]. */
    data class UserText(val kind: WorkThreadTurnKind, val text: String) : TurnDisplay
}