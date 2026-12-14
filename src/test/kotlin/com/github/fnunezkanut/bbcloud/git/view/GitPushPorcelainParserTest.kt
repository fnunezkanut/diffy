package com.github.fnunezkanut.bbcloud.git.view

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class GitPushPorcelainParserTest {
    @Test
    fun `parse - should read the per-ref flags and summaries`() {
        // GIVEN
        val output = "To example.com:repo.git\n" +
            "*\trefs/heads/new:refs/heads/new\t[new branch]\n" +
            " \trefs/heads/main:refs/heads/main\tmain -> main\n" +
            "=\trefs/heads/same:refs/heads/same\t[up to date]\n" +
            "!\trefs/heads/topic:refs/heads/topic\t[rejected] (non-fast-forward)\n" +
            "Done\n"

        // WHEN
        val refs = GitPushPorcelainParser.parse(combinedOutput = output)

        // THEN
        refs shouldContainExactly listOf(
            GitPushRefStatus(localBranch = "new", accepted = true, upToDate = false, summary = "[new branch]"),
            GitPushRefStatus(localBranch = "main", accepted = true, upToDate = false, summary = "main -> main"),
            GitPushRefStatus(localBranch = "same", accepted = true, upToDate = true, summary = "[up to date]"),
            GitPushRefStatus(localBranch = "topic", accepted = false, upToDate = false, summary = "[rejected] (non-fast-forward)")
        )
    }

    @Test
    fun `parse - should keep slashes in the local branch`() {
        // GIVEN
        val output = "+\trefs/heads/feature/x:refs/heads/feature/x\tfeature/x -> feature/x\n"

        // WHEN
        val ref = GitPushPorcelainParser.parse(combinedOutput = output).single()

        // THEN
        ref.localBranch shouldBe "feature/x"
    }

    @Test
    fun `parse - should ignore interleaved remote and progress lines`() {
        // GIVEN
        val output = "remote: Counting objects: 3, done.\n" +
            "Enumerating objects: 3, done.\n" +
            "*\trefs/heads/new:refs/heads/new\t[new branch]\n" +
            "remote: done\n"

        // WHEN
        val refs = GitPushPorcelainParser.parse(combinedOutput = output)

        // THEN
        refs.map { ref -> ref.localBranch } shouldContainExactly listOf("new")
    }

    @Test
    fun `parse - should return empty for no per-ref status`() {
        GitPushPorcelainParser.parse(combinedOutput = "fatal: the remote end hung up\n").shouldBeEmpty()
        GitPushPorcelainParser.parse(combinedOutput = "").shouldBeEmpty()
    }
}