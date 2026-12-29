package com.github.fnunezkanut.bbcloud.ui.workthread

/**
 * A `/skill` query under the caret in the Specy prompt: [anchorStart] is the index of the `/`, [caret] the caret
 * index and [query] the text between them.
 */
internal data class SkillSlashQuery(val anchorStart: Int, val caret: Int, val query: String)

/**
 * Finds the `/skill` query the caret is in. Like the JetBrains Air prompt, a skill command is only recognized when its
 * `/` is the first non-whitespace character of the whole prompt.
 */
internal object SkillSlashQueryDetector {
    private const val MAX_LOOKBACK = 64

    /** The query at the caret, or null when the selection is not collapsed or the caret is not in a leading `/name`. */
    fun find(text: String, selectionStart: Int, selectionEnd: Int): SkillSlashQuery? {
        if (selectionStart != selectionEnd || selectionStart < 0 || selectionStart > text.length) {
            return null
        }
        val caret = selectionStart
        var index = caret - 1
        val lowerBound = (caret - MAX_LOOKBACK - 1).coerceAtLeast(0)
        while (index >= lowerBound) {
            val char = text[index]
            if (char == '/') {
                break
            }
            if (char.isWhitespace()) {
                return null
            }
            index--
        }
        if (index < lowerBound || text[index] != '/') {
            return null
        }
        if (!isTriggerPosition(text = text, anchor = index)) {
            return null
        }
        val query = text.substring(index + 1, caret)
        if (!query.all { char -> isSkillNameChar(char = char) }) {
            return null
        }
        return SkillSlashQuery(anchorStart = index, caret = caret, query = query)
    }

    /** True for the characters a skill name may contain. */
    fun isSkillNameChar(char: Char): Boolean {
        return char in 'a'..'z' || char in 'A'..'Z' || char in '0'..'9' || char == '.' || char == '_' || char == '-'
    }

    /** The `/` at [anchor] starts a skill command only when it is the first non-whitespace character of [text]. */
    private fun isTriggerPosition(text: String, anchor: Int): Boolean {
        return (0 until anchor).all { index -> text[index].isWhitespace() }
    }
}