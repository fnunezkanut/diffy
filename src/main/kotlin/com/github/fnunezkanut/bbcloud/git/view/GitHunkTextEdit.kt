package com.github.fnunezkanut.bbcloud.git.view

/**
 * The text edit that removes the new side of a hunk from a working tree file and puts back its old side.
 * [startOffset] is inclusive and [endOffset] exclusive, in the document's `\n`-separated text.
 */
data class GitHunkTextEdit(val startOffset: Int, val endOffset: Int, val replacement: String)

/**
 * Works out how to discard one hunk from an IntelliJ document [text]. [decode] turns a [GitDiffLine.raw] (ISO-8859-1)
 * into the document's charset; a trailing `\r` and the BOM of line 1 are ignored for both decoding and comparison.
 * Returns null when the document no longer contains the hunk's new side.
 */
fun hunkDiscardEdit(text: CharSequence, hunk: GitDiffHunk, decode: (String) -> String): GitHunkTextEdit? {
    val lineStarts = lineStarts(text = text)
    val firstLineIndex = if (hunk.newCount == 0) hunk.newStart else hunk.newStart - 1
    if (firstLineIndex < 0 || firstLineIndex > lineStarts.size - 1) {
        return null
    }
    val newSide = hunk.newSideLines()
    for ((offset, line) in newSide.withIndex()) {
        val lineIndex = firstLineIndex + offset
        if (lineIndex >= lineStarts.size) {
            return null
        }
        val actual = lineText(text = text, lineStarts = lineStarts, lineIndex = lineIndex)
        val expected = normalize(decoded = decode(line.raw), stripBom = lineIndex == 0)
        if (normalize(decoded = actual, stripBom = lineIndex == 0) != expected) {
            return null
        }
    }
    val startOffset = lineStarts[firstLineIndex]
    val endOffset = if (newSide.isEmpty()) {
        startOffset
    } else {
        val lastLineIndex = firstLineIndex + newSide.size - 1
        lineEndOffset(text = text, lineStarts = lineStarts, lineIndex = lastLineIndex)
    }
    val replacement = buildString {
        for (line in hunk.oldSideLines()) {
            append(normalize(decoded = decode(line.raw), stripBom = false))
            if (!line.noNewlineAtEnd) {
                append('\n')
            }
        }
    }
    return GitHunkTextEdit(startOffset = startOffset, endOffset = endOffset, replacement = replacement)
}

/** The offset of every line start: 0, then one past each `\n`. */
private fun lineStarts(text: CharSequence): List<Int> {
    val starts = mutableListOf(0)
    for (index in 0 until text.length) {
        if (text[index] == '\n') {
            starts += index + 1
        }
    }
    return starts
}

/** The content of [lineIndex] without its trailing `\n`. */
private fun lineText(text: CharSequence, lineStarts: List<Int>, lineIndex: Int): String {
    val start = lineStarts[lineIndex]
    val end = if (lineIndex + 1 < lineStarts.size) lineStarts[lineIndex + 1] - 1 else text.length
    return text.subSequence(start, end).toString()
}

/** The offset just past [lineIndex], including its `\n` when it has one. */
private fun lineEndOffset(text: CharSequence, lineStarts: List<Int>, lineIndex: Int): Int {
    return if (lineIndex + 1 < lineStarts.size) lineStarts[lineIndex + 1] else text.length
}

private fun normalize(decoded: String, stripBom: Boolean): String {
    val withoutCarriageReturn = decoded.removeSuffix("\r")
    return if (stripBom) withoutCarriageReturn.removePrefix("\uFEFF") else withoutCarriageReturn
}