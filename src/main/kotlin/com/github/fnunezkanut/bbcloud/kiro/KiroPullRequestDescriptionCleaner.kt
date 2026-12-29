package com.github.fnunezkanut.bbcloud.kiro

/** Turns kiro-cli's reply into a pull request description: no wrapping code fence, label or extra blank lines. */
internal object KiroPullRequestDescriptionCleaner {
    private val FENCE = Regex("""^```[A-Za-z0-9_+-]*\n(.*?)\n?```$""", RegexOption.DOT_MATCHES_ALL)
    private val LABEL = Regex("""^(\*\*)?(pull request )?description:?(\*\*)?:?[ \t]*\n?""", RegexOption.IGNORE_CASE)
    private val EXTRA_BLANK_LINES = Regex("""\n{3,}""")

    /** The cleaned description, or null when nothing is left. */
    fun clean(reply: String): String? {
        var text = reply.replace(oldValue = "\r\n", newValue = "\n").replace(oldChar = '\r', newChar = '\n').trim()
        text = LABEL.replaceFirst(input = text, replacement = "").trim()
        FENCE.matchEntire(input = text)?.let { match ->
            if (!match.groupValues[1].contains("```")) {
                text = match.groupValues[1].trim()
            }
        }
        text = LABEL.replaceFirst(input = text, replacement = "").trim()
        text = text.lines().joinToString(separator = "\n") { line -> line.trimEnd() }
        text = EXTRA_BLANK_LINES.replace(input = text, replacement = "\n\n").trim()
        return text.ifBlank { null }
    }
}