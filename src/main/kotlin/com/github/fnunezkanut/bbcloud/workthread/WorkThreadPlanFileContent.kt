package com.github.fnunezkanut.bbcloud.workthread

/**
 * The text of a plan file. A file that holds the [PLACEHOLDER_HINT] line (written by earlier Specy versions) is not a
 * plan. A Plan run writes the [PROMPT_HEADING] section holding the user's prompt; kiro-cli writes the plan below it. A prompt line that starts with `#` is written as `\#`, so the
 * prompt can never add a heading and [hasPlan] only sees headings that came after the prompt.
 */
object WorkThreadPlanFileContent {
    const val PROMPT_HEADING = "## User's plan prompt"
    const val PLACEHOLDER_HINT = "Start planning in the Specy window on the right side --->"

    private const val ESCAPE = "\\"

    /**
     * The whole file for a new prompt: the prompt section only. Writing it replaces any older prompt and plan.
     * [attachments] (ready path strings) are listed after the prompt under `Attached files:`, so a later turn knows them.
     */
    fun initial(prompt: String, attachments: List<String> = emptyList()): String {
        val escaped = normalize(text = prompt).trim()
            .lines()
            .joinToString(separator = "\n") { line -> escapeLine(line = line) }
        if (attachments.isEmpty()) {
            return "$PROMPT_HEADING\n\n$escaped\n"
        }
        val files = attachments.joinToString(separator = "\n") { path -> escapeLine(line = "- $path") }
        val body = if (escaped.isEmpty()) "Attached files:\n$files" else "$escaped\n\nAttached files:\n$files"
        return "$PROMPT_HEADING\n\n$body\n"
    }

    /**
     * The text of a new work thread's plan file: the work thread name as a title and [PLACEHOLDER_HINT]. Work thread
     * names only hold `A-Z a-z 0-9 - _`, so the name needs no Markdown escaping.
     */
    fun placeholder(workThreadName: String): String {
        return "# $workThreadName\n\n$PLACEHOLDER_HINT\n"
    }

    /**
     * True while a line of [content] is [PLACEHOLDER_HINT] (ignoring surrounding spaces). The title and any notes do
     * not matter; the file stops being a placeholder once the hint line is removed or changed.
     */
    fun isPlaceholder(content: String): Boolean {
        return normalize(text = content).lines().any { line -> line.trim() == PLACEHOLDER_HINT }
    }

    /**
     * True when a heading after the prompt section is followed by at least one non-blank line. A file that still holds
     * the [PLACEHOLDER_HINT] line is not a plan, whatever else it holds. Any other file without the prompt heading but
     * with text counts as a plan, because the user or an agent rewrote it.
     */
    fun hasPlan(content: String): Boolean {
        if (isPlaceholder(content = content)) {
            return false
        }
        val lines = normalize(text = content).lines()
        val promptIndex = lines.indexOfFirst { line -> line.trim() == PROMPT_HEADING }
        if (promptIndex < 0) {
            return lines.any { line -> line.isNotBlank() }
        }
        val rest = lines.drop(promptIndex + 1)
        val headingIndex = rest.indexOfFirst { line -> isHeading(line = line) }
        if (headingIndex < 0) {
            return false
        }
        return rest.drop(headingIndex + 1).any { line -> line.isNotBlank() }
    }

    /** The user's prompt from the prompt section, unescaped; null when the file has no prompt heading. */
    fun promptOf(content: String): String? {
        val lines = normalize(text = content).lines()
        val promptIndex = lines.indexOfFirst { line -> line.trim() == PROMPT_HEADING }
        if (promptIndex < 0) {
            return null
        }
        return lines.drop(promptIndex + 1)
            .takeWhile { line -> !isHeading(line = line) }
            .joinToString(separator = "\n") { line -> unescapeLine(line = line) }
            .trim()
    }

    /**
     * The number of Markdown tasks (`- [ ]` and checked `- [x]`, also with `*` or `+`) in the plan below the prompt
     * section, or in the whole file when it has no prompt heading. Tasks inside fenced code blocks do not count, and
     * neither do tasks in the prompt section, because the user's own text may contain checkboxes.
     */
    fun steps(content: String): PlanStepCounts {
        var inFence = false
        var total = 0
        var unchecked = 0
        planTaskLines(content = content).forEach { line ->
            val trimmed = line.trimStart()
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                inFence = !inFence
                return@forEach
            }
            if (!inFence && ANY_TASK.containsMatchIn(line)) {
                total++
                if (UNCHECKED_TASK.containsMatchIn(line)) {
                    unchecked++
                }
            }
        }
        return PlanStepCounts(total = total, unchecked = unchecked)
    }

    /**
     * The number of unchecked Markdown tasks (`- [ ]`, also with `*` or `+`) in the plan below the prompt section, or in
     * the whole file when it has no prompt heading. Tasks inside fenced code blocks do not count, and neither do tasks
     * in the prompt section, because the user's own text may contain checkboxes.
     */
    fun uncheckedSteps(content: String): Int {
        return steps(content = content).unchecked
    }

    /**
     * The number of numbered questions in the `## Open questions` sections of the plan below the prompt section, or of
     * the whole file when it has no prompt heading. A section ends at the next `#` or `##` heading. Numbered lines
     * (`1.` or `2)`) and numbered `###` subheadings count; bullets, lettered options and plain text do not. Lines inside
     * fenced code blocks do not count, and neither does the prompt section.
     */
    fun openQuestions(content: String): Int {
        var inFence = false
        var inSection = false
        var count = 0
        planTaskLines(content = content).forEach { line ->
            val trimmed = line.trimStart()
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                inFence = !inFence
                return@forEach
            }
            if (inFence) {
                return@forEach
            }
            if (OPEN_QUESTIONS_HEADING.containsMatchIn(line)) {
                inSection = true
            } else if (TOP_LEVEL_HEADING.containsMatchIn(line)) {
                inSection = false
            } else if (inSection && (NUMBERED_ITEM.containsMatchIn(line) || NUMBERED_SUBHEADING.containsMatchIn(line))) {
                count++
            }
        }
        return count
    }

    private fun planTaskLines(content: String): List<String> {
        val lines = normalize(text = content).lines()
        val promptIndex = lines.indexOfFirst { line -> line.trim() == PROMPT_HEADING }
        if (promptIndex < 0) {
            return lines
        }
        val rest = lines.drop(promptIndex + 1)
        val headingIndex = rest.indexOfFirst { line -> isHeading(line = line) }
        return if (headingIndex < 0) emptyList() else rest.drop(headingIndex)
    }

    private val ANY_TASK = Regex("""^\s*[-*+] \[[ xX]](\s|$)""")
    private val UNCHECKED_TASK = Regex("""^\s*[-*+] \[ ](\s|$)""")

    private val OPEN_QUESTIONS_HEADING = Regex("""^##\s+open questions(\s.*)?$""", RegexOption.IGNORE_CASE)
    private val TOP_LEVEL_HEADING = Regex("""^#{1,2}(\s|$)""")
    private val NUMBERED_ITEM = Regex("""^\s{0,3}\d+[.)]\s+\S""")
    private val NUMBERED_SUBHEADING = Regex("""^#{3,6}\s+\d+""")

    private fun normalize(text: String): String {
        return text.replace("\r\n", "\n").replace('\r', '\n')
    }

    private fun isHeading(line: String): Boolean {
        return line.trimStart().startsWith("#")
    }

    private fun escapeLine(line: String): String {
        val indent = line.length - line.trimStart().length
        if (!line.trimStart().startsWith("#")) {
            return line
        }
        return line.substring(0, indent) + ESCAPE + line.substring(indent)
    }

    private fun unescapeLine(line: String): String {
        val indent = line.length - line.trimStart().length
        val trimmed = line.trimStart()
        if (!trimmed.startsWith("$ESCAPE#")) {
            return line
        }
        return line.substring(0, indent) + trimmed.removePrefix(ESCAPE)
    }
}

/** The Markdown task counts in a plan: [total] checkboxes and how many of them are still [unchecked]. */
data class PlanStepCounts(val total: Int, val unchecked: Int)