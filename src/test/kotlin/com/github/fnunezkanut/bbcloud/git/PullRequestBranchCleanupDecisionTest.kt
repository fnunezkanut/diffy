package com.github.fnunezkanut.bbcloud.git

import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class PullRequestBranchCleanupDecisionTest {
    private val published = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    private val localOnly = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"

    @Test
    fun `decide - should delete when the rev-list output is empty even without a commit list`() {
        // WHEN
        val decision = PullRequestBranchCleanupDecision.decide(
            localOnly = emptyList(),
            pullRequestCommitHashes = null
        )

        // THEN
        decision shouldBe PullRequestBranchCleanupDecision.Decision.Delete
    }

    @Test
    fun `decide - should delete when every local-only commit is in the pull request list`() {
        // WHEN
        val decision = PullRequestBranchCleanupDecision.decide(
            localOnly = listOf(localOnly),
            pullRequestCommitHashes = listOf(published, localOnly)
        )

        // THEN
        decision shouldBe PullRequestBranchCleanupDecision.Decision.Delete
    }

    @Test
    fun `decide - should keep the commits that are not in the pull request list`() {
        // WHEN
        val decision = PullRequestBranchCleanupDecision.decide(
            localOnly = listOf(published, localOnly),
            pullRequestCommitHashes = listOf(published)
        )

        // THEN
        val kept = decision.shouldBeInstanceOf<PullRequestBranchCleanupDecision.Decision.KeepUnpublished>()
        kept.count shouldBe 1
    }

    @Test
    fun `decide - should keep the branch unverified when the pull request list is unavailable`() {
        // WHEN
        val decision = PullRequestBranchCleanupDecision.decide(
            localOnly = listOf(localOnly),
            pullRequestCommitHashes = null
        )

        // THEN
        val kept = decision.shouldBeInstanceOf<PullRequestBranchCleanupDecision.Decision.KeepUnverified>()
        kept.localOnlyCount shouldBe 1
    }

    @Test
    fun `decide - should keep the branch unverified when the rev-list read failed`() {
        // WHEN
        val decision = PullRequestBranchCleanupDecision.decide(
            localOnly = null,
            pullRequestCommitHashes = listOf(published)
        )

        // THEN
        val kept = decision.shouldBeInstanceOf<PullRequestBranchCleanupDecision.Decision.KeepUnverified>()
        kept.localOnlyCount shouldBe 0
    }

    @Test
    fun `decide - should match a short pull request hash against a full local hash`() {
        // WHEN
        val decision = PullRequestBranchCleanupDecision.decide(
            localOnly = listOf(localOnly),
            pullRequestCommitHashes = listOf(localOnly.take(12))
        )

        // THEN
        decision shouldBe PullRequestBranchCleanupDecision.Decision.Delete
    }
}