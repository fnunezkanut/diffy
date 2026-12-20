package com.github.fnunezkanut.bbcloud.git.view

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class GitContainingRefParserTest {
    @Test
    fun `parse - should read branches tags and peeled annotated tags`() {
        // GIVEN
        val output = listOf(
            "refs/heads/main${FIELD}commit${FIELD}aaaa$FIELD",
            "refs/remotes/origin/main${FIELD}commit${FIELD}aaaa$FIELD",
            "refs/tags/v1${FIELD}commit${FIELD}bbbb$FIELD",
            "refs/tags/v2${FIELD}tag${FIELD}cccc${FIELD}bbbb"
        ).joinToString(separator = "\n")

        // WHEN
        val refs = GitContainingRefParser.parse(output = output)

        // THEN
        refs shouldContainExactly listOf(
            GitContainingRef(fullName = "refs/heads/main", targetHash = "aaaa", annotatedTag = false),
            GitContainingRef(fullName = "refs/remotes/origin/main", targetHash = "aaaa", annotatedTag = false),
            GitContainingRef(fullName = "refs/tags/v1", targetHash = "bbbb", annotatedTag = false),
            GitContainingRef(fullName = "refs/tags/v2", targetHash = "bbbb", annotatedTag = true)
        )
    }

    @Test
    fun `parse - should skip blank lines and malformed rows`() {
        // GIVEN
        val output = "\nrefs/heads/main${FIELD}commit\n"

        // WHEN
        val refs = GitContainingRefParser.parse(output = output)

        // THEN
        refs.size shouldBe 0
    }

    private companion object {
        val FIELD = GitViewRecordSeparators.FIELD
    }
}