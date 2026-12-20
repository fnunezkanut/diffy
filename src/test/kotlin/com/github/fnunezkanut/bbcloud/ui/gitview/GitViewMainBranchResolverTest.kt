package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefKind
import com.github.fnunezkanut.bbcloud.git.view.GitViewResult
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class GitViewMainBranchResolverTest {
    private val repository = GitViewRepository(
        root = Path.of("/repo"),
        workspace = "acme-workspace",
        repoSlug = "my-repo",
        remoteName = "origin"
    )

    private fun local(name: String, hash: String = "aaa1111"): GitRefEntry {
        return GitRefEntry(
            kind = GitRefKind.LOCAL,
            fullName = "refs/heads/$name",
            shortName = name,
            remote = null,
            targetHash = hash,
            isHead = false,
            upstream = null,
            ahead = 0,
            behind = 0,
            upstreamGone = false
        )
    }

    private fun remote(name: String, remote: String = "origin", hash: String = "bbb2222"): GitRefEntry {
        val shortName = "$remote/$name"
        return GitRefEntry(
            kind = GitRefKind.REMOTE,
            fullName = "refs/remotes/$shortName",
            shortName = shortName,
            remote = remote,
            targetHash = hash,
            isHead = false,
            upstream = null,
            ahead = 0,
            behind = 0,
            upstreamGone = false
        )
    }

    private fun resolver(
        dataSource: FakeGitViewDataSource,
        pullRequestSource: FakeGitViewPullRequestSource,
        repository: GitViewRepository = this.repository
    ): GitViewMainBranchResolver {
        return GitViewMainBranchResolver(
            repository = repository,
            dataSource = dataSource,
            pullRequestSource = pullRequestSource
        )
    }

    @Nested
    inner class Bitbucket {
        @Test
        fun `resolve - should prefer the Bitbucket main branch`() =
            runBlocking {
                // GIVEN
                val dataSource = FakeGitViewDataSource(refs = listOf(local(name = "main"), remote(name = "develop")))
                val pullRequestSource = FakeGitViewPullRequestSource().apply { mainBranchName = "develop" }

                // WHEN
                val result = resolver(dataSource = dataSource, pullRequestSource = pullRequestSource).resolve()

                // THEN
                val found = result.shouldBeInstanceOf<MainBranchResolution.Found>()
                assertSoftly {
                    found.name shouldBe "develop"
                    found.ref shouldBe remote(name = "develop")
                    found.source shouldBe MainBranchSource.BITBUCKET
                    dataSource.mergeCountCalls.shouldBeEmpty()
                    pullRequestSource.mainBranchCalls shouldHaveSize 1
                }

                Unit
            }

        @Test
        fun `resolve - should cache a successful Bitbucket answer`() =
            runBlocking {
                // GIVEN
                val dataSource = FakeGitViewDataSource(refs = listOf(local(name = "main"), remote(name = "develop")))
                val pullRequestSource = FakeGitViewPullRequestSource().apply { mainBranchName = "develop" }
                val resolver = resolver(dataSource = dataSource, pullRequestSource = pullRequestSource)

                // WHEN
                resolver.resolve()
                resolver.resolve()

                // THEN
                pullRequestSource.mainBranchCalls shouldHaveSize 1

                Unit
            }

        @Test
        fun `resolve - should ask again after a missing Bitbucket answer`() =
            runBlocking {
                // GIVEN
                val dataSource = FakeGitViewDataSource(refs = listOf(local(name = "main")))
                val pullRequestSource = FakeGitViewPullRequestSource()
                val resolver = resolver(dataSource = dataSource, pullRequestSource = pullRequestSource)

                // WHEN
                resolver.resolve()
                resolver.resolve()

                // THEN
                pullRequestSource.mainBranchCalls shouldHaveSize 2

                Unit
            }

        @Test
        fun `resolve - should fall back to the merge history when Bitbucket names no local ref`() =
            runBlocking {
                // GIVEN
                val dataSource = FakeGitViewDataSource(refs = listOf(local(name = "main")))
                val pullRequestSource = FakeGitViewPullRequestSource().apply { mainBranchName = "develop" }

                // WHEN
                val result = resolver(dataSource = dataSource, pullRequestSource = pullRequestSource).resolve()

                // THEN
                val found = result.shouldBeInstanceOf<MainBranchResolution.Found>()
                assertSoftly {
                    found.name shouldBe "main"
                    found.source shouldBe MainBranchSource.MERGE_HISTORY
                    dataSource.mergeCountCalls.shouldBeEmpty()
                }

                Unit
            }

        @Test
        fun `resolve - should fall back when the Bitbucket lookup throws`() =
            runBlocking {
                // GIVEN
                val dataSource = FakeGitViewDataSource(refs = listOf(local(name = "main")))
                val pullRequestSource = FakeGitViewPullRequestSource().apply {
                    mainBranchFailure = IllegalStateException("boom")
                }

                // WHEN
                val result = resolver(dataSource = dataSource, pullRequestSource = pullRequestSource).resolve()

                // THEN
                val found = result.shouldBeInstanceOf<MainBranchResolution.Found>()
                found.name shouldBe "main"

                Unit
            }

        @Test
        fun `resolve - should not ask Bitbucket without a Bitbucket remote`() =
            runBlocking {
                // GIVEN
                val dataSource = FakeGitViewDataSource(refs = listOf(local(name = "master")))
                val pullRequestSource = FakeGitViewPullRequestSource()
                val repository = GitViewRepository(root = Path.of("/repo"))

                // WHEN
                val result = resolver(
                    dataSource = dataSource,
                    pullRequestSource = pullRequestSource,
                    repository = repository
                ).resolve()

                // THEN
                assertSoftly {
                    val found = result.shouldBeInstanceOf<MainBranchResolution.Found>()
                    found.name shouldBe "master"
                    pullRequestSource.mainBranchCalls.shouldBeEmpty()
                }

                Unit
            }
    }

    @Nested
    inner class MergeHistory {
        @Test
        fun `resolve - should pick the branch with the most first-parent merges`() =
            runBlocking {
                // GIVEN
                val dataSource = FakeGitViewDataSource(
                    refs = listOf(local(name = "main"), remote(name = "master", hash = "ddd4444"))
                ).apply {
                    mergeCounts["refs/heads/main"] = GitViewResult.Success(value = 3)
                    mergeCounts["refs/remotes/origin/master"] = GitViewResult.Success(value = 40)
                }
                val pullRequestSource = FakeGitViewPullRequestSource()

                // WHEN
                val result = resolver(dataSource = dataSource, pullRequestSource = pullRequestSource).resolve()

                // THEN
                val found = result.shouldBeInstanceOf<MainBranchResolution.Found>()
                assertSoftly {
                    found.name shouldBe "master"
                    found.ref shouldBe remote(name = "master", hash = "ddd4444")
                    found.source shouldBe MainBranchSource.MERGE_HISTORY
                }

                Unit
            }

        @Test
        fun `resolve - should not read merge counts for the only candidate`() =
            runBlocking {
                // GIVEN
                val dataSource = FakeGitViewDataSource(refs = listOf(local(name = "main")))
                val pullRequestSource = FakeGitViewPullRequestSource()

                // WHEN
                val result = resolver(dataSource = dataSource, pullRequestSource = pullRequestSource).resolve()

                // THEN
                assertSoftly {
                    val found = result.shouldBeInstanceOf<MainBranchResolution.Found>()
                    found.name shouldBe "main"
                    dataSource.mergeCountCalls.shouldBeEmpty()
                }

                Unit
            }

        @Test
        fun `resolve - should fall back to main when both standard names have no merges`() =
            runBlocking {
                // GIVEN
                val dataSource = FakeGitViewDataSource(refs = listOf(local(name = "master"), local(name = "main")))
                val pullRequestSource = FakeGitViewPullRequestSource()

                // WHEN
                val result = resolver(dataSource = dataSource, pullRequestSource = pullRequestSource).resolve()

                // THEN
                val found = result.shouldBeInstanceOf<MainBranchResolution.Found>()
                assertSoftly {
                    found.name shouldBe "main"
                    found.ref shouldBe local(name = "main")
                }

                Unit
            }

        @Test
        fun `resolve - should not find a main branch without a standard name and no merges`() =
            runBlocking {
                // GIVEN
                val dataSource = FakeGitViewDataSource(refs = listOf(local(name = "develop"), local(name = "trunk")))
                val pullRequestSource = FakeGitViewPullRequestSource()

                // WHEN
                val result = resolver(dataSource = dataSource, pullRequestSource = pullRequestSource).resolve()

                // THEN
                result shouldBe MainBranchResolution.NotFound

                Unit
            }

        @Test
        fun `resolve - should not find a main branch without any branch`() =
            runBlocking {
                // GIVEN
                val dataSource = FakeGitViewDataSource(refs = emptyList())
                val pullRequestSource = FakeGitViewPullRequestSource()

                // WHEN
                val result = resolver(dataSource = dataSource, pullRequestSource = pullRequestSource).resolve()

                // THEN
                result shouldBe MainBranchResolution.NotFound

                Unit
            }

        @Test
        fun `resolve - should fail when the refs cannot be read`() =
            runBlocking {
                // GIVEN
                val dataSource = FakeGitViewDataSource().apply {
                    refsResult = GitViewResult.Failure(message = "git for-each-ref failed")
                }
                val pullRequestSource = FakeGitViewPullRequestSource()

                // WHEN
                val result = resolver(dataSource = dataSource, pullRequestSource = pullRequestSource).resolve()

                // THEN
                result shouldBe MainBranchResolution.Failed(message = "git for-each-ref failed")

                Unit
            }
    }
}