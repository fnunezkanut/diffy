package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.view.BranchWorktreeState
import com.github.fnunezkanut.bbcloud.git.view.CurrentWorktreeInfo
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefKind
import com.github.fnunezkanut.bbcloud.git.view.WorktreeLocation
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class AttachWorktreeDecisionTest {
    private val presentWorktree = WorktreeLocation(
        path = Path.of("/repo-feature"),
        isMainWorktree = false,
        pullRequestId = null,
        isMissing = false,
        isGitLocked = false
    )
    private val otherPresentWorktree = presentWorktree.copy(path = Path.of("/repo-other"))
    private val missingWorktree = presentWorktree.copy(path = Path.of("/repo-gone"), isMissing = true)
    private val plainWindow = CurrentWorktreeInfo(isLinkedWorktree = false, mainWorktreePath = null, pullRequestId = null)
    private val pullRequestWindow = CurrentWorktreeInfo(isLinkedWorktree = true, mainWorktreePath = Path.of("/repo"), pullRequestId = 12L)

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

    private fun decide(ref: GitRefEntry, state: BranchWorktreeState?, window: CurrentWorktreeInfo? = plainWindow): AttachWorktreeDecision {
        val states = if (state == null) emptyMap() else mapOf(ref.shortName to state)
        return attachWorktreeDecision(ref = ref, states = states, currentWorktree = window)
    }

    @Nested
    inner class Decision {
        @Test
        fun `attachWorktreeDecision - should create for a branch no work tree has`() {
            // WHEN
            val decision = decide(ref = ref(name = "feat"), state = BranchWorktreeState.NotCheckedOut)

            // THEN
            decision shouldBe AttachWorktreeDecision.Create(branchName = "feat")
        }

        @Test
        fun `attachWorktreeDecision - should create for a branch missing from the state map`() {
            decide(ref = ref(name = "feat"), state = null) shouldBe AttachWorktreeDecision.Create(branchName = "feat")
        }

        @Test
        fun `attachWorktreeDecision - should open the first present work tree that holds the branch`() {
            // GIVEN a branch held by a missing and two present work trees
            val state = BranchWorktreeState.LockedByOtherWorktree(
                worktrees = listOf(missingWorktree, presentWorktree, otherPresentWorktree)
            )

            // WHEN
            val decision = decide(ref = ref(name = "feat"), state = state)

            // THEN
            decision shouldBe AttachWorktreeDecision.OpenExisting(
                branchName = "feat",
                worktree = presentWorktree,
                others = listOf(otherPresentWorktree)
            )
        }

        @Test
        fun `attachWorktreeDecision - should prune then create when only missing work trees hold the branch`() {
            // GIVEN
            val state = BranchWorktreeState.LockedByOtherWorktree(worktrees = listOf(missingWorktree))

            // WHEN
            val decision = decide(ref = ref(name = "feat"), state = state)

            // THEN
            decision shouldBe AttachWorktreeDecision.PruneThenCreate(branchName = "feat")
        }

        @Test
        fun `attachWorktreeDecision - should open another work tree for a branch held here and elsewhere`() {
            // GIVEN
            val state = BranchWorktreeState.CheckedOutHereAndElsewhere(others = listOf(presentWorktree))

            // WHEN
            val decision = decide(ref = ref(name = "feat", isHead = true), state = state)

            // THEN
            decision shouldBe AttachWorktreeDecision.OpenExisting(
                branchName = "feat",
                worktree = presentWorktree,
                others = emptyList()
            )
        }

        @Test
        fun `attachWorktreeDecision - should free this window when the other holders of its branch are missing`() {
            // GIVEN
            val state = BranchWorktreeState.CheckedOutHereAndElsewhere(others = listOf(missingWorktree))

            // WHEN
            val decision = decide(ref = ref(name = "feat", isHead = true), state = state)

            // THEN
            decision shouldBe AttachWorktreeDecision.FreeCurrentCheckoutThenCreate(branchName = "feat")
        }

        @Test
        fun `attachWorktreeDecision - should free this window for the branch it has checked out`() {
            assertSoftly {
                // WHEN / THEN with an explicit state and with an absent state for the head branch
                decide(ref = ref(name = "feat", isHead = true), state = BranchWorktreeState.CheckedOutHereOnly) shouldBe
                    AttachWorktreeDecision.FreeCurrentCheckoutThenCreate(branchName = "feat")
                decide(ref = ref(name = "feat", isHead = true), state = null) shouldBe
                    AttachWorktreeDecision.FreeCurrentCheckoutThenCreate(branchName = "feat")
            }
        }

        @Test
        fun `attachWorktreeDecision - should refuse the pull request branch of a pull request work tree window`() {
            // WHEN
            val decision = decide(
                ref = ref(name = "feat", isHead = true),
                state = BranchWorktreeState.CheckedOutHereOnly,
                window = pullRequestWindow
            )

            // THEN
            decision shouldBe AttachWorktreeDecision.PullRequestWorktreeBranch
        }
    }

    @Nested
    inner class FreeTarget {
        private fun refs(vararg names: String): List<GitRefEntry> {
            return names.map { name -> ref(name = name) }
        }

        @Test
        fun `freeCheckoutTarget - should prefer main over master`() {
            // WHEN
            val target = freeCheckoutTarget(branchName = "feat", refs = refs("master", "main", "feat"), states = emptyMap())

            // THEN
            target shouldBe FreeCheckoutTarget.Branch(name = "main")
        }

        @Test
        fun `freeCheckoutTarget - should use master when main is absent`() {
            freeCheckoutTarget(branchName = "feat", refs = refs("master", "feat"), states = emptyMap()) shouldBe
                FreeCheckoutTarget.Branch(name = "master")
        }

        @Test
        fun `freeCheckoutTarget - should detach when neither main branch exists`() {
            freeCheckoutTarget(branchName = "feat", refs = refs("feat", "dev"), states = emptyMap()) shouldBe FreeCheckoutTarget.Detach
        }

        @Test
        fun `freeCheckoutTarget - should skip a main branch held by another work tree`() {
            // GIVEN main is locked by another work tree
            val states = mapOf("main" to BranchWorktreeState.LockedByOtherWorktree(worktrees = listOf(presentWorktree)))

            // WHEN
            val target = freeCheckoutTarget(branchName = "feat", refs = refs("main", "master", "feat"), states = states)

            // THEN
            target shouldBe FreeCheckoutTarget.Branch(name = "master")
        }

        @Test
        fun `freeCheckoutTarget - should detach when the attached branch is the main branch and nothing else is available`() {
            freeCheckoutTarget(branchName = "main", refs = refs("main", "dev"), states = emptyMap()) shouldBe FreeCheckoutTarget.Detach
        }

        @Test
        fun `freeCheckoutTarget - should detach when a locked main is the only candidate`() {
            val states = mapOf("main" to BranchWorktreeState.LockedByOtherWorktree(worktrees = listOf(presentWorktree)))

            freeCheckoutTarget(branchName = "feat", refs = refs("main", "feat"), states = states) shouldBe FreeCheckoutTarget.Detach
        }
    }

    @Nested
    inner class Enabled {
        private fun state(
            operationState: GitOperationState = GitOperationState.NONE,
            attachInProgress: Boolean = false,
            detachInProgress: Boolean = false,
            checkoutInProgress: Boolean = false,
            renameInProgress: Boolean = false,
            window: CurrentWorktreeInfo? = plainWindow
        ): GitViewUiState {
            return GitViewUiState(
                repository = GitViewRepository(root = Path.of("/repo")),
                operationState = operationState,
                worktreeAttachInProgress = attachInProgress,
                worktreeDetachInProgress = detachInProgress,
                branchCheckoutInProgress = checkoutInProgress,
                branchRenameInProgress = renameInProgress,
                currentWorktree = window
            )
        }

        @Test
        fun `worktreeAttachEnabled - should be enabled for a free local branch`() {
            worktreeAttachEnabled(ref = ref(name = "feat"), state = state()) shouldBe true
        }

        @Test
        fun `worktreeAttachEnabled - should be disabled for a remote ref`() {
            worktreeAttachEnabled(ref = ref(name = "feat", kind = GitRefKind.REMOTE), state = state()) shouldBe false
        }

        @Test
        fun `worktreeAttachEnabled - should be disabled while an operation or another task is running`() {
            assertSoftly {
                worktreeAttachEnabled(ref = ref(name = "feat"), state = state(operationState = GitOperationState.REBASING)) shouldBe false
                worktreeAttachEnabled(ref = ref(name = "feat"), state = state(attachInProgress = true)) shouldBe false
                worktreeAttachEnabled(ref = ref(name = "feat"), state = state(detachInProgress = true)) shouldBe false
                worktreeAttachEnabled(ref = ref(name = "feat"), state = state(checkoutInProgress = true)) shouldBe false
                worktreeAttachEnabled(ref = ref(name = "feat"), state = state(renameInProgress = true)) shouldBe false
            }
        }

        @Test
        fun `worktreeAttachEnabled - should be disabled for the pull request branch of a pull request work tree window`() {
            // GIVEN a head branch in a pull request work tree window
            val head = ref(name = "feat", isHead = true)

            // WHEN
            val enabled = worktreeAttachEnabled(ref = head, state = state(window = pullRequestWindow))

            // THEN
            enabled shouldBe false
        }
    }
}