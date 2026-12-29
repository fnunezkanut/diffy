package com.github.fnunezkanut.bbcloud.kiro

/** Turns kiro-cli's reply into a commit message: no code fence, wrapping quotes, label or extra blank lines. */
internal object KiroCommitMessageCleaner {
    private val FENCE = Regex("""^```[A-Za-z0-9_+-]*\n(.*?)\n?```$""", RegexOption.DOT_MATCHES_ALL)
    private val LABEL = Regex("""^(\*\*)?commit message:?(\*\*)?:?[ \t]*\n?""", RegexOption.IGNORE_CASE)
    private val EXTRA_BLANK_LINES = Regex("""\n{3,}""")
    private val WRAPPERS = listOf(Pair('"', '"'), Pair('\'', '\''), Pair('`', '`'), Pair('\u201C', '\u201D'))

    /** The cleaned message, or null when nothing is left. */
    fun clean(reply: String): String? {
        var text = reply.replace(oldValue = "\r\n", newValue = "\n").replace(oldChar = '\r', newChar = '\n').trim()
        text = LABEL.replaceFirst(input = text, replacement = "").trim()
        FENCE.matchEntire(input = text)?.let { match -> text = match.groupValues[1].trim() }
        text = LABEL.replaceFirst(input = text, replacement = "").trim()
        text = unwrap(text = text)
        text = text.lines().joinToString(separator = "\n") { line -> line.trimEnd() }
        text = EXTRA_BLANK_LINES.replace(input = text, replacement = "\n\n").trim()
        return text.ifBlank { null }
    }

    private fun unwrap(text: String): String {
        if (text.length < 2) {
            return text
        }
        val wrapper = WRAPPERS.firstOrNull { (open, close) -> text.first() == open && text.last() == close } ?: return text
        val inner = text.substring(1, text.length - 1)
        return if (inner.contains(wrapper.first) || inner.contains(wrapper.second)) text else inner.trim()
    }
}