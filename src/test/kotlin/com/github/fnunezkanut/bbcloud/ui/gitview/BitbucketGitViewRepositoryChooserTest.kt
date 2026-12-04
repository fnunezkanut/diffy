package com.github.fnunezkanut.bbcloud.ui.gitview

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class BitbucketGitViewRepositoryChooserTest {
    private fun candidate(root: String, vararg remotes: Pair<String, String>): GitViewRepositoryCandidate {
        return GitViewRepositoryCandidate(
            root = Path.of(root),
            remotes = remotes.map { (name, url) -> GitViewRemote(name = name, urls = listOf(url)) }
        )
    }

    @Test
    fun `choose - should accept an SSH Bitbucket remote`() {
        // GIVEN
        val candidates = listOf(candidate("/p/diffy", "origin" to "git@bitbucket.org:acme/diffy.git"))

        // WHEN
        val result = BitbucketGitViewRepositoryChooser.choose(projectBasePath = Path.of("/p/diffy"), candidates = candidates)

        // THEN
        result.shouldNotBeNull()
        assertSoftly(result) {
            workspace shouldBe "acme"
            repoSlug shouldBe "diffy"
            remoteName shouldBe "origin"
            root shouldBe Path.of("/p/diffy")
        }
    }

    @Test
    fun `choose - should accept an HTTPS Bitbucket remote`() {
        // GIVEN
        val candidates = listOf(candidate("/p/diffy", "origin" to "https://user@bitbucket.org/acme/diffy.git"))

        // WHEN
        val result = BitbucketGitViewRepositoryChooser.choose(projectBasePath = Path.of("/p/diffy"), candidates = candidates)

        // THEN
        result?.repoSlug shouldBe "diffy"
    }

    @Test
    fun `choose - should reject a repository with only a GitHub remote`() {
        // GIVEN
        val candidates = listOf(candidate("/p/diffy", "origin" to "git@github.com:acme/diffy.git"))

        // WHEN
        val result = BitbucketGitViewRepositoryChooser.choose(projectBasePath = Path.of("/p/diffy"), candidates = candidates)

        // THEN
        result.shouldBeNull()
    }

    @Test
    fun `choose - should prefer the repository at the project root over a nested one`() {
        // GIVEN
        val candidates = listOf(
            candidate("/p/diffy/sub", "origin" to "git@bitbucket.org:acme/sub.git"),
            candidate("/p/diffy", "origin" to "git@bitbucket.org:acme/diffy.git")
        )

        // WHEN
        val result = BitbucketGitViewRepositoryChooser.choose(projectBasePath = Path.of("/p/diffy"), candidates = candidates)

        // THEN
        result?.repoSlug shouldBe "diffy"
    }

    @Test
    fun `choose - should pick the shortest root with a stable tie-breaker when none is at the project root`() {
        // GIVEN
        val candidates = listOf(
            candidate("/p/x/b", "origin" to "git@bitbucket.org:acme/b.git"),
            candidate("/p/x/a", "origin" to "git@bitbucket.org:acme/a.git"),
            candidate("/p/x/a/deep", "origin" to "git@bitbucket.org:acme/deep.git")
        )

        // WHEN
        val result = BitbucketGitViewRepositoryChooser.choose(projectBasePath = Path.of("/p/x"), candidates = candidates)

        // THEN
        result?.repoSlug shouldBe "a"
    }

    @Test
    fun `choose - should return null for no candidates`() {
        // WHEN
        val result = BitbucketGitViewRepositoryChooser.choose(projectBasePath = Path.of("/p"), candidates = emptyList())

        // THEN
        result.shouldBeNull()
    }

    @Test
    fun `choose - should prefer the origin remote over other Bitbucket remotes`() {
        // GIVEN
        val candidates = listOf(
            candidate(
                "/p/diffy",
                "upstream" to "git@bitbucket.org:other/fork.git",
                "origin" to "git@bitbucket.org:acme/diffy.git"
            )
        )

        // WHEN
        val result = BitbucketGitViewRepositoryChooser.choose(projectBasePath = Path.of("/p/diffy"), candidates = candidates)

        // THEN
        assertSoftly {
            result?.remoteName shouldBe "origin"
            result?.workspace shouldBe "acme"
        }
    }
}