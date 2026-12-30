package com.github.fnunezkanut.bbcloud.ui.workthread

/** How the user left the Clarify modal ([SpecyClarifyDialog]). */
internal sealed interface SpecyClarifyResult {
    /** Fill Prompt: put [answers] in the prompt box. */
    data class Filled(val answers: List<ClarifyAnswer>) : SpecyClarifyResult

    /** "Type answers myself": focus the prompt box and leave it unchanged. */
    data object Manual : SpecyClarifyResult

    /** Cancel, Esc or the close box: change nothing. */
    data object Cancelled : SpecyClarifyResult
}