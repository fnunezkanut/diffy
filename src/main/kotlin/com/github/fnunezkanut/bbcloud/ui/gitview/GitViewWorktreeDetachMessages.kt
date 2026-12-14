package com.github.fnunezkanut.bbcloud.ui.gitview

/**
 * User-facing texts the view model shows while and after detaching a branch from its work trees; supplied by
 * [GitViewRepositoryPane] from the bundle. [detached] and [detachedWithStash] receive the branch name and the
 * comma-separated work tree names.
 */
data class GitViewWorktreeDetachMessages(
    /** The background progress title; receives the branch name. */
    val progressTitle: (branchName: String) -> String,
    /** The work trees were removed and no changes needed stashing. */
    val detached: (branchName: String, worktreeNames: String) -> String,
    /** The work trees were removed after uncommitted changes were stashed. */
    val detachedWithStash: (branchName: String, worktreeNames: String) -> String,
    /** Every holder was already missing, so only the stale registrations were pruned. */
    val pruned: (branchName: String) -> String,
    /** Any failure; receives the last line of git output or the close failure reason. */
    val failed: (detail: String) -> String,
    /** The user cancelled the background task. */
    val cancelled: () -> String,
    /** The title of the balloon used when this window closes and no banner can show the result. */
    val notificationTitle: () -> String
) {
    companion object {
        val DEFAULT = GitViewWorktreeDetachMessages(
            progressTitle = { branch -> "detaching $branch from its work tree" },
            detached = { branch, worktrees -> "detached $branch from $worktrees" },
            detachedWithStash = { branch, worktrees -> "detached $branch from $worktrees; uncommitted changes were stashed" },
            pruned = { branch -> "removed the stale work tree registration of $branch" },
            failed = { detail -> "failed: $detail" },
            cancelled = { "detach cancelled" },
            notificationTitle = { "Detach from Work Tree" }
        )
    }
}