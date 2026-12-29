package com.github.fnunezkanut.bbcloud.kiro

import com.github.fnunezkanut.bbcloud.git.PullRequestBranchChanges
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class KiroPullRequestDescriptionPromptTest {
    private fun changes(diff: String = "+added", truncated: Boolean = false): PullRequestBranchChanges {
        return PullRequestBranchChanges(commits = "Add thing\n", files = "M\ta.kt\n", diff = diff, diffTruncated = truncated)
    }

    @Test
    fun `build - fills every placeholder`() {
        // GIVEN
        val changes = changes()

        // WHEN
        val prompt = KiroPullRequestDescriptionPrompt.build(
            title = "My title",
            sourceBranch = "feature",
            destinationBranch = "main",
            changes = changes
        )

        // THEN
        assertSoftly {
            prompt shouldContain "Title: My title"
            prompt shouldContain "Source branch: feature"
            prompt shouldContain "Destination branch: main"
            prompt shouldContain "Add thing"
            prompt shouldContain "M\ta.kt"
            prompt shouldContain "+added"
            prompt shouldNotContain "{{"
        }
    }

    @Test
    fun `build - fills the diff last so placeholder-like diff text stays`() {
        // GIVEN
        val changes = changes(diff = "+{{TITLE}} {{COMMITS}}")

        // WHEN
        val prompt = KiroPullRequestDescriptionPrompt.build(
            title = "T",
            sourceBranch = "a",
            destinationBranch = "b",
            changes = changes
        )

        // THEN
        prompt shouldContain "+{{TITLE}} {{COMMITS}}"
    }

    @Test
    fun `build - notes a cut diff and fills a blank title`() {
        // GIVEN
        val changes = changes(truncated = true)

        // WHEN
        val prompt = KiroPullRequestDescriptionPrompt.build(
            title = "  ",
            sourceBranch = "a",
            destinationBranch = "b",
            changes = changes
        )

        // THEN
        assertSoftly {
            prompt shouldContain "cut to its first part"
            prompt shouldContain "Title: (not written yet)"
        }
    }
}