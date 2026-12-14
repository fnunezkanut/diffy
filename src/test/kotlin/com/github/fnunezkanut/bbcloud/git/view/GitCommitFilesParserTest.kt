package com.github.fnunezkanut.bbcloud.git.view

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class GitCommitFilesParserTest {
    private fun nul(vararg tokens: String): String {
        return tokens.joinToString(separator = "") { token -> "$token\u0000" }
    }

    @Test
    fun `parse - should map every status letter`() {
        // GIVEN
        val output = nul("A", "a.kt", "M", "b.kt", "D", "c.kt", "T", "d.kt", "X", "e.kt")

        // WHEN
        val files = GitCommitFilesParser.parse(output = output)

        // THEN
        files shouldContainExactly listOf(
            GitCommitFile(path = "a.kt", originalPath = null, status = GitCommitFileStatus.ADDED),
            GitCommitFile(path = "b.kt", originalPath = null, status = GitCommitFileStatus.MODIFIED),
            GitCommitFile(path = "c.kt", originalPath = null, status = GitCommitFileStatus.DELETED),
            GitCommitFile(path = "d.kt", originalPath = null, status = GitCommitFileStatus.TYPE_CHANGED),
            GitCommitFile(path = "e.kt", originalPath = null, status = GitCommitFileStatus.MODIFIED)
        )
    }

    @Test
    fun `parse - should read the old and new path of a rename and a copy`() {
        // GIVEN
        val output = nul("R100", "old/Name.kt", "new/Name.kt", "C75", "src.kt", "copy.kt", "M", "z.kt")

        // WHEN
        val files = GitCommitFilesParser.parse(output = output)

        // THEN
        files shouldContainExactly listOf(
            GitCommitFile(path = "new/Name.kt", originalPath = "old/Name.kt", status = GitCommitFileStatus.RENAMED),
            GitCommitFile(path = "copy.kt", originalPath = "src.kt", status = GitCommitFileStatus.COPIED),
            GitCommitFile(path = "z.kt", originalPath = null, status = GitCommitFileStatus.MODIFIED)
        )
    }

    @Test
    fun `parse - should keep spaces, unicode and newlines in paths`() {
        // GIVEN
        val output = nul("A", "my dir/Fichier é.kt", "M", "odd\nname.kt")

        // WHEN
        val files = GitCommitFilesParser.parse(output = output)

        // THEN
        files.map { file -> file.path } shouldContainExactly listOf("my dir/Fichier é.kt", "odd\nname.kt")
    }

    @Test
    fun `parse - should return nothing for empty output`() {
        // WHEN / THEN
        GitCommitFilesParser.parse(output = "").shouldBeEmpty()
    }

    @Test
    fun `parse - should skip a leading empty line`() {
        // GIVEN
        val output = "\n" + nul("M", "a.kt")

        // WHEN
        val files = GitCommitFilesParser.parse(output = output)

        // THEN
        files.map { file -> file.path } shouldBe listOf("a.kt")
    }

    @Test
    fun `parse - should skip a truncated trailing entry`() {
        // GIVEN
        val output = nul("M", "a.kt", "R100", "old.kt")

        // WHEN
        val files = GitCommitFilesParser.parse(output = output)

        // THEN
        files.map { file -> file.path } shouldBe listOf("a.kt")
    }
}