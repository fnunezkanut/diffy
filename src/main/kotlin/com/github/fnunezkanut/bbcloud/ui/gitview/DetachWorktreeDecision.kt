package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.view.BranchWorktreeState
import com.github.fnunezkanut.bbcloud.git.view.CurrentWorktreeInfo
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefKind
import com.github.fnunezkanut.bbcloud.git.view.WorktreeLocation
import java.nio.file.Path

/** What the "Detach from Work Tree" action should do for a local branch. */
sealed interface DetachWorktreeDecision {
    /** At least one linked work tree is present; remove all of them after one confirmation. */
    data class Remove(val branchName: String, val worktrees: List<WorktreeLocation>) : DetachWorktreeDecision

    /** Every linked work tree holding the branch is already missing, so only its stale registrations need pruning. */
    data class PruneOnly(val branchName: String, val worktrees: List<WorktreeLocation>) : DetachWorktreeDecision

    /** No linked work tree holds the branch, so the menu item stays "Attach to Work Tree". */
    data object NotApplicable : DetachWorktreeDecision
}

/**
 * Finds the linked work trees that hold [ref], including pull request work trees and missing (prunable) registrations.
 * The main work tree is never detached. When this window is itself a linked work tree holding the branch, it is part
 * of the result, so the action can close this window before removing the folder.
 */
fun detachWorktreeDecision(ref: GitRefEntry, states: Map<String, BranchWorktreeState>, currentWorktree: CurrentWorktreeInfo?): DetachWorktreeDecision {
    if (ref.kind != GitRefKind.LOCAL) {
        return DetachWorktreeDecision.NotApplicable
    }
    val state = states[ref.shortName]
    val currentLocation = currentLinkedWorktreeLocation(currentWorktree = currentWorktree)
    val candidates = when (state) {
        is BranchWorktreeState.LockedByOtherWorktree -> state.worktrees
        is BranchWorktreeState.CheckedOutHereAndElsewhere -> listOfNotNull(currentLocation) + state.others
        BranchWorktreeState.CheckedOutHereOnly -> listOfNotNull(currentLocation)
        BranchWorktreeState.NotCheckedOut,
        null -> emptyList()
    }
    val linked = candidates
        .filter { worktree -> !worktree.isMainWorktree }
        .distinctBy { worktree -> worktree.path.toAbsolutePath().normalize() }
    return when {
        linked.isEmpty() -> {
            DetachWorktreeDecision.NotApplicable
        }
        linked.all { worktree -> worktree.isMissing } -> {
            DetachWorktreeDecision.PruneOnly(
                branchName = ref.shortName,
                worktrees = linked
            )
        }
        else -> {
            DetachWorktreeDecision.Remove(branchName = ref.shortName, worktrees = linked)
        }
    }
}

/** True when the local branch row should show "Detach from Work Tree" instead of "Attach to Work Tree". */
fun branchShowsDetach(ref: GitRefEntry, state: GitViewUiState): Boolean {
    if (ref.kind != GitRefKind.LOCAL) {
        return false
    }
    return detachWorktreeDecision(
        ref = ref,
        states = state.branchWorktreeStates,
        currentWorktree = state.currentWorktree
    ) != DetachWorktreeDecision.NotApplicable
}

/** True when the local branch row can detach its work tree right now. */
fun worktreeDetachEnabled(ref: GitRefEntry, state: GitViewUiState): Boolean {
    return ref.kind == GitRefKind.LOCAL &&
        state.operationState == GitOperationState.NONE &&
        !state.worktreeAttachInProgress &&
        !state.worktreeDetachInProgress &&
        !state.branchCheckoutInProgress &&
        !state.branchDeletionInProgress &&
        !state.branchRenameInProgress &&
        !state.remoteBranchDeletionInProgress &&
        !state.pushInProgress &&
        !state.tagCreationInProgress &&
        !state.tagDeletionInProgress &&
        !state.pruneInProgress &&
        branchShowsDetach(ref = ref, state = state)
}

private fun currentLinkedWorktreeLocation(currentWorktree: CurrentWorktreeInfo?): WorktreeLocation? {
    if (currentWorktree == null || !currentWorktree.isLinkedWorktree || currentWorktree.worktreePath == null) {
        return null
    }
    return WorktreeLocation(
        path = currentWorktree.worktreePath,
        isMainWorktree = false,
        pullRequestId = currentWorktree.pullRequestId,
        isMissing = false,
        isGitLocked = currentWorktree.isGitLocked
    )
}

/** True when [first] and [second] point at the same file, allowing nulls. */
fun sameWorktreePath(first: Path?, second: Path?): Boolean {
    if (first == null || second == null) {
        return false
    }
    return first.toAbsolutePath().normalize() == second.toAbsolutePath().normalize()
}

/** Everything the view model needs to detach a branch from its work trees after the dialog was confirmed. */
data class DetachWorktreeRequest(
    /** The local branch that stays in the repository. */
    val branchName: String,
    /** Every linked work tree that holds the branch, including missing registrations. */
    val worktrees: List<WorktreeLocation>,
    /** The configured work tree root (`<projectsDirectory>/.worktrees`). */
    val workTreeDirectory: Path,
    /** The main checkout that git runs in to remove the work trees. */
    val sourceCheckoutRoot: Path,
    /** The work tree folder this window is open in, when it is a linked work tree. */
    val currentWorktreePath: Path?,
    /** True when one of the removed work trees is the one this window is open in. */
    val closesCurrentWindow: Boolean,
    /** True when every holder is missing; only `git worktree prune` runs and no confirmation is shown. */
    val pruneOnly: Boolean,
    /** The message passed to `git stash push -m` before a present work tree is removed. */
    val stashMessage: String = detachStashMessage(branchName = branchName)
)

/** The deterministic stash message shown in the confirmation and used before removing a work tree. */
fun detachStashMessage(branchName: String): String {
    return "diffy: before detaching $branchName from its work tree"
}