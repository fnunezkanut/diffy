package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.WorktreeEntry
import com.github.fnunezkanut.bbcloud.git.view.BranchMergeState
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefKind

/** The remote branch that "Delete remote branch" removes, for example `origin` and `feature-x` (shown as `origin/feature-x`). */
data class RemoteBranchTarget(val remote: String, val branch: String) {
    val label: String
        get() = "$remote/$branch"
}

/** What the Delete Branch dialog returns on OK. */
data class BranchDeletionChoice(val force: Boolean, val deleteRemote: Boolean)

/**
 * One confirmed branch deletion. [remoteBranch] is null when the remote branch must stay. [pruneWorktreesFirst] runs
 * `git worktree prune` before the delete, because a missing worktree still holds its branch until it is pruned.
 */
data class BranchDeletionRequest(val branchName: String, val force: Boolean, val remoteBranch: RemoteBranchTarget?, val pruneWorktreesFirst: Boolean)

/**
 * True when the Delete Branch menu item is offered for [ref]: a local branch that is not the checked-out branch and that
 * no existing worktree has checked out. Git refuses to delete a branch that a worktree has checked out. A branch that only a
 * missing (prunable) worktree holds is deletable, because pruning forgets that worktree first (see [needsWorktreePrune]).
 */
fun branchDeletable(ref: GitRefEntry, worktrees: List<WorktreeEntry>): Boolean {
    if (ref.kind != GitRefKind.LOCAL || ref.isHead) {
        return false
    }
    return worktrees.none { entry -> !entry.isBare && !entry.isPrunable && entry.branchName == ref.shortName }
}

/** True when a missing (prunable) worktree holds [ref], so `git worktree prune` has to run before the branch can be deleted. */
fun needsWorktreePrune(ref: GitRefEntry, worktrees: List<WorktreeEntry>): Boolean {
    return worktrees.any { entry -> !entry.isBare && entry.isPrunable && entry.branchName == ref.shortName }
}

/**
 * The remote branch that is the tracking branch of [ref], or null when there is none: no upstream, an upstream that was
 * deleted on the remote, or an upstream that is not listed in [refs]. A same-name branch on a remote is never used.
 */
fun remoteBranchToDelete(ref: GitRefEntry, refs: List<GitRefEntry>): RemoteBranchTarget? {
    val upstream = ref.upstream
    if (upstream == null || ref.upstreamGone) {
        return null
    }
    val remoteRef = refs.firstOrNull { candidate -> candidate.kind == GitRefKind.REMOTE && candidate.shortName == upstream }
    val remote = remoteRef?.remote ?: return null
    return RemoteBranchTarget(remote = remote, branch = remoteRef.shortName.removePrefix(prefix = "$remote/"))
}

/**
 * What `git branch -d` checks [ref] against: its upstream when that is listed (a remote or a local branch), otherwise `HEAD`.
 */
fun mergeCheckTarget(ref: GitRefEntry, refs: List<GitRefEntry>): String {
    val upstream = ref.upstream
    if (upstream == null || ref.upstreamGone) {
        return HEAD_TARGET
    }
    val listed = refs.any { candidate -> candidate.kind != GitRefKind.TAG && candidate.shortName == upstream }
    return if (listed) upstream else HEAD_TARGET
}

/** A merged branch has nothing to force, so the Force delete checkbox is greyed out. */
fun forceDeleteEnabled(mergeState: BranchMergeState): Boolean {
    return mergeState != BranchMergeState.MERGED
}

/** OK is disabled while the branch is unmerged and Force delete is unticked: `git branch -d` would refuse. */
fun deleteConfirmEnabled(mergeState: BranchMergeState, force: Boolean): Boolean {
    return mergeState != BranchMergeState.UNMERGED || force
}

/** A greyed-out Force delete checkbox never sends `-D`. */
fun effectiveForce(mergeState: BranchMergeState, force: Boolean): Boolean {
    return force && forceDeleteEnabled(mergeState = mergeState)
}

private const val HEAD_TARGET = "HEAD"