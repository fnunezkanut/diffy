package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.view.BranchWorktreeState
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefKind
import com.github.fnunezkanut.bbcloud.git.view.WorktreeLocation
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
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

    @Test
    fun `localBranchCheckoutEnabled - should be enabled for a free branch that is not checked out`() {
        // WHEN
        val enabled = localBranchCheckoutEnabled(ref = ref(name = "feature-x"), state = state())

        // THEN
        enabled shouldBe true
    }

    @Test
    fun `localBranchCheckoutEnabled - should be disabled for the branch checked out in this worktree`() {
        // GIVEN
        val head = ref(name = "main", isHead = true)
        val checkedOutHereOnly = state(
            branchWorktreeStates = mapOf("main" to BranchWorktreeState.CheckedOutHereOnly)
        )
        val checkedOutHereAndElsewhere = state(
            branchWorktreeStates = mapOf(
                "main" to BranchWorktreeState.CheckedOutHereAndElsewhere(others = listOf(linkedWorktree))
            )
        )

        // THEN
        assertSoftly {
            localBranchCheckoutEnabled(ref = head, state = state()) shouldBe false
            localBranchCheckoutEnabled(ref = ref(name = "main"), state = checkedOutHereOnly) shouldBe false
            localBranchCheckoutEnabled(ref = ref(name = "main"), state = checkedOutHereAndElsewhere) shouldBe false
        }
    }

    @Test
    fun `localBranchCheckoutEnabled - should stay enabled for a branch locked by another worktree`() {
        // GIVEN
        val state = state(
            branchWorktreeStates = mapOf(
                "feature-x" to BranchWorktreeState.LockedByOtherWorktree(worktrees = listOf(linkedWorktree))
            )
        )

        // WHEN
        val enabled = localBranchCheckoutEnabled(ref = ref(name = "feature-x"), state = state)

        // THEN
        enabled shouldBe true
    }

    @Test
    fun `localBranchCheckoutEnabled - should be disabled while a checkout runs`() {
        // GIVEN
        val state = state(branchCheckoutInProgress = true)

        // WHEN
        val enabled = localBranchCheckoutEnabled(ref = ref(name = "feature-x"), state = state)

        // THEN
        enabled shouldBe false
    }

    @Test
    fun `localBranchCheckoutEnabled - should be disabled while a work tree detach runs`() {
        // GIVEN
        val state = state(worktreeDetachInProgress = true)

        // WHEN
        val enabled = localBranchCheckoutEnabled(ref = ref(name = "feature-x"), state = state)

        // THEN
        enabled shouldBe false
    }

    @Test
    fun `localBranchCheckoutEnabled - should be disabled while a branch rename runs`() {
        // GIVEN
        val state = state(branchRenameInProgress = true)

        // WHEN
        val enabled = localBranchCheckoutEnabled(ref = ref(name = "feature-x"), state = state)

        // THEN
        enabled shouldBe false
    }

    @Test
    fun `localBranchCheckoutEnabled - should be disabled while a merge, rebase, cherry-pick or revert is in progress`() {
        // THEN
        assertSoftly {
            listOf(
                GitOperationState.REBASING,
                GitOperationState.MERGING,
                GitOperationState.CHERRY_PICKING,
                GitOperationState.REVERTING
            ).forEach { operationState ->
                val state = state(operationState = operationState)
                localBranchCheckoutEnabled(ref = ref(name = "feature-x"), state = state) shouldBe false
            }
        }
    }

    @Test
    fun `localBranchCheckoutBlockedByOperation - should not block when no operation is in progress`() {
        // WHEN
        val blocked = localBranchCheckoutBlockedByOperation(state = state(operationState = GitOperationState.NONE))

        // THEN
        blocked shouldBe false
    }

    @Test
    fun `localBranchCheckoutBlockedByOperation - should block for every operation in progress`() {
        // THEN
        assertSoftly {
            GitOperationState.entries.filterNot { it == GitOperationState.NONE }.forEach { operationState ->
                val state = state(operationState = operationState)
                localBranchCheckoutBlockedByOperation(state = state) shouldBe true
            }
        }
    }

    private fun state(
        operationState: GitOperationState = GitOperationState.NONE,
        branchCheckoutInProgress: Boolean = false,
        worktreeDetachInProgress: Boolean = false,
        branchRenameInProgress: Boolean = false,
        branchWorktreeStates: Map<String, BranchWorktreeState> = emptyMap()
    ): GitViewUiState {
        return GitViewUiState(
            repository = GitViewRepository(root = Path.of("/repo")),
            operationState = operationState,
            branchCheckoutInProgress = branchCheckoutInProgress,
            worktreeDetachInProgress = worktreeDetachInProgress,
            branchRenameInProgress = branchRenameInProgress,
            branchWorktreeStates = branchWorktreeStates
        )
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