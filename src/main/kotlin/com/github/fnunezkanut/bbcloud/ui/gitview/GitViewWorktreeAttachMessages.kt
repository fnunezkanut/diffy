package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.LeftoverRefusal

/**
 * User-facing texts the view model shows while and after attaching a branch to a work tree; supplied by
 * [GitViewRepositoryPane] from the bundle. Texts that take names receive the branch name first, then the work tree name.
 */
data class GitViewWorktreeAttachMessages(
    /** The background progress title; receives the branch name. */
    val progressTitle: (branchName: String) -> String,
    /** The branch was attached and this window is unchanged. */
    val attached: (branchName: String, worktreeName: String) -> String,
    /** The branch was attached after this window switched to the third argument. */
    val attachedAfterSwitch: (branchName: String, worktreeName: String, switchedTo: String) -> String,
    /** The branch was attached after this window moved to a detached HEAD. */
    val attachedAfterDetach: (branchName: String, worktreeName: String) -> String,
    /** This window holds the branch and its checkout has uncommitted work. */
    val dirty: (branchName: String) -> String,
    /** This window holds the branch and the status of its checkout could not be read. */
    val statusUnavailable: () -> String,
    /** Git reports the branch is checked out in another work tree. */
    val branchCheckedOutElsewhere: (branchName: String) -> String,
    /** The work tree name is already registered. */
    val pathAlreadyExists: (worktreeName: String) -> String,
    /** A leftover folder must not be removed for the given reason. */
    val leftoverNotRemovable: (reason: LeftoverRefusal, worktreeName: String) -> String,
    /** The user declined permanent deletion after the Trash failed. */
    val trashDeclined: () -> String,
    /** The work tree was created but its window could not be opened. */
    val openWindowFailed: (worktreeName: String) -> String,
    /** Any other failure; receives the last line of git or IO output. */
    val failed: (detail: String) -> String,
    /** The user cancelled the background task. */
    val cancelled: () -> String
) {
    companion object {
        val DEFAULT = GitViewWorktreeAttachMessages(
            progressTitle = { branch -> "attaching $branch to a work tree" },
            attached = { branch, worktree -> "attached $branch to $worktree" },
            attachedAfterSwitch = { branch, worktree, switchedTo -> "attached $branch to $worktree, switched to $switchedTo" },
            attachedAfterDetach = { branch, worktree -> "attached $branch to $worktree, detached HEAD" },
            dirty = { branch -> "$branch has uncommitted changes" },
            statusUnavailable = { "status unavailable" },
            branchCheckedOutElsewhere = { branch -> "$branch is checked out elsewhere" },
            pathAlreadyExists = { worktree -> "$worktree already exists" },
            leftoverNotRemovable = { reason, worktree -> "$worktree not removable: $reason" },
            trashDeclined = { "trash declined" },
            openWindowFailed = { worktree -> "could not open $worktree" },
            failed = { detail -> "failed: $detail" },
            cancelled = { "attach cancelled" }
        )
    }
}