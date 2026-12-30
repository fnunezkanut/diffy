package com.github.fnunezkanut.bbcloud.ui.workthread

/** The reply text the Clarify modal puts in the Specy prompt box. */
internal object ClarifyAnswersFormat {
    /**
     * One line per answered question in [answers] order: `3: 3a (option text)` for an option, `4: Other: text` for the
     * user's own answer. Skipped questions are left out. Non-blank [earlierText] (what the prompt box held before) follows
     * after a blank line.
     */
    fun format(answers: List<ClarifyAnswer>, earlierText: String): String {
        val lines = answers.mapNotNull { answer -> lineOf(answer = answer) }
        val earlier = earlierText.trim()
        if (earlier.isEmpty()) {
            return lines.joinToString(separator = "\n")
        }
        return lines.joinToString(separator = "\n") + "\n\n" + earlier
    }

    /** Fill Prompt is enabled when at least one question is answered and no Other answer is blank. */
    fun canFill(answers: List<ClarifyAnswer>): Boolean {
        val answered = answers.filterNot { answer -> answer is ClarifyAnswer.Skip }
        return answered.isNotEmpty() && answered.none { answer -> answer is ClarifyAnswer.Other && answer.text.isBlank() }
    }

    private fun lineOf(answer: ClarifyAnswer): String? {
        return when (answer) {
            is ClarifyAnswer.Choice -> {
                "${answer.number}: ${answer.option.label} (${answer.option.text})"
            }
            is ClarifyAnswer.Other -> {
                "${answer.number}: Other: ${singleLine(text = answer.text)}"
            }
            is ClarifyAnswer.Skip -> {
                null
            }
        }
    }

    private fun singleLine(text: String): String {
        return text.trim().replace(Regex("""\s*\n\s*"""), " ")
    }
}