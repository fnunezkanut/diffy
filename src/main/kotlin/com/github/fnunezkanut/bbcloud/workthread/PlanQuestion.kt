package com.github.fnunezkanut.bbcloud.workthread

/**
 * One numbered question in the plan's `## Open questions` section: its [number] (3 for `3.`), the question [text] and the
 * lettered [options] kiro-cli offered. A question always has at least one option.
 */
data class PlanQuestion(val number: Int, val text: String, val options: List<PlanQuestionOption>)