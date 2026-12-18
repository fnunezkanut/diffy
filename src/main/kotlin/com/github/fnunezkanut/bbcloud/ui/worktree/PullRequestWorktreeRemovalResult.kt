package com.github.fnunezkanut.bbcloud.ui.worktree

import java.nio.file.Path

/** The outcome of removing one PR work tree through [PullRequestWorktreeRemovalRunner]. */
internal sealed interface PullRequestWorktreeRemovalResult {
    data class Removed(val deletedBranch: String?) : PullRequestWorktreeRemovalResult

    data class BranchNotDeleted(val branchName: String, val output: String) : PullRequestWorktreeRemovalResult

    data class FolderLeft(val path: Path, val deletedBranch: String?) : PullRequestWorktreeRemovalResult

    data object CloseFailed : PullRequestWorktreeRemovalResult

    data class RemovalFailed(val output: String, val cause: Throwable?) : PullRequestWorktreeRemovalResult
}