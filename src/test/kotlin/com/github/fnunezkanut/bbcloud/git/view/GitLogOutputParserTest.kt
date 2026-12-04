package com.github.fnunezkanut.bbcloud.git.view

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.time.Instant

@Tag("unit")
class GitLogOutputParserTest {
    private val f = GitViewRecordSeparators.FIELD
    private val r = GitViewRecordSeparators.RECORD

    private fun record(hash: String, parents: String, decorations: String, subject: String, author: String = "Fidel Nuñez Kanut"): String {
        return listOf(hash, parents, author, "f@example.com", "1796200000", decorations, subject).joinToString(f.toString()) + r + "\n"
    }

    @Test
    fun `parse - should read a merge commit with decorations`() {
        // GIVEN
        val output = record(
            hash = "33989afe527322455d36b63ecd4007e18ba452cd",
            parents = "d14f1ba601 ca4e82f147",
            decorations = "HEAD -> refs/heads/1.19.0, tag: refs/tags/1.18.0, refs/remotes/origin/main, refs/remotes/origin/HEAD, refs/heads/main",
            subject = "Merge pull request #88 from fnunezkanut/1.18.0"
        )

        // WHEN
        val commits = GitLogOutputParser.parse(output = output, remoteNames = listOf("origin"))

        // THEN
        commits shouldHaveSize 1
        assertSoftly(commits.single()) {
            shortHash shouldBe "33989af"
            parents shouldContainExactly listOf("d14f1ba601", "ca4e82f147")
            authorName shouldBe "Fidel Nuñez Kanut"
            authorTime shouldBe Instant.fromEpochSeconds(1796200000)
            decorations shouldContainExactly listOf(
                GitRefDecoration.LocalBranch(name = "1.19.0", isHead = true),
                GitRefDecoration.Tag(name = "1.18.0"),
                GitRefDecoration.RemoteBranch(remote = "origin", name = "main"),
                GitRefDecoration.RemoteHead(remote = "origin"),
                GitRefDecoration.LocalBranch(name = "main", isHead = false)
            )
        }
    }

    @Test
    fun `parse - should read a root commit and an empty decoration`() {
        // GIVEN
        val output = record(hash = "abc1234567", parents = "", decorations = "", subject = "initial")

        // WHEN
        val commit = GitLogOutputParser.parse(output = output, remoteNames = emptyList()).single()

        // THEN
        assertSoftly(commit) {
            parents.shouldBeEmpty()
            decorations.shouldBeEmpty()
        }
    }

    @Test
    fun `parse - should keep pipes, tabs and unicode in the subject`() {
        // GIVEN
        val output = record(hash = "abc", parents = "def", decorations = "", subject = "fix | a\tb ✓ ünïcode")

        // WHEN
        val commit = GitLogOutputParser.parse(output = output, remoteNames = emptyList()).single()

        // THEN
        commit.subject shouldBe "fix | a\tb ✓ ünïcode"
    }

    @Test
    fun `parse - should skip a malformed record and keep the others`() {
        // GIVEN
        val output = "broken${f}record$r\n" + record(hash = "abc", parents = "", decorations = "", subject = "ok")

        // WHEN
        val commits = GitLogOutputParser.parse(output = output, remoteNames = emptyList())

        // THEN
        commits.map { commit -> commit.hash } shouldContainExactly listOf("abc")
    }

    @Test
    fun `parse - should read a detached HEAD and a remote whose name contains a slash`() {
        // GIVEN
        val output = record(hash = "abc", parents = "", decorations = "HEAD, refs/remotes/team/fork/feature/x", subject = "s")

        // WHEN
        val commit = GitLogOutputParser.parse(output = output, remoteNames = listOf("origin", "team/fork")).single()

        // THEN
        commit.decorations shouldContainExactly listOf(
            GitRefDecoration.Head,
            GitRefDecoration.RemoteBranch(remote = "team/fork", name = "feature/x")
        )
    }
}