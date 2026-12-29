package com.github.fnunezkanut.bbcloud.workthread

/**
 * The instruction templates Specy sends to kiro-cli, each shipped as a plugin resource at [resourcePath] and editable
 * on the Settings page. [Plan] covers both Plan and Clarify turns; [Implement] covers Implement turns.
 */
enum class WorkThreadInstructionTemplate(val resourcePath: String) {
    Plan(resourcePath = "/workthread/planInstructions.md"),
    Implement(resourcePath = "/workthread/implementInstructions.md");

    companion object {
        /** The template a turn of [kind] uses. */
        fun of(kind: WorkThreadTurnKind): WorkThreadInstructionTemplate {
            return when (kind) {
                WorkThreadTurnKind.Plan,
                WorkThreadTurnKind.Clarify -> Plan
                WorkThreadTurnKind.Implement -> Implement
            }
        }
    }
}