package com.github.fnunezkanut.bbcloud.git.view

/**
 * Applies one hunk to the ISO-8859-1 decoded bytes of its old side. The old side must match exactly, including line
 * feeds, so a stale hunk returns null instead of corrupting the blob. [revert] applies the hunk backwards, turning the
 * new side back into the old one.
 */
object GitHunkPatcher {
    fun apply(content: String, hunk: GitDiffHunk): String? {
        val contentLines = splitLines(content = content)
        val regionStart = if (hunk.oldCount == 0) hunk.oldStart else hunk.oldStart - 1
        val regionEnd = regionStart + hunk.oldCount
        if (regionStart < 0 || regionEnd > contentLines.size) {
            return null
        }
        val expected = sideText(lines = hunk.oldSideLines())
        val actual = contentLines.subList(regionStart, regionEnd).joinToString(separator = "")
        if (actual != expected) {
            return null
        }
        val replacement = sideText(lines = hunk.newSideLines())
        val result = StringBuilder()
        result.append(contentLines.subList(0, regionStart).joinToString(separator = ""))
        result.append(replacement)
        result.append(contentLines.subList(regionEnd, contentLines.size).joinToString(separator = ""))
        return result.toString()
    }

    fun revert(content: String, hunk: GitDiffHunk): String? {
        return apply(content = content, hunk = hunk.reversed())
    }

    /** Lines keep their trailing `\n`; only a final line without a line feed has none. */
    private fun splitLines(content: String): List<String> {
        if (content.isEmpty()) {
            return emptyList()
        }
        val lines = mutableListOf<String>()
        var start = 0
        while (true) {
            val lineFeed = content.indexOf('\n', start)
            if (lineFeed < 0) {
                lines += content.substring(start)
                return lines
            }
            lines += content.substring(start, lineFeed + 1)
            start = lineFeed + 1
            if (start == content.length) {
                return lines
            }
        }
    }

    private fun sideText(lines: List<GitDiffLine>): String {
        val text = StringBuilder()
        for (line in lines) {
            text.append(line.raw)
            if (!line.noNewlineAtEnd) {
                text.append('\n')
            }
        }
        return text.toString()
    }
}