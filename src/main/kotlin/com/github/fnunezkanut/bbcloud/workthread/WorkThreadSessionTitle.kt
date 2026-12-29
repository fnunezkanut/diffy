package com.github.fnunezkanut.bbcloud.workthread

import com.github.fnunezkanut.bbcloud.kiro.acp.KiroSessionSummary

/**
 * The titles of a work thread's kiro-cli sessions: `<name>.plan` for the first Plan run, then `<name>.plan (2)`,
 * `<name>.plan (3)` and so on, so each run's session can be found in kiro-cli's session list and in JetBrains Air.
 */
object WorkThreadSessionTitle {
    private const val SUFFIX = ".plan"

    /** `<name>.plan` for [number] 1, else `<name>.plan (<number>)`. */
    fun title(workThreadName: String, number: Int): String {
        val base = "$workThreadName$SUFFIX"
        return if (number <= 1) base else "$base ($number)"
    }

    /** The number of [title] when it is one of [workThreadName]'s plan titles, else null. */
    fun numberOf(title: String, workThreadName: String): Int? {
        val base = "$workThreadName$SUFFIX"
        if (title == base) {
            return 1
        }
        if (!title.startsWith("$base (") || !title.endsWith(")")) {
            return null
        }
        val number = title.removePrefix("$base (").removeSuffix(")").toIntOrNull() ?: return null
        return number.takeIf { value -> value >= 2 }
    }

    /** The title after the highest numbered plan title in [existingTitles], or the first title when there is none. */
    fun nextTitle(existingTitles: List<String>, workThreadName: String): String {
        val highest = existingTitles.mapNotNull { title -> numberOf(title = title, workThreadName = workThreadName) }.maxOrNull() ?: 0
        return title(workThreadName = workThreadName, number = highest + 1)
    }

    /** The session with the highest numbered plan title of [workThreadName], the newest on a tie; null when none. */
    fun latestPlanSession(sessions: List<KiroSessionSummary>, workThreadName: String): String? {
        return sessions
            .mapNotNull { session -> numberOf(title = session.title, workThreadName = workThreadName)?.let { number -> number to session } }
            .maxWithOrNull(compareBy<Pair<Int, KiroSessionSummary>> { (number, _) -> number }.thenBy { (_, session) -> session.updatedAt })
            ?.second
            ?.sessionId
    }
}