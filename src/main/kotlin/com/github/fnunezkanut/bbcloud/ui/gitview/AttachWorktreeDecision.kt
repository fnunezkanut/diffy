package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.MainBranchChooser
import com.github.fnunezkanut.bbcloud.git.view.BranchWorktreeState
import com.github.fnunezkanut.bbcloud.git.view.CurrentWorktreeInfo
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefKind
import com.github.fnunezkanut.bbcloud.git.view.WorktreeLocation
import com.github.fnunezkanut.bbcloud.project.BranchWorktreeLayout.LeftoverAction
import java.nio.file.Path

/** What the "Attach to Work Tree" action should do for a local branch. */
sealed interface AttachWorktreeDecision {
    /** The branch is free, so create a new work tree for it. */
    data class Create(val branchName: String) : AttachWorktreeDecision

    /** This window holds the branch; move this window away first, then create the work tree. */
    data class FreeCurrentCheckoutThenCreate(val branchName: String) : AttachWorktreeDecision

    /** Another work tree holds the branch; offer to open [worktree] instead of creating anything. */
    data class OpenExisting(val branchName: String, val worktree: WorktreeLocation, val others: List<WorktreeLocation>) : AttachWorktreeDecision

    /** Only missing work trees hold the branch; prune their stale registrations, then create. */
    data class PruneThenCreate(val branchName: String) : AttachWorktreeDecision

    /** The current window is a pull request work tree whose own branch must stay here. */
    data object PullRequestWorktreeBranch : AttachWorktreeDecision
}

/**
 * Decides how to attach [ref] to a work tree from the structural branch/worktree state.
 *
 * A branch held by present work trees opens one of those work trees. A branch held only by missing work trees is
 * created after a prune. A branch checked out in this window is moved away first, unless this is the pull request
 * branch of a PR work tree window.
 */
fun attachWorktreeDecision(ref: GitRefEntry, states: Map<String, BranchWorktreeState>, currentWorktree: CurrentWorktreeInfo?): AttachWorktreeDecision {
    return when (val state = states[ref.shortName]) {
        is BranchWorktreeState.LockedByOtherWorktree -> {
            val present = state.worktrees.filter { worktree -> !worktree.isMissing }
            if (present.isEmpty()) {
                AttachWorktreeDecision.PruneThenCreate(branchName = ref.shortName)
            } else {
                AttachWorktreeDecision.OpenExisting(
                    branchName = ref.shortName,
                    worktree = present.first(),
                    others = present.drop(n = 1)
                )
            }
        }
        is BranchWorktreeState.CheckedOutHereAndElsewhere -> {
            val present = state.others.filter { worktree -> !worktree.isMissing }
            if (present.isNotEmpty()) {
                AttachWorktreeDecision.OpenExisting(
                    branchName = ref.shortName,
                    worktree = present.first(),
                    others = present.drop(n = 1)
                )
            } else if (ref.isHead) {
                currentCheckoutDecision(ref = ref, currentWorktree = currentWorktree)
            } else {
                AttachWorktreeDecision.Create(branchName = ref.shortName)
            }
        }
        BranchWorktreeState.CheckedOutHereOnly -> {
            currentCheckoutDecision(ref = ref, currentWorktree = currentWorktree)
        }
        BranchWorktreeState.NotCheckedOut,
        null -> {
            if (ref.isHead) {
                currentCheckoutDecision(ref = ref, currentWorktree = currentWorktree)
            } else {
                AttachWorktreeDecision.Create(branchName = ref.shortName)
            }
        }
    }
}

private fun currentCheckoutDecision(ref: GitRefEntry, currentWorktree: CurrentWorktreeInfo?): AttachWorktreeDecision {
    return if (currentWorktree?.pullRequestId != null) {
        AttachWorktreeDecision.PullRequestWorktreeBranch
    } else {
        AttachWorktreeDecision.FreeCurrentCheckoutThenCreate(branchName = ref.shortName)
    }
}

/** True when the local branch row can offer "Attach to Work Tree" right now. */
fun worktreeAttachEnabled(ref: GitRefEntry, state: GitViewUiState): Boolean {
    return ref.kind == GitRefKind.LOCAL &&
        state.operationState == GitOperationState.NONE &&
        !state.worktreeAttachInProgress &&
        !state.worktreeDetachInProgress &&
        !state.branchDeletionInProgress &&
        !state.branchCheckoutInProgress &&
        !state.branchRenameInProgress &&
        attachWorktreeDecision(
            ref = ref,
            states = state.branchWorktreeStates,
            currentWorktree = state.currentWorktree
        ) != AttachWorktreeDecision.PullRequestWorktreeBranch
}

/** Where this window moves before the attached branch is checked out in a new work tree. */
sealed interface FreeCheckoutTarget {
    /** Check out an available main branch. */
    data class Branch(val name: String) : FreeCheckoutTarget

    /** Leave the branch on a detached HEAD because no main branch is available. */
    data object Detach : FreeCheckoutTarget
}

/**
 * Chooses an available `main` first, then `master`, to free this window's current checkout.
 *
 * Main branches held by another work tree are skipped, as is the branch being attached. When neither main branch is
 * usable, the target is a detached HEAD.
 */
fun freeCheckoutTarget(branchName: String, refs: List<GitRefEntry>, states: Map<String, BranchWorktreeState>): FreeCheckoutTarget {
    fun available(name: String): Boolean {
        val branch = refs.firstOrNull { ref ->
            ref.kind == GitRefKind.LOCAL && ref.shortName == name && ref.shortName != branchName
        } ?: return false
        return when (states[branch.shortName]) {
            is BranchWorktreeState.LockedByOtherWorktree,
            is BranchWorktreeState.CheckedOutHereAndElsewhere -> false
            BranchWorktreeState.CheckedOutHereOnly,
            BranchWorktreeState.NotCheckedOut,
            null -> true
        }
    }

    for (candidate in MainBranchChooser.CANDIDATE_NAMES) {
        if (available(name = candidate)) {
            return FreeCheckoutTarget.Branch(name = candidate)
        }
    }
    return FreeCheckoutTarget.Detach
}

/** Everything the view model needs to attach [branchName] to a new work tree after the dialog was confirmed. */
data class AttachWorktreeRequest(
    /** The local branch to check out in the new work tree. */
    val branchName: String,
    /** The work tree name the user confirmed. */
    val worktreeName: String,
    /** The folder of the new work tree. */
    val worktreePath: Path,
    /** The root that holds all work trees (`<projectsDirectory>/.worktrees`). */
    val workTreeDirectory: Path,
    /** The main checkout that git runs in to add the work tree. */
    val sourceCheckoutRoot: Path,
    /** Where this window moves first, or null when this window does not hold the branch. */
    val freeCurrentCheckout: FreeCheckoutTarget?,
    /** True when stale work tree registrations must be pruned before the add. */
    val pruneFirst: Boolean,
    /** What to do with a leftover file or folder at [worktreePath]. */
    val leftoverAction: LeftoverAction
)