package com.github.fnunezkanut.bbcloud.git.branchreview

import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestState
import com.github.fnunezkanut.bbcloud.cache.CachedPullRequest
import com.github.fnunezkanut.bbcloud.cache.PullRequestCacheKey
import com.github.fnunezkanut.bbcloud.git.PrWorktreeBranchNaming
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.time.Instant

@Tag("unit")
class BranchPullRequestMatcherTest {
    private val updatedOn = Instant.parse("2026-01-01T12:00:00Z")

    @Test
    fun `match - should match a branch equal to the source branch`() {
        // GIVEN
        val pullRequest = cachedPullRequest(prNumber = 42, sourceBranch = "feature/x")

        // WHEN
        val result = BranchPullRequestMatcher.match(
            branchNames = setOf("feature/x"),
            openPullRequests = listOf(pullRequest)
        )

        // THEN
        result shouldBe mapOf("feature/x" to pullRequest)
    }

    @Test
    fun `match - should match the Diffy alias of a pull request`() {
        // GIVEN
        val pullRequest = cachedPullRequest(prNumber = 42, sourceBranch = "feature/x")
        val alias = PrWorktreeBranchNaming.aliasFor(prNumber = 42, sourceBranch = "feature/x")

        // WHEN
        val result = BranchPullRequestMatcher.match(
            branchNames = setOf(alias),
            openPullRequests = listOf(pullRequest)
        )

        // THEN
        result shouldBe mapOf(alias to pullRequest)
    }

    @Test
    fun `match - should not match an alias of a different pull request`() {
        // GIVEN
        val pullRequest = cachedPullRequest(prNumber = 42, sourceBranch = "feature/x")
        val otherAlias = PrWorktreeBranchNaming.aliasFor(prNumber = 43, sourceBranch = "feature/x")

        // WHEN
        val result = BranchPullRequestMatcher.match(
            branchNames = setOf(otherAlias),
            openPullRequests = listOf(pullRequest)
        )

        // THEN
        result.shouldBeEmpty()
    }

    @Test
    fun `match - should ignore closed and merged pull requests`() {
        // GIVEN
        val merged = cachedPullRequest(prNumber = 42, sourceBranch = "feature/x", state = PullRequestState.Merged)
        val declined = cachedPullRequest(prNumber = 43, sourceBranch = "feature/x", state = PullRequestState.Declined)

        // WHEN
        val result = BranchPullRequestMatcher.match(
            branchNames = setOf("feature/x"),
            openPullRequests = listOf(merged, declined)
        )

        // THEN
        result.shouldBeEmpty()
    }

    @Test
    fun `match - should pick the latest updated pull request and break ties by number`() {
        // GIVEN
        val older = cachedPullRequest(prNumber = 41, sourceBranch = "feature/x", updatedOn = updatedOn)
        val newer = cachedPullRequest(
            prNumber = 42,
            sourceBranch = "feature/x",
            updatedOn = updatedOn.plus(kotlin.time.Duration.parse("1h"))
        )
        val sameTimeLowerNumber = cachedPullRequest(prNumber = 43, sourceBranch = "feature/x", updatedOn = updatedOn)
        val sameTimeHigherNumber = cachedPullRequest(prNumber = 44, sourceBranch = "feature/x", updatedOn = updatedOn)

        // WHEN
        val latest = BranchPullRequestMatcher.match(
            branchNames = setOf("feature/x"),
            openPullRequests = listOf(older, newer)
        )
        val tie = BranchPullRequestMatcher.match(
            branchNames = setOf("feature/x"),
            openPullRequests = listOf(sameTimeLowerNumber, sameTimeHigherNumber)
        )

        // THEN
        assertSoftly {
            latest["feature/x"] shouldBe newer
            tie["feature/x"] shouldBe sameTimeHigherNumber
        }
    }

    @Test
    fun `match - should leave unmatched branches out and handle empty input`() {
        // GIVEN
        val pullRequest = cachedPullRequest(prNumber = 42, sourceBranch = "feature/x")

        // WHEN
        val unmatched = BranchPullRequestMatcher.match(
            branchNames = setOf("main"),
            openPullRequests = listOf(pullRequest)
        )
        val empty = BranchPullRequestMatcher.match(branchNames = emptySet(), openPullRequests = listOf(pullRequest))

        // THEN
        assertSoftly {
            unmatched.shouldBeEmpty()
            empty.shouldBeEmpty()
        }
    }

    private fun cachedPullRequest(
        prNumber: Long,
        sourceBranch: String,
        state: PullRequestState = PullRequestState.Open,
        updatedOn: Instant = this.updatedOn
    ): CachedPullRequest {
        return CachedPullRequest(
            key = PullRequestCacheKey.of(workspace = "test-workspace", repoSlug = "test-repo", prNum = prNumber),
            workspace = "Test-Workspace",
            repoSlug = "Test-Repo",
            lastFetchedAt = updatedOn,
            author = null,
            title = "Pull request $prNumber",
            state = state,
            isDraft = false,
            createdOn = updatedOn,
            updatedOn = updatedOn,
            closedOn = null,
            sourceBranch = sourceBranch,
            destinationBranch = "main",
            commentCount = 0,
            webUrl = "https://example.invalid/pull-requests/$prNumber",
            reviewers = emptyList(),
            approverUuids = emptySet()
        )
    }
}