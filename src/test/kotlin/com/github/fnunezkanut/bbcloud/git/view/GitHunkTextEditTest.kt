package com.github.fnunezkanut.bbcloud.git.view

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class GitHunkTextEditTest {
    private val utf8Decode: (String) -> String = { raw -> String(raw.toByteArray(Charsets.ISO_8859_1), Charsets.UTF_8) }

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

    @Test
    fun `hunk in the middle - should replace the new lines with the old lines`() {
        // GIVEN
        val text = "one\nTWO\nthree\n"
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
        val edit = hunkDiscardEdit(text = text, hunk = hunk, decode = utf8Decode)

        // THEN
        assertSoftly {
            edit?.startOffset shouldBe 0
            edit?.endOffset shouldBe 14
            edit?.replacement shouldBe "one\ntwo\nthree\n"
            text.replaceRange(edit!!.startOffset, edit.endOffset, edit.replacement) shouldBe "one\ntwo\nthree\n"
        }
    }

    @Test
    fun `pure insertion hunk - should remove the added lines`() {
        // GIVEN
        val text = "one\nextra\ntwo\n"
        val hunk = hunk(
            oldStart = 1,
            newStart = 2,
            lines = listOf(line(GitDiffLineKind.ADDED, "extra"))
        )

        // WHEN
        val edit = hunkDiscardEdit(text = text, hunk = hunk, decode = utf8Decode)

        // THEN
        assertSoftly {
            edit?.replacement shouldBe ""
            text.replaceRange(edit!!.startOffset, edit.endOffset, edit.replacement) shouldBe "one\ntwo\n"
        }
    }

    @Test
    fun `pure deletion hunk - should put the deleted lines back`() {
        // GIVEN
        val text = "one\nthree\n"
        val hunk = hunk(
            oldStart = 1,
            newStart = 1,
            lines = listOf(line(GitDiffLineKind.REMOVED, "two"))
        )

        // WHEN
        val edit = hunkDiscardEdit(text = text, hunk = hunk, decode = utf8Decode)

        // THEN
        text.replaceRange(edit!!.startOffset, edit.endOffset, edit.replacement) shouldBe "one\ntwo\nthree\n"
    }

    @Test
    fun `final newline changes - should keep the end of the file exact`() {
        // GIVEN
        val hunk = hunk(
            oldStart = 2,
            newStart = 2,
            lines = listOf(
                line(GitDiffLineKind.REMOVED, "b", noNewlineAtEnd = true),
                line(GitDiffLineKind.ADDED, "b")
            )
        )

        // WHEN
        val edit = hunkDiscardEdit(text = "a\nb\n", hunk = hunk, decode = utf8Decode)

        // THEN
        val text = "a\nb\n"
        text.replaceRange(edit!!.startOffset, edit.endOffset, edit.replacement) shouldBe "a\nb"
    }

    @Test
    fun `CRLF raw lines - should compare with a normalized document`() {
        // GIVEN
        val hunk = hunk(
            oldStart = 1,
            newStart = 1,
            lines = listOf(
                line(GitDiffLineKind.REMOVED, "old\r"),
                line(GitDiffLineKind.ADDED, "new\r")
            )
        )

        // WHEN
        val edit = hunkDiscardEdit(text = "new\n", hunk = hunk, decode = utf8Decode)

        // THEN
        val text = "new\n"
        text.replaceRange(edit!!.startOffset, edit.endOffset, edit.replacement) shouldBe "old\n"
    }

    @Test
    fun `BOM on the first line - should be ignored`() {
        // GIVEN
        val hunk = hunk(
            oldStart = 1,
            newStart = 1,
            lines = listOf(
                line(GitDiffLineKind.REMOVED, "old"),
                line(GitDiffLineKind.ADDED, "new")
            )
        )

        // WHEN
        val edit = hunkDiscardEdit(text = "\uFEFFnew\n", hunk = hunk, decode = utf8Decode)

        // THEN
        edit?.startOffset shouldBe 0
        edit?.endOffset shouldBe 5
    }

    @Test
    fun `different charset - should use the decode function`() {
        // GIVEN
        val windows1252 = java.nio.charset.Charset.forName("windows-1252")
        val decode: (String) -> String = { raw -> String(raw.toByteArray(Charsets.ISO_8859_1), windows1252) }
        val raw = String("é".toByteArray(windows1252), Charsets.ISO_8859_1)
        val hunk = hunk(
            oldStart = 1,
            newStart = 1,
            lines = listOf(
                line(GitDiffLineKind.REMOVED, "x"),
                line(GitDiffLineKind.ADDED, raw)
            )
        )

        // WHEN
        val edit = hunkDiscardEdit(text = "é\n", hunk = hunk, decode = decode)

        // THEN
        val text = "é\n"
        text.replaceRange(edit!!.startOffset, edit.endOffset, edit.replacement) shouldBe "x\n"
    }

    @Test
    fun `stale hunk - should return null`() {
        // GIVEN
        val hunk = hunk(
            oldStart = 1,
            newStart = 1,
            lines = listOf(
                line(GitDiffLineKind.REMOVED, "old"),
                line(GitDiffLineKind.ADDED, "new")
            )
        )

        // WHEN
        val edit = hunkDiscardEdit(text = "something else\n", hunk = hunk, decode = utf8Decode)

        // THEN
        edit shouldBe null
    }

    @Test
    fun `hunk after the end - should return null`() {
        // GIVEN
        val hunk = hunk(
            oldStart = 1,
            newStart = 20,
            lines = listOf(
                line(GitDiffLineKind.REMOVED, "old"),
                line(GitDiffLineKind.ADDED, "new")
            )
        )

        // WHEN
        val edit = hunkDiscardEdit(text = "new\n", hunk = hunk, decode = utf8Decode)

        // THEN
        edit shouldBe null
    }
}