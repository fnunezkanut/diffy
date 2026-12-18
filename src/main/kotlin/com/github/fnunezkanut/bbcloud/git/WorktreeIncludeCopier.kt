package com.github.fnunezkanut.bbcloud.git

import com.intellij.openapi.project.Project
import java.nio.file.Path

/**
 * Copies the local files that the `.worktreeinclude` file of [sourceCheckoutRoot] matches into [worktreePath].
 *
 * Implementations are best effort: [copy] never throws, except for [kotlin.coroutines.cancellation.CancellationException].
 */
fun interface WorktreeIncludeCopier {
    suspend fun copy(project: Project, sourceCheckoutRoot: Path, worktreePath: Path): WorktreeIncludeCopyResult
}

/** The outcome of a best-effort `.worktreeinclude` copy. */
sealed interface WorktreeIncludeCopyResult {
    /** The copy ran. [fileCount] is zero when there is no `.worktreeinclude` or no match. */
    data class Copied(val fileCount: Int) : WorktreeIncludeCopyResult

    /** The platform copy API is missing or has changed, so the copy was skipped. */
    data object Unavailable : WorktreeIncludeCopyResult

    /** The copy failed unexpectedly. The caller decides how to report [cause]. */
    data class Failed(val cause: Throwable) : WorktreeIncludeCopyResult
}