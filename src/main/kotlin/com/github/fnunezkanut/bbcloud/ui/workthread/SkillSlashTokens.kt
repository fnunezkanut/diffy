package com.github.fnunezkanut.bbcloud.ui.workthread

import com.github.fnunezkanut.bbcloud.kiro.KiroSkill

/** The leading `/skill` command of a Specy prompt: reading it at send time and inserting a picked skill. */
internal object SkillSlashTokens {
    /**
     * The known skill [text] starts with, like the JetBrains Air prompt: the text after leading whitespace starts with
     * `/`, and the token up to the first whitespace (or the end) is exactly the name of one of [skills]. Later `/name`
     * tokens are plain text; an unknown name gives null.
     */
    fun leadingSkill(text: String, skills: List<KiroSkill>): KiroSkill? {
        val trimmed = text.trimStart()
        if (!trimmed.startsWith("/")) {
            return null
        }
        val name = trimmed.substring(1).takeWhile { char -> !char.isWhitespace() }
        if (name.isEmpty()) {
            return null
        }
        return skills.firstOrNull { skill -> skill.name == name }
    }

    /**
     * [text] with the `/query` of [query] replaced by `/<skillName>` and one space after it (unless whitespace already
     * follows), and the caret index after that space.
     */
    fun insertSkill(text: String, query: SkillSlashQuery, skillName: String): Pair<String, Int> {
        val before = text.substring(0, query.anchorStart)
        val after = text.substring(query.caret.coerceIn(query.anchorStart, text.length))
        val token = "/$skillName"
        val needsSpace = after.isEmpty() || !after[0].isWhitespace()
        val inserted = if (needsSpace) "$token " else token
        val caret = before.length + token.length + 1
        return Pair(before + inserted + after, caret.coerceAtMost(before.length + inserted.length + after.length))
    }
}