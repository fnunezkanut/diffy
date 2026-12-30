package com.github.fnunezkanut.bbcloud.ui.workthread

import com.github.fnunezkanut.bbcloud.workthread.PlanQuestionOption

/** The user's answer to one question in the Clarify modal, for the question numbered [number]. */
internal sealed interface ClarifyAnswer {
    val number: Int

    /** One of kiro-cli's lettered options. */
    data class Choice(override val number: Int, val option: PlanQuestionOption) : ClarifyAnswer

    /** The user's own answer typed in the Other field. */
    data class Other(override val number: Int, val text: String) : ClarifyAnswer

    /** Left unanswered, so the question stays open in the plan. */
    data class Skip(override val number: Int) : ClarifyAnswer
}