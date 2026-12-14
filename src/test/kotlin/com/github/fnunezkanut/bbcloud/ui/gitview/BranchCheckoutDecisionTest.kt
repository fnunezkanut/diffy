package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.view.BranchWorktreeState
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefKind
import com.github.fnunezkanut.bbcloud.git.view.WorktreeLocation
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test
import java.nio.file.Path

class BranchCheckoutDecisionTest {
    private val linkedWorktree = WorktreeLocation(
        path = Path.of("/repo-feature"),
        isMainWorktree = false,
        pullRequestId = null,
        isMissing = false,
        isGitLocked = true
    )

    @Test
    fun `branchCheckoutDecision - should check out a branch no worktree has`() {
        // GIVEN
        val ref = ref(name = "feature-x")

        // WHEN
        val decision = branchCheckoutDecision(ref = ref, states = mapOf("feature-x" to BranchWorktreeState.NotCheckedOut))

        // THEN
        decision shouldBe BranchCheckoutDecision.Checkout(branchName = "feature-x")
    }

    @Test
    fun `branchCheckoutDecision - should check out a branch absent from the worktree map`() {
        // WHEN
        val decision = branchCheckoutDecision(ref = ref(name = "feature-x"), states = emptyMap())

        // THEN
        decision shouldBe BranchCheckoutDecision.Checkout(branchName = "feature-x")
    }

    @Test
    fun `branchCheckoutDecision - should do nothing for the current branch`() {
        // GIVEN
        val states = mapOf("main" to BranchWorktreeState.CheckedOutHereOnly)

        // WHEN
        val decision = branchCheckoutDecision(ref = ref(name = "main", isHead = true), states = states)

        // THEN
        decision shouldBe BranchCheckoutDecision.AlreadyCheckedOutHere
    }

    @Test
    fun `branchCheckoutDecision - should do nothing for a branch forced into this and another worktree`() {
        // GIVEN
        val states = mapOf(
            "main" to BranchWorktreeState.CheckedOutHereAndElsewhere(others = listOf(linkedWorktree))
        )

        // WHEN
        val decision = branchCheckoutDecision(ref = ref(name = "main", isHead = true), states = states)

        // THEN
        decision shouldBe BranchCheckoutDecision.AlreadyCheckedOutHere
    }

    @Test
    fun `branchCheckoutDecision - should warn with every worktree holding a locked branch`() {
        // GIVEN
        val second = linkedWorktree.copy(path = Path.of("/repo-feature-2"))
        val states = mapOf(
            "feature-x" to BranchWorktreeState.LockedByOtherWorktree(worktrees = listOf(linkedWorktree, second))
        )

        // WHEN
        val decision = branchCheckoutDecision(ref = ref(name = "feature-x"), states = states)

        // THEN
        val locked = decision.shouldBeInstanceOf<BranchCheckoutDecision.LockedByOtherWorktree>()
        assertSoftly {
            locked.branchName shouldBe "feature-x"
            locked.worktrees shouldContainExactly listOf(linkedWorktree, second)
        }
    }

    @Test
    fun `branchCheckoutDecision - should prefer an explicit lock over a stale current marker`() {
        // GIVEN
        val states = mapOf(
            "feature-x" to BranchWorktreeState.LockedByOtherWorktree(worktrees = listOf(linkedWorktree))
        )

        // WHEN
        val decision = branchCheckoutDecision(ref = ref(name = "feature-x", isHead = true), states = states)

        // THEN
        decision.shouldBeInstanceOf<BranchCheckoutDecision.LockedByOtherWorktree>()
    }

    private fun ref(name: String, isHead: Boolean = false): GitRefEntry {
        return GitRefEntry(
            kind = GitRefKind.LOCAL,
            fullName = "refs/heads/$name",
            shortName = name,
            remote = null,
            targetHash = "abc1234",
            isHead = isHead,
            upstream = null,
            ahead = 0,
            behind = 0,
            upstreamGone = false
        )
    }
}