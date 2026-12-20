package com.github.fnunezkanut.bbcloud.git.view

/**
 * Parses the stdout of one single-file `git diff` (with `--full-index --unified=3`) into a [GitFileDiff]. The input is
 * decoded as ISO-8859-1 so the parser can also handle binary-ish and non-UTF-8 content byte exactly. More than one
 * `diff --git` entry, or a malformed hunk, is a [GitViewResult.Failure].
 */
object GitUnifiedDiffParser {
    private val HEX_BLOB_ID = Regex("^[0-9a-fA-F]{40}([0-9a-fA-F]{24})?$")
    private val HUNK_HEADER = Regex("^@@ -(\\d+)(?:,(\\d+))? \\+(\\d+)(?:,(\\d+))? @@ ?(.*)$")
    private const val NO_NEWLINE_MARKER = "\\"

    fun parse(output: String): GitViewResult<GitFileDiff> {
        if (output.isEmpty()) {
            return GitViewResult.Success(value = GitFileDiff.EMPTY)
        }
        val lines = output.split('\n')
        var oldBlobId: String? = null
        var newBlobId: String? = null
        var oldMode: String? = null
        var newMode: String? = null
        var isNewFile = false
        var isDeletedFile = false
        var isBinary = false
        var renamedFrom: String? = null
        var entries = 0
        val hunks = mutableListOf<GitDiffHunk>()
        var index = 0
        while (index < lines.size) {
            val line = lines[index]
            when {
                line.startsWith("diff --git ") -> {
                    entries++
                    if (entries > 1) {
                        return failure("the diff has more than one file")
                    }
                }
                line.startsWith("old mode ") -> {
                    oldMode = line.removePrefix("old mode ").trim()
                }
                line.startsWith("new mode ") -> {
                    newMode = line.removePrefix("new mode ").trim()
                }
                line.startsWith("new file mode ") -> {
                    isNewFile = true
                    newMode = line.removePrefix("new file mode ").trim()
                }
                line.startsWith("deleted file mode ") -> {
                    isDeletedFile = true
                    oldMode = line.removePrefix("deleted file mode ").trim()
                }
                line.startsWith("rename from ") -> {
                    renamedFrom = line.removePrefix("rename from ")
                }
                line.startsWith("rename to ") || line.startsWith("copy from ") || line.startsWith("copy to ") -> {
                }
                line.startsWith("index ") -> {
                    val parsed = parseIndexLine(line = line)
                    oldBlobId = parsed.first
                    newBlobId = parsed.second
                    if (parsed.third != null && oldMode == null && newMode == null) {
                        oldMode = parsed.third
                        newMode = parsed.third
                    }
                }
                line.startsWith("Binary files ") || line == "GIT binary patch" -> {
                    isBinary = true
                }
                line.startsWith("--- ") || line.startsWith("+++ ") -> {
                }
                line.startsWith("@@") -> {
                    val header = HUNK_HEADER.find(line) ?: return failure("invalid hunk header")
                    val hunk = readHunk(lines = lines, startIndex = index, header = header)
                    if (hunk.first == null) {
                        return failure(hunk.second)
                    }
                    hunks += hunk.first!!
                    index = hunk.third
                    continue
                }
                else -> {
                }
            }
            index++
        }
        if (entries == 0) {
            return failure("the diff has no file header")
        }
        return GitViewResult.Success(
            value = GitFileDiff(
                oldBlobId = oldBlobId,
                newBlobId = newBlobId,
                oldMode = oldMode,
                newMode = newMode,
                isNewFile = isNewFile,
                isDeletedFile = isDeletedFile,
                isBinary = isBinary,
                renamedFrom = renamedFrom,
                hunks = hunks
            )
        )
    }

    /** A synthetic all-added diff for an untracked file whose [content] is ISO-8859-1 decoded. */
    fun untrackedFileDiff(content: String): GitFileDiff {
        if (content.isEmpty()) {
            return GitFileDiff(newMode = REGULAR_MODE, isNewFile = true)
        }
        val endsWithNewline = content.endsWith('\n')
        val body = if (endsWithNewline) content.dropLast(1) else content
        val rawLines = body.split('\n')
        val lines = rawLines.mapIndexed { lineIndex, raw ->
            GitDiffLine(
                kind = GitDiffLineKind.ADDED,
                raw = raw,
                text = displayText(raw = raw),
                noNewlineAtEnd = !endsWithNewline && lineIndex == rawLines.lastIndex
            )
        }
        val hunk = GitDiffHunk(
            oldStart = 0,
            oldCount = 0,
            newStart = 1,
            newCount = lines.size,
            heading = "",
            lines = lines
        )
        return GitFileDiff(newMode = REGULAR_MODE, isNewFile = true, hunks = listOf(hunk))
    }

    /** Returns the blob ids and optional mode of one `index <old>..<new> [<mode>]` line. All-zero ids become null. */
    private fun parseIndexLine(line: String): Triple<String?, String?, String?> {
        val parts = line.removePrefix("index ").split(' ')
        val ids = parts.firstOrNull().orEmpty().split("..")
        if (ids.size != 2) {
            return Triple(null, null, null)
        }
        val old = ids[0].takeIf { id -> HEX_BLOB_ID.matches(id) && id.any { char -> char != '0' } }
        val new = ids[1].takeIf { id -> HEX_BLOB_ID.matches(id) && id.any { char -> char != '0' } }
        val mode = parts.getOrNull(1)?.takeIf { value -> value.isNotEmpty() }
        return Triple(old, new, mode)
    }

    /**
     * Reads one hunk body after the header match at [startIndex]. Returns the hunk, an error message and the index of
     * the first line after the hunk. The third value is only meaningful when the hunk is non-null.
     */
    private fun readHunk(lines: List<String>, startIndex: Int, header: MatchResult): Triple<GitDiffHunk?, String, Int> {
        val oldStart = header.groupValues[1].toIntOrNull() ?: return Triple(null, "invalid hunk header", startIndex)
        val oldCount = header.groupValues[2].ifEmpty { "1" }.toIntOrNull() ?: return Triple(null, "invalid hunk header", startIndex)
        val newStart = header.groupValues[3].toIntOrNull() ?: return Triple(null, "invalid hunk header", startIndex)
        val newCount = header.groupValues[4].ifEmpty { "1" }.toIntOrNull() ?: return Triple(null, "invalid hunk header", startIndex)
        val heading = header.groupValues[5]
        val body = mutableListOf<GitDiffLine>()
        var remainingOld = oldCount
        var remainingNew = newCount
        var index = startIndex + 1
        while (remainingOld > 0 || remainingNew > 0) {
            if (index >= lines.size) {
                return Triple(null, "hunk ends before its counts are filled", index)
            }
            val line = lines[index]
            val marker = line.firstOrNull()
            when {
                marker == NO_NEWLINE_MARKER.firstOrNull() -> {
                    val marked = markPreviousLine(body = body)
                    if (marked == null) {
                        return Triple(null, "newline marker without a line", index)
                    }
                    body[body.lastIndex] = marked
                }
                marker == '-' -> {
                    if (remainingOld == 0) {
                        return Triple(null, "hunk has too many removed lines", index)
                    }
                    body += diffLine(kind = GitDiffLineKind.REMOVED, raw = line.drop(1))
                    remainingOld--
                }
                marker == '+' -> {
                    if (remainingNew == 0) {
                        return Triple(null, "hunk has too many added lines", index)
                    }
                    body += diffLine(kind = GitDiffLineKind.ADDED, raw = line.drop(1))
                    remainingNew--
                }
                marker == ' ' || marker == null -> {
                    if (remainingOld == 0 || remainingNew == 0) {
                        return Triple(null, "hunk has too many context lines", index)
                    }
                    val raw = if (marker == null) "" else line.drop(1)
                    body += diffLine(kind = GitDiffLineKind.CONTEXT, raw = raw)
                    remainingOld--
                    remainingNew--
                }
                else -> {
                    return Triple(null, "unexpected line in hunk", index)
                }
            }
            index++
        }
        while (index < lines.size && lines[index].startsWith(NO_NEWLINE_MARKER)) {
            val marked = markPreviousLine(body = body)
            if (marked == null) {
                return Triple(null, "newline marker without a line", index)
            }
            body[body.lastIndex] = marked
            index++
        }
        val hunk = GitDiffHunk(
            oldStart = oldStart,
            oldCount = oldCount,
            newStart = newStart,
            newCount = newCount,
            heading = heading,
            lines = body
        )
        return Triple(hunk, "", index)
    }

    private fun markPreviousLine(body: List<GitDiffLine>): GitDiffLine? {
        return body.lastOrNull()?.copy(noNewlineAtEnd = true)
    }

    private fun diffLine(kind: GitDiffLineKind, raw: String): GitDiffLine {
        return GitDiffLine(kind = kind, raw = raw, text = displayText(raw = raw))
    }

    private fun displayText(raw: String): String {
        val decoded = String(raw.toByteArray(Charsets.ISO_8859_1), Charsets.UTF_8)
        return decoded.removeSuffix("\r")
    }

    private fun failure(message: String): GitViewResult.Failure {
        return GitViewResult.Failure(message = message)
    }

    private const val REGULAR_MODE = "100644"
}