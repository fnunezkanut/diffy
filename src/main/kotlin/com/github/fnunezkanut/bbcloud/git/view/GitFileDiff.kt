package com.github.fnunezkanut.bbcloud.git.view

/** The kind of one line of a [GitDiffHunk]. */
enum class GitDiffLineKind {
    CONTEXT,
    ADDED,
    REMOVED
}

/**
 * One line of a diff hunk. [raw] is the line content without the leading marker and without the line feed, decoded as
 * ISO-8859-1 so every byte maps to one char and back; it may end with `\r`. [text] is the UTF-8 display form (malformed
 * bytes are replaced) without the trailing `\r`. [noNewlineAtEnd] is true when git printed
 * `\ No newline at end of file` after the line; for a context line it applies to both sides.
 */
data class GitDiffLine(val kind: GitDiffLineKind, val raw: String, val text: String, val noNewlineAtEnd: Boolean = false)

/**
 * One `@@ -oldStart,oldCount +newStart,newCount @@` block. Counts are zero for a pure insertion or deletion.
 * [reversed] swaps the two sides, which turns the hunk into its undo operation.
 */
data class GitDiffHunk(val oldStart: Int, val oldCount: Int, val newStart: Int, val newCount: Int, val heading: String, val lines: List<GitDiffLine>) {
    fun reversed(): GitDiffHunk {
        val reversedLines = lines.map { line ->
            val kind = when (line.kind) {
                GitDiffLineKind.CONTEXT -> GitDiffLineKind.CONTEXT
                GitDiffLineKind.ADDED -> GitDiffLineKind.REMOVED
                GitDiffLineKind.REMOVED -> GitDiffLineKind.ADDED
            }
            line.copy(kind = kind)
        }
        return GitDiffHunk(
            oldStart = newStart,
            oldCount = newCount,
            newStart = oldStart,
            newCount = oldCount,
            heading = heading,
            lines = reversedLines
        )
    }

    /** The context and removed lines: the content the old side has inside this hunk. */
    fun oldSideLines(): List<GitDiffLine> {
        return lines.filter { line -> line.kind != GitDiffLineKind.ADDED }
    }

    /** The context and added lines: the content the new side has inside this hunk. */
    fun newSideLines(): List<GitDiffLine> {
        return lines.filter { line -> line.kind != GitDiffLineKind.REMOVED }
    }
}

/**
 * One file's diff on one side (index against working tree, or HEAD against index). Blob ids are full 40/64 hex ids
 * when git prints them. [tooLarge] means the output was not parsed because it exceeded the read limit.
 */
data class GitFileDiff(
    val oldBlobId: String? = null,
    val newBlobId: String? = null,
    val oldMode: String? = null,
    val newMode: String? = null,
    val isNewFile: Boolean = false,
    val isDeletedFile: Boolean = false,
    val isBinary: Boolean = false,
    val renamedFrom: String? = null,
    val tooLarge: Boolean = false,
    val hunks: List<GitDiffHunk> = emptyList()
) {
    companion object {
        /** No changes on the side the diff describes. */
        val EMPTY = GitFileDiff()
    }
}

/** The outcome of a hunk write. [Changed] means the hunk or index entry no longer matches; nothing was written. */
sealed interface HunkWriteOutcome {
    data object Applied : HunkWriteOutcome

    data object Changed : HunkWriteOutcome
}