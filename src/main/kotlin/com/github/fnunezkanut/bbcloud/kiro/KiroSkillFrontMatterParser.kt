package com.github.fnunezkanut.bbcloud.kiro

/**
 * Reads `name` and `description` from the YAML front matter at the top of a `SKILL.md` (the block between the leading
 * `---` and the next `---`). It is a small reader for the shapes skill files use, not a YAML parser: top-level keys
 * only, plain, single-quoted and double-quoted scalars, folded and literal block scalars (`>`, `|` and their `-`/`+`
 * forms) and plain values that continue on indented lines. Nested blocks such as `metadata:` are skipped. It never
 * throws; text without front matter gives null.
 */
object KiroSkillFrontMatterParser {
    /** The values read from the front matter; a key that is missing or empty is null. */
    data class FrontMatter(val name: String?, val description: String?)

    private const val DELIMITER = "---"
    private val TOP_LEVEL_KEY = Regex("^([A-Za-z0-9_-]+):(.*)$")
    private val WHITESPACE_RUN = Regex("\\s+")

    /** The front matter of [text], or null when [text] does not start with a `---` line. */
    fun parse(text: String): FrontMatter? {
        val lines = text.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n').split('\n')
        if (lines.isEmpty() || lines.first().trimEnd() != DELIMITER) {
            return null
        }
        val body = lines.drop(1).takeWhile { line -> line.trimEnd() != DELIMITER && line.trimEnd() != "..." }
        var name: String? = null
        var description: String? = null
        var index = 0
        while (index < body.size) {
            val match = TOP_LEVEL_KEY.matchEntire(body[index])
            if (match == null) {
                index++
                continue
            }
            val continuation = continuationLines(body = body, from = index + 1)
            val key = match.groupValues[1]
            if (key == "name" || key == "description") {
                val value = scalarValue(first = match.groupValues[2].trim(), continuation = continuation)
                if (key == "name") {
                    name = value?.trim()?.takeIf { it.isNotEmpty() }
                } else {
                    description = value?.let { collapseWhitespace(text = it) }?.takeIf { it.isNotEmpty() }
                }
            }
            index += 1 + continuation.size
        }
        return FrontMatter(name = name, description = description)
    }

    /** The indented or blank lines after a key, up to the next top-level line. */
    private fun continuationLines(body: List<String>, from: Int): List<String> {
        val lines = mutableListOf<String>()
        var index = from
        while (index < body.size) {
            val line = body[index]
            val isIndented = line.isNotEmpty() && (line[0] == ' ' || line[0] == '\t')
            if (!isIndented && line.isNotBlank()) {
                break
            }
            lines += line
            index++
        }
        return lines
    }

    private fun scalarValue(first: String, continuation: List<String>): String? {
        val following = continuation.map { line -> line.trim() }.filter { line -> line.isNotEmpty() }
        return when {
            first.startsWith(">") || first.startsWith("|") -> {
                following.joinToString(separator = " ")
            }
            first.startsWith("\"") -> {
                doubleQuoted(text = joinLines(first = first, following = following))
            }
            first.startsWith("'") -> {
                singleQuoted(text = joinLines(first = first, following = following))
            }
            else -> {
                plain(text = joinLines(first = first, following = following))
            }
        }
    }

    private fun joinLines(first: String, following: List<String>): String {
        return (listOf(first) + following).filter { line -> line.isNotEmpty() }.joinToString(separator = " ")
    }

    private fun doubleQuoted(text: String): String {
        val result = StringBuilder()
        var index = 1
        while (index < text.length) {
            val char = text[index]
            if (char == '"') {
                break
            }
            if (char == '\\' && index + 1 < text.length) {
                val next = text[index + 1]
                result.append(
                    when (next) {
                        'n', 't' -> ' '
                        else -> next
                    }
                )
                index += 2
                continue
            }
            result.append(char)
            index++
        }
        return result.toString()
    }

    private fun singleQuoted(text: String): String {
        val result = StringBuilder()
        var index = 1
        while (index < text.length) {
            val char = text[index]
            if (char == '\'') {
                if (index + 1 < text.length && text[index + 1] == '\'') {
                    result.append('\'')
                    index += 2
                    continue
                }
                break
            }
            result.append(char)
            index++
        }
        return result.toString()
    }

    /** A plain scalar without a trailing ` #` comment. */
    private fun plain(text: String): String {
        val comment = text.indexOf(" #")
        return if (comment >= 0) text.substring(0, comment) else text
    }

    private fun collapseWhitespace(text: String): String {
        return text.replace(WHITESPACE_RUN, " ").trim()
    }
}