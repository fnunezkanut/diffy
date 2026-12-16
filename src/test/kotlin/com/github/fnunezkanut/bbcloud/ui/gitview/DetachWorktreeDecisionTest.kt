package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.view.BranchWorktreeState
import com.github.fnunezkanut.bbcloud.git.view.CurrentWorktreeInfo
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefKind
import com.github.fnunezkanut.bbcloud.git.view.WorktreeLocation
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class DetachWorktreeDecisionTest {
    private val mainWorktree = WorktreeLocation(
        path = Path.of("/repo"),
        isMainWorktree = true,
        pullRequestId = null,
        isMissing = false,
        isGitLocked = false
    )
    private val linkedWorktree = WorktreeLocation(
        path = Path.of("/repo-feature"),
        isMainWorktree = false,
        pullRequestId = null,
        isMissing = false,
        isGitLocked = false
    )
    private val otherLinkedWorktree = linkedWorktree.copy(path = Path.of("/repo-other"))
    private val pullRequestWorktree = linkedWorktree.copy(path = Path.of("/repo-pr-42"), pullRequestId = 42L)
    private val missingWorktree = linkedWorktree.copy(path = Path.of("/repo-gone"), isMissing = true)
    private val lockedWorktree = linkedWorktree.copy(path = Path.of("/repo-locked"), isGitLocked = true)
    private val mainWindow = CurrentWorktreeInfo(
        isLinkedWorktree = false,
        mainWorktreePath = null,
        pullRequestId = null
    )
    private val linkedWindow = CurrentWorktreeInfo(
        isLinkedWorktree = true,
        mainWorktreePath = Path.of("/repo"),
        pullRequestId = null,
        worktreePath = linkedWorktree.path
    )

    private fun ref(name: String, isHead: Boolean = false, kind: GitRefKind = GitRefKind.LOCAL): GitRefEntry {
        return GitRefEntry(
            kind = kind,
            fullName = if (kind == GitRefKind.LOCAL) "refs/heads/$name" else "refs/remotes/origin/$name",
            shortName = name,
            remote = if (kind == GitRefKind.LOCAL) null else "origin",
            targetHash = "abc1234",
            isHead = isHead,
            upstream = null,
            ahead = 0,
            behind = 0,
            upstreamGone = false
        )
    }

    private fun decide(ref: GitRefEntry, state: BranchWorktreeState?, window: CurrentWorktreeInfo? = mainWindow): DetachWorktreeDecision {
        val states = if (state == null) emptyMap() else mapOf(ref.shortName to state)
        return detachWorktreeDecision(ref = ref, states = states, currentWorktree = window)
    }

    @Nested
    inner class Decision {
        @Test
        fun `detachWorktreeDecision - should stay attach for a branch no work tree has`() {
            // WHEN
            val decision = decide(ref = ref(name = "feat"), state = BranchWorktreeState.NotCheckedOut)

            // THEN
            decision shouldBe DetachWorktreeDecision.NotApplicable
        }

        @Test
        fun `detachWorktreeDecision - should stay attach for a branch held only by the main work tree`() {
            // GIVEN
            val state = BranchWorktreeState.LockedByOtherWorktree(worktrees = listOf(mainWorktree))

            // WHEN
            val decision = decide(ref = ref(name = "feat"), state = state)

            // THEN
            decision shouldBe DetachWorktreeDecision.NotApplicable
        }

        @Test
        fun `detachWorktreeDecision - should remove a present linked work tree`() {
            // GIVEN
            val state = BranchWorktreeState.LockedByOtherWorktree(worktrees = listOf(mainWorktree, linkedWorktree))

            // WHEN
            val decision = decide(ref = ref(name = "feat"), state = state)

            // THEN
            decision shouldBe DetachWorktreeDecision.Remove(
                branchName = "feat",
                worktrees = listOf(linkedWorktree)
            )
        }

        @Test
        fun `detachWorktreeDecision - should include a pull request work tree`() {
            // GIVEN
            val state = BranchWorktreeState.LockedByOtherWorktree(worktrees = listOf(pullRequestWorktree))

            // WHEN
            val decision = decide(ref = ref(name = "feat"), state = state)

            // THEN
            decision shouldBe DetachWorktreeDecision.Remove(
                branchName = "feat",
                worktrees = listOf(pullRequestWorktree)
            )
        }

        @Test
        fun `detachWorktreeDecision - should prune only when every holder is missing`() {
            // GIVEN
            val state = BranchWorktreeState.LockedByOtherWorktree(worktrees = listOf(missingWorktree))

            // WHEN
            val decision = decide(ref = ref(name = "feat"), state = state)

            // THEN
            decision shouldBe DetachWorktreeDecision.PruneOnly(
                branchName = "feat",
                worktrees = listOf(missingWorktree)
            )
        }

        @Test
        fun `detachWorktreeDecision - should remove present holders and prune the missing ones together`() {
            // GIVEN
            val state = BranchWorktreeState.LockedByOtherWorktree(
                worktrees = listOf(mainWorktree, missingWorktree, linkedWorktree)
            )

            // WHEN
            val decision = decide(ref = ref(name = "feat"), state = state)

            // THEN
            decision shouldBe DetachWorktreeDecision.Remove(
                branchName = "feat",
                worktrees = listOf(missingWorktree, linkedWorktree)
            )
        }

        @Test
        fun `detachWorktreeDecision - should include this linked window and its lock state`() {
            // GIVEN this window is a linked work tree holding the branch
            val current = linkedWindow.copy(worktreePath = lockedWorktree.path, isGitLocked = true)

            // WHEN
            val decision = decide(
                ref = ref(name = "feat", isHead = true),
                state = BranchWorktreeState.CheckedOutHereOnly,
                window = current
            )

            // THEN
            decision shouldBe DetachWorktreeDecision.Remove(
                branchName = "feat",
                worktrees = listOf(lockedWorktree)
            )
        }

        @Test
        fun `detachWorktreeDecision - should include this linked window and all other linked holders`() {
            // GIVEN
            val state = BranchWorktreeState.CheckedOutHereAndElsewhere(
                others = listOf(mainWorktree, otherLinkedWorktree)
            )

            // WHEN
            val decision = decide(
                ref = ref(name = "feat", isHead = true),
                state = state,
                window = linkedWindow
            )

            // THEN
            decision shouldBe DetachWorktreeDecision.Remove(
                branchName = "feat",
                worktrees = listOf(linkedWorktree, otherLinkedWorktree)
            )
        }

        @Test
        fun `detachWorktreeDecision - should stay attach for a branch checked out only in the main work tree`() {
            // WHEN
            val decision = decide(
                ref = ref(name = "main", isHead = true),
                state = BranchWorktreeState.CheckedOutHereOnly,
                window = mainWindow
            )

            // THEN
            decision shouldBe DetachWorktreeDecision.NotApplicable
        }

        @Test
        fun `detachWorktreeDecision - should stay attach for a remote ref`() {
            // WHEN
            val decision = decide(
                ref = ref(name = "feat", kind = GitRefKind.REMOTE),
                state = BranchWorktreeState.LockedByOtherWorktree(worktrees = listOf(linkedWorktree))
            )

            // THEN
            decision shouldBe DetachWorktreeDecision.NotApplicable
        }
    }

    @Nested
    inner class Enabled {
        private fun state(
            operationState: GitOperationState = GitOperationState.NONE,
            attachInProgress: Boolean = false,
            detachInProgress: Boolean = false,
            checkoutInProgress: Boolean = false,
            deletionInProgress: Boolean = false,
            pushInProgress: Boolean = false,
            pruneInProgress: Boolean = false,
            renameInProgress: Boolean = false
        ): GitViewUiState {
            return GitViewUiState(
                repository = GitViewRepository(root = Path.of("/repo")),
                operationState = operationState,
                worktreeAttachInProgress = attachInProgress,
                worktreeDetachInProgress = detachInProgress,
                branchCheckoutInProgress = checkoutInProgress,
                branchDeletionInProgress = deletionInProgress,
                pushInProgress = pushInProgress,
                pruneInProgress = pruneInProgress,
                branchRenameInProgress = renameInProgress,
                branchWorktreeStates = mapOf(
                    "feat" to BranchWorktreeState.LockedByOtherWorktree(worktrees = listOf(linkedWorktree))
                ),
                currentWorktree = mainWindow
            )
        }

        @Test
        fun `branchShowsDetach - should be true when a linked work tree holds the branch`() {
            branchShowsDetach(ref = ref(name = "feat"), state = state()) shouldBe true
        }

        @Test
        fun `branchShowsDetach - should be false when no linked work tree holds the branch`() {
            // GIVEN
            val state = state().copy(branchWorktreeStates = emptyMap())

            // WHEN / THEN
            branchShowsDetach(ref = ref(name = "feat"), state = state) shouldBe false
        }

        @Test
        fun `worktreeDetachEnabled - should be enabled for a free branch held by a linked work tree`() {
            worktreeDetachEnabled(ref = ref(name = "feat"), state = state()) shouldBe true
        }

        @Test
        fun `worktreeDetachEnabled - should be disabled while an operation or another task runs`() {
            assertSoftly {
                worktreeDetachEnabled(ref = ref(name = "feat"), state = state(operationState = GitOperationState.REBASING)) shouldBe false
                worktreeDetachEnabled(ref = ref(name = "feat"), state = state(attachInProgress = true)) shouldBe false
                worktreeDetachEnabled(ref = ref(name = "feat"), state = state(detachInProgress = true)) shouldBe false
                worktreeDetachEnabled(ref = ref(name = "feat"), state = state(checkoutInProgress = true)) shouldBe false
                worktreeDetachEnabled(ref = ref(name = "feat"), state = state(deletionInProgress = true)) shouldBe false
                worktreeDetachEnabled(ref = ref(name = "feat"), state = state(pushInProgress = true)) shouldBe false
                worktreeDetachEnabled(ref = ref(name = "feat"), state = state(pruneInProgress = true)) shouldBe false
                worktreeDetachEnabled(ref = ref(name = "feat"), state = state(renameInProgress = true)) shouldBe false
            }
        }

        @Test
        fun `worktreeDetachEnabled - should be disabled for a remote ref`() {
            worktreeDetachEnabled(
                ref = ref(name = "feat", kind = GitRefKind.REMOTE),
                state = state()
            ) shouldBe false
        }

        @Test
        fun `detachWorktreeDecision - should keep all linked work trees in order`() {
            // GIVEN
            val state = BranchWorktreeState.LockedByOtherWorktree(
                worktrees = listOf(otherLinkedWorktree, linkedWorktree)
            )

            // WHEN
            val decision = decide(ref = ref(name = "feat"), state = state)

            // THEN
            decision.shouldBeInstanceOfRemove().worktrees shouldContainExactly listOf(
                otherLinkedWorktree,
                linkedWorktree
            )
        }
    }

    private fun DetachWorktreeDecision.shouldBeInstanceOfRemove(): DetachWorktreeDecision.Remove {
        return this as? DetachWorktreeDecision.Remove
            ?: error("Expected Remove but was $this")
    }
}