package com.github.fnunezkanut.bbcloud.git.view

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class GitStatusPorcelainV2ParserTest {
    private fun nul(vararg tokens: String): String {
        return tokens.joinToString(separator = "\u0000", postfix = "\u0000")
    }

    @Test
    fun `parse - should read the branch headers`() {
        // GIVEN
        val output = nul(
            "# branch.oid 33989afe527322455d36b63ecd4007e18ba452cd",
            "# branch.head 1.19.0",
            "# branch.upstream origin/1.19.0",
            "# branch.ab +3 -1"
        )

        // WHEN
        val snapshot = GitStatusPorcelainV2Parser.parse(output = output)

        // THEN
        assertSoftly(snapshot.branch) {
            head shouldBe "1.19.0"
            headHash shouldBe "33989afe527322455d36b63ecd4007e18ba452cd"
            isDetached shouldBe false
            isInitial shouldBe false
            upstream shouldBe "origin/1.19.0"
            ahead shouldBe 3
            behind shouldBe 1
        }
        snapshot.entries.shouldBeEmpty()
    }

    @Test
    fun `parse - should read an initial repository and a detached head`() {
        // GIVEN
        val initial = nul("# branch.oid (initial)", "# branch.head main")
        val detached = nul("# branch.oid abc", "# branch.head (detached)")

        // WHEN
        val initialBranch = GitStatusPorcelainV2Parser.parse(output = initial).branch
        val detachedBranch = GitStatusPorcelainV2Parser.parse(output = detached).branch

        // THEN
        assertSoftly {
            initialBranch.isInitial shouldBe true
            initialBranch.headHash.shouldBeNull()
            detachedBranch.isDetached shouldBe true
            detachedBranch.head.shouldBeNull()
        }
    }

    @Test
    fun `parse - should read ordinary, renamed, unmerged and untracked entries with spaces in paths`() {
        // GIVEN
        val output = nul(
            "1 M. N... 100644 100644 100644 aaa bbb build.gradle.kts",
            "1 MM N... 100644 100644 100644 aaa bbb docs/my notes.md",
            "2 R. N... 100644 100644 100644 aaa bbb R100 src/New Name.kt",
            "src/Old Name.kt",
            "u UU N... 100644 100644 100644 100644 aaa bbb ccc conflict.txt",
            "? src/test/PullRequestsFooterTest.kt",
            "1 .M S.M. 160000 160000 160000 aaa bbb libs/sub"
        )

        // WHEN
        val entries = GitStatusPorcelainV2Parser.parse(output = output).entries.associateBy { entry -> entry.path }

        // THEN
        entries.keys shouldContainExactly setOf(
            "build.gradle.kts",
            "conflict.txt",
            "docs/my notes.md",
            "libs/sub",
            "src/New Name.kt",
            "src/test/PullRequestsFooterTest.kt"
        )
        assertSoftly {
            entries.getValue("build.gradle.kts").stageState shouldBe GitStageState.STAGED
            entries.getValue("docs/my notes.md").stageState shouldBe GitStageState.PARTIAL
            entries.getValue("src/New Name.kt").originalPath shouldBe "src/Old Name.kt"
            entries.getValue("src/New Name.kt").isRenamed shouldBe true
            entries.getValue("conflict.txt").isConflicted shouldBe true
            entries.getValue("src/test/PullRequestsFooterTest.kt").isUntracked shouldBe true
            entries.getValue("src/test/PullRequestsFooterTest.kt").stageState shouldBe GitStageState.UNSTAGED
            entries.getValue("libs/sub").isSubmodule shouldBe true
        }
    }

    @Test
    fun `parse - should mark a work tree deletion as deleted`() {
        // GIVEN
        val output = nul("1 .D N... 100644 100644 000000 aaa aaa gone.txt")

        // WHEN
        val entry = GitStatusPorcelainV2Parser.parse(output = output).entries.single()

        // THEN
        assertSoftly(entry) {
            isDeleted shouldBe true
            stageState shouldBe GitStageState.UNSTAGED
        }
    }
}