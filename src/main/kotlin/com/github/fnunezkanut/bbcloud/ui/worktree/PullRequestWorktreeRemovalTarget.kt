package com.github.fnunezkanut.bbcloud.ui.worktree

import java.nio.file.Path

/** One confirmed PR work tree removal. [aliasBranch] is the `diffy/pr<N>...` branch read before the dialog, or null. */
internal data class PullRequestWorktreeRemovalTarget(
    val prNumber: Long,
    val worktreePath: Path,
    val sourceCheckoutRoot: Path,
    val workTreeDirectory: Path?,
    val aliasBranch: String?
)