package com.github.fnunezkanut.bbcloud.git.view

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class GitHunkPatcherTest {
    private fun line(kind: GitDiffLineKind, raw: String, noNewlineAtEnd: Boolean = false): GitDiffLine {
        return GitDiffLine(kind = kind, raw = raw, text = raw, noNewlineAtEnd = noNewlineAtEnd)
    }

    /** Builds a hunk from lines in their real order; the counts are derived from the line kinds. */
    private fun hunk(oldStart: Int, newStart: Int, lines: List<GitDiffLine>): GitDiffHunk {
        return GitDiffHunk(
            oldStart = oldStart,
            oldCount = lines.count { it.kind != GitDiffLineKind.ADDED },
            newStart = newStart,
            newCount = lines.count { it.kind != GitDiffLineKind.REMOVED },
            heading = "",
            lines = lines
        )
    }

    private val content = "one\ntwo\nthree\nfour\nfive\nsix\n"

    @Test
    fun `hunk at the start - should replace only its region`() {
        // GIVEN
        val hunk = hunk(
            oldStart = 1,
            newStart = 1,
            lines = listOf(
                line(GitDiffLineKind.CONTEXT, "one"),
                line(GitDiffLineKind.REMOVED, "two"),
                line(GitDiffLineKind.ADDED, "TWO"),
                line(GitDiffLineKind.CONTEXT, "three")
            )
        )

        // WHEN
        val result = GitHunkPatcher.apply(content = content, hunk = hunk)

        // THEN
        result shouldBe "one\nTWO\nthree\nfour\nfive\nsix\n"
    }

    @Test
    fun `hunk in the middle - should shift nothing else`() {
        // GIVEN
        val hunk = hunk(
            oldStart = 4,
            newStart = 4,
            lines = listOf(
                line(GitDiffLineKind.REMOVED, "four"),
                line(GitDiffLineKind.ADDED, "FOUR"),
                line(GitDiffLineKind.ADDED, "four and a half")
            )
        )

        // WHEN
        val result = GitHunkPatcher.apply(content = content, hunk = hunk)

        // THEN
        result shouldBe "one\ntwo\nthree\nFOUR\nfour and a half\nfive\nsix\n"
    }

    @Test
    fun `pure insertion - should use the line after oldStart`() {
        // GIVEN
        val hunk = hunk(
            oldStart = 3,
            newStart = 4,
            lines = listOf(line(GitDiffLineKind.ADDED, "three and a half"))
        )

        // WHEN
        val result = GitHunkPatcher.apply(content = content, hunk = hunk)

        // THEN
        result shouldBe "one\ntwo\nthree\nthree and a half\nfour\nfive\nsix\n"
    }

    @Test
    fun `pure deletion - should remove its lines`() {
        // GIVEN
        val hunk = hunk(
            oldStart = 2,
            newStart = 1,
            lines = listOf(
                line(GitDiffLineKind.REMOVED, "two"),
                line(GitDiffLineKind.REMOVED, "three")
            )
        )

        // WHEN
        val result = GitHunkPatcher.apply(content = content, hunk = hunk)

        // THEN
        result shouldBe "one\nfour\nfive\nsix\n"
    }

    @Test
    fun `missing final newline - should add and remove it exactly`() {
        // GIVEN
        val withoutNewline = "a\nb"
        val adding = hunk(
            oldStart = 2,
            newStart = 2,
            lines = listOf(
                line(GitDiffLineKind.REMOVED, "b", noNewlineAtEnd = true),
                line(GitDiffLineKind.ADDED, "b")
            )
        )
        val removing = hunk(
            oldStart = 2,
            newStart = 2,
            lines = listOf(
                line(GitDiffLineKind.REMOVED, "b"),
                line(GitDiffLineKind.ADDED, "b", noNewlineAtEnd = true)
            )
        )

        // WHEN
        val added = GitHunkPatcher.apply(content = withoutNewline, hunk = adding)
        val removed = GitHunkPatcher.apply(content = "a\nb\n", hunk = removing)

        // THEN
        added shouldBe "a\nb\n"
        removed shouldBe "a\nb"
    }

    @Test
    fun `CRLF content - should keep its line endings`() {
        // GIVEN
        val crlf = "a\r\nb\r\nc\r\n"
        val hunk = hunk(
            oldStart = 1,
            newStart = 1,
            lines = listOf(
                line(GitDiffLineKind.CONTEXT, "a\r"),
                line(GitDiffLineKind.REMOVED, "b\r"),
                line(GitDiffLineKind.ADDED, "B\r"),
                line(GitDiffLineKind.CONTEXT, "c\r")
            )
        )

        // WHEN
        val result = GitHunkPatcher.apply(content = crlf, hunk = hunk)

        // THEN
        result shouldBe "a\r\nB\r\nc\r\n"
    }

    @Test
    fun `non ASCII bytes - should round trip unchanged`() {
        // GIVEN
        val eAcute = String(byteArrayOf(0xC3.toByte(), 0xA9.toByte()), Charsets.ISO_8859_1)
        val original = "$eAcute\n" + String(byteArrayOf(0xFF.toByte(), '\n'.code.toByte()), Charsets.ISO_8859_1)
        val hunk = hunk(
            oldStart = 1,
            newStart = 1,
            lines = listOf(
                line(GitDiffLineKind.REMOVED, eAcute),
                line(GitDiffLineKind.ADDED, "e")
            )
        )

        // WHEN
        val result = GitHunkPatcher.apply(content = original, hunk = hunk)

        // THEN
        result shouldBe "e\n" + String(byteArrayOf(0xFF.toByte(), '\n'.code.toByte()), Charsets.ISO_8859_1)
    }

    @Test
    fun `stale hunk - should return null`() {
        // GIVEN
        val hunk = hunk(
            oldStart = 1,
            newStart = 1,
            lines = listOf(
                line(GitDiffLineKind.REMOVED, "not the file"),
                line(GitDiffLineKind.ADDED, "x")
            )
        )

        // WHEN
        val result = GitHunkPatcher.apply(content = content, hunk = hunk)

        // THEN
        result shouldBe null
    }

    @Test
    fun `hunk outside the content - should return null`() {
        // GIVEN
        val hunk = hunk(
            oldStart = 100,
            newStart = 100,
            lines = listOf(
                line(GitDiffLineKind.REMOVED, "x"),
                line(GitDiffLineKind.ADDED, "y")
            )
        )

        // WHEN
        val result = GitHunkPatcher.apply(content = content, hunk = hunk)

        // THEN
        result shouldBe null
    }

    @Test
    fun `revert - should undo the apply`() {
        // GIVEN
        val hunk = hunk(
            oldStart = 5,
            newStart = 5,
            lines = listOf(
                line(GitDiffLineKind.CONTEXT, "five"),
                line(GitDiffLineKind.REMOVED, "six"),
                line(GitDiffLineKind.ADDED, "SIX")
            )
        )

        // WHEN
        val applied = GitHunkPatcher.apply(content = content, hunk = hunk)
        val reverted = GitHunkPatcher.revert(content = applied!!, hunk = hunk)

        // THEN
        reverted shouldBe content
    }
}