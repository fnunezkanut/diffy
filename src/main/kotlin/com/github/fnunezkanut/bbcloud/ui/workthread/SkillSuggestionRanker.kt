package com.github.fnunezkanut.bbcloud.ui.workthread

import com.github.fnunezkanut.bbcloud.kiro.KiroSkill

/** Orders the Kiro skills for a `/` query and finds the parts of a row's text that match it. */
internal object SkillSuggestionRanker {
    /**
     * [skills] that match [query], ignoring case: the names that start with it, then the names that contain it, then
     * the skills whose description contains it. An empty query keeps every skill in catalog order.
     */
    fun rank(skills: List<KiroSkill>, query: String): List<KiroSkill> {
        if (query.isEmpty()) {
            return skills
        }
        val prefix = skills.filter { skill -> skill.name.startsWith(query, ignoreCase = true) }
        val inName = skills.filter { skill -> skill !in prefix && skill.name.contains(query, ignoreCase = true) }
        val inDescription = skills.filter { skill ->
            !skill.name.contains(query, ignoreCase = true) && skill.description.contains(query, ignoreCase = true)
        }
        return prefix + inName + inDescription
    }

    /** The non-overlapping ranges of [text] that match [query], ignoring case; empty for an empty query. */
    fun matchRanges(text: String, query: String): List<IntRange> {
        if (query.isEmpty()) {
            return emptyList()
        }
        val ranges = mutableListOf<IntRange>()
        var from = 0
        while (from <= text.length - query.length) {
            val found = text.indexOf(query, startIndex = from, ignoreCase = true)
            if (found < 0) {
                break
            }
            ranges += found until found + query.length
            from = found + query.length
        }
        return ranges
    }
}