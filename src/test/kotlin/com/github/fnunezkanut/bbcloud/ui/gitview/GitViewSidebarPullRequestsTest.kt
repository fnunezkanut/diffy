package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestState
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestSummary
import com.github.fnunezkanut.bbcloud.git.view.CurrentWorktreeInfo
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.time.Instant

@Tag("unit")
class GitViewSidebarPullRequestsTest {
    @Test
    fun `openSidebarPullRequests - should keep only open pull requests newest updated first`() {
        // GIVEN
        val summaries = listOf(
            summary(id = 1, state = PullRequestState.Open, updatedOn = "2026-01-02T00:00:00Z"),
            summary(id = 2, state = PullRequestState.Merged, updatedOn = "2026-01-05T00:00:00Z"),
            summary(id = 3, state = PullRequestState.Declined, updatedOn = "2026-01-04T00:00:00Z"),
            summary(id = 4, state = PullRequestState.Open, updatedOn = "2026-01-03T00:00:00Z")
        )

        // WHEN
        val pullRequests = openSidebarPullRequests(summaries = summaries)

        // THEN
        pullRequests.map { pullRequest -> pullRequest.id } shouldBe listOf(4L, 1L)
    }

    @Test
    fun `openSidebarPullRequests - should order equal updatedOn by id descending`() {
        // GIVEN
        val updatedOn = "2026-01-02T00:00:00Z"
        val summaries = listOf(
            summary(id = 1, updatedOn = updatedOn),
            summary(id = 3, updatedOn = updatedOn),
            summary(id = 2, updatedOn = updatedOn)
        )

        // WHEN
        val pullRequests = openSidebarPullRequests(summaries = summaries)

        // THEN
        pullRequests.map { pullRequest -> pullRequest.id } shouldBe listOf(3L, 2L, 1L)
    }

    @Test
    fun `openSidebarPullRequests - should keep the draft flag`() {
        // GIVEN
        val summaries = listOf(summary(id = 1, isDraft = true))

        // WHEN
        val pullRequest = openSidebarPullRequests(summaries = summaries).single()

        // THEN
        pullRequest.isDraft shouldBe true
    }

    @Test
    fun `sidebarPullRequestLabel - should join number and title with a space`() {
        // GIVEN
        val pullRequest = sidebarPullRequest(id = 839, title = "Add filter")

        // WHEN
        val label = sidebarPullRequestLabel(pullRequest = pullRequest)

        // THEN
        label shouldBe "#839 Add filter"
    }

    @Test
    fun `sidebarPullRequestLabel - should show only the number for a blank title`() {
        // GIVEN
        val pullRequest = sidebarPullRequest(id = 839, title = "   ")

        // WHEN
        val label = sidebarPullRequestLabel(pullRequest = pullRequest)

        // THEN
        label shouldBe "#839"
    }

    @Test
    fun `isCurrentWorktreePullRequest - should match the pull request id of the current work tree`() {
        // GIVEN
        val pullRequest = sidebarPullRequest(id = 839)
        val current = CurrentWorktreeInfo(isLinkedWorktree = true, mainWorktreePath = null, pullRequestId = 839)
        val other = current.copy(pullRequestId = 840)
        val noPullRequest = current.copy(pullRequestId = null)

        // THEN
        isCurrentWorktreePullRequest(pullRequest = pullRequest, currentWorktree = current) shouldBe true
        isCurrentWorktreePullRequest(pullRequest = pullRequest, currentWorktree = other) shouldBe false
        isCurrentWorktreePullRequest(pullRequest = pullRequest, currentWorktree = null) shouldBe false
        isCurrentWorktreePullRequest(pullRequest = pullRequest, currentWorktree = noPullRequest) shouldBe false
    }

    private fun sidebarPullRequest(id: Long, title: String = "Add filter"): SidebarPullRequest {
        return SidebarPullRequest(
            id = id,
            title = title,
            updatedOn = Instant.parse("2026-01-02T00:00:00Z"),
            isDraft = false,
            webUrl = "https://example.test/pull-requests/$id"
        )
    }

    private fun summary(
        id: Long,
        state: PullRequestState = PullRequestState.Open,
        updatedOn: String = "2026-01-02T00:00:00Z",
        isDraft: Boolean = false
    ): PullRequestSummary {
        return PullRequestSummary(
            id = id,
            title = "Pull request $id",
            authorDisplayName = "Author",
            authorAvatarUrl = null,
            createdOn = Instant.parse("2026-01-01T00:00:00Z"),
            updatedOn = Instant.parse(updatedOn),
            sourceBranch = "feature/$id",
            destinationBranch = "main",
            commentCount = 0,
            webUrl = "https://example.test/pull-requests/$id",
            state = state,
            isDraft = isDraft
        )
    }
}