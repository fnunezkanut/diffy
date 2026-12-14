package com.github.fnunezkanut.bbcloud.git.view

import com.intellij.openapi.diagnostic.logger

/**
 * Parses `git show --format= --name-status -z` output into [GitCommitFile]s. The output is NUL separated: a status
 * token followed by one path, or by two paths (old, then new) for renames and copies. Reading tokens instead of lines
 * keeps paths with spaces, quotes, unicode and newlines intact.
 */
object GitCommitFilesParser {
    private val LOG = logger<GitCommitFilesParser>()

    private const val SEPARATOR = '\u0000'

    fun parse(output: String): List<GitCommitFile> {
        val tokens = output.split(SEPARATOR).dropWhile { token -> token.isBlank() }
        val files = ArrayList<GitCommitFile>()
        var index = 0
        while (index < tokens.size) {
            val statusToken = tokens[index].trimStart('\n', '\r')
            if (statusToken.isEmpty()) {
                index++
                continue
            }
            val status = statusOf(letter = statusToken.first())
            val pathCount = if (status == GitCommitFileStatus.RENAMED || status == GitCommitFileStatus.COPIED) 2 else 1
            if (index + pathCount > tokens.lastIndex || tokens.subList(index + 1, index + 1 + pathCount).any { path -> path.isEmpty() }) {
                LOG.debug("Skipping a truncated name-status entry")
                break
            }
            files += if (pathCount == 2) {
                GitCommitFile(path = tokens[index + 2], originalPath = tokens[index + 1], status = status)
            } else {
                GitCommitFile(path = tokens[index + 1], originalPath = null, status = status)
            }
            index += 1 + pathCount
        }
        return files
    }

    private fun statusOf(letter: Char): GitCommitFileStatus {
        return when (letter) {
            'A' -> GitCommitFileStatus.ADDED
            'D' -> GitCommitFileStatus.DELETED
            'R' -> GitCommitFileStatus.RENAMED
            'C' -> GitCommitFileStatus.COPIED
            'T' -> GitCommitFileStatus.TYPE_CHANGED
            else -> GitCommitFileStatus.MODIFIED
        }
    }
}