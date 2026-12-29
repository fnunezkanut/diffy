package com.github.fnunezkanut.bbcloud.workthread

/** One lettered option of a [PlanQuestion]: its [label] (`3a`), its [text] without the marker, and whether kiro-cli [recommended] it. */
data class PlanQuestionOption(val label: String, val text: String, val recommended: Boolean)