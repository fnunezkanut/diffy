package com.github.fnunezkanut.bbcloud.git.view

/** A commit message split like git does: the [subject] is the first paragraph on one line, the [body] is the rest. */
data class CommitMessageParts(val subject: String, val body: String)

/** Splits [message] into subject (first paragraph, lines joined by single spaces, as `%s` does) and body. */
fun splitCommitMessage(message: String): CommitMessageParts {
    val lines = message.replace("\r\n", "\n").replace('\r', '\n').lines()
    val firstContent = lines.indexOfFirst { line -> line.isNotBlank() }
    if (firstContent < 0) {
        return CommitMessageParts(subject = "", body = "")
    }
    val subjectEnd = (firstContent until lines.size).firstOrNull { index -> lines[index].isBlank() } ?: lines.size
    val subject = lines.subList(firstContent, subjectEnd).joinToString(separator = " ") { line -> line.trim() }
    val body = lines.drop(subjectEnd).dropWhile { line -> line.isBlank() }.joinToString(separator = "\n").trimEnd()
    return CommitMessageParts(subject = subject, body = body)
}