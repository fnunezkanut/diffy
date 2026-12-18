package com.github.fnunezkanut.bbcloud.ui.worktree

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.git.DiffyWorktreeService
import com.github.fnunezkanut.bbcloud.git.PrWorktreeBranchNaming
import com.github.fnunezkanut.bbcloud.git.WorktreeEntry
import com.intellij.openapi.diagnostic.logger
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import kotlin.coroutines.cancellation.CancellationException

/** What the confirmation must mention for one PR work tree, read off the EDT just before the dialog. */
internal data class PullRequestWorktreeRemovalCheck(
    val prNumber: Long,
    val worktreePath: Path,
    val aliasBranch: String?,
    val keptBranch: String?,
    val hasUncommittedChanges: Boolean,
    val unpublishedCommitCount: Int,
    val isMissing: Boolean,
    val isGitLocked: Boolean,
    val closesHostingWindow: Boolean
) {
    /** True when removing loses uncommitted work or local-only commits. */
    val losesWork: Boolean
        get() {
            return hasUncommittedChanges || (aliasBranch != null && unpublishedCommitCount > 0)
        }
}

/** Reads the facts the removal confirmation needs. All git work runs off the EDT; an unreadable status is not dirty. */
internal class PullRequestWorktreeRemovalChecker(
    private val entry: suspend (sourceCheckoutRoot: Path, worktreePath: Path) -> WorktreeEntry?,
    private val hasUncommittedChanges: suspend (worktreePath: Path) -> Boolean,
    private val localOnlyCommitCount: suspend (sourceCheckoutRoot: Path, branchName: String) -> Int?,
    private val folderIsDirectory: (Path) -> Boolean
) {
    suspend fun check(sourceCheckoutRoot: Path, worktreePath: Path, prNumber: Long, closesHostingWindow: Boolean): PullRequestWorktreeRemovalCheck {
        val worktree = entry(sourceCheckoutRoot, worktreePath)
        val folderExists = folderIsDirectory(worktreePath)
        if (worktree == null) {
            return PullRequestWorktreeRemovalCheck(
                prNumber = prNumber,
                worktreePath = worktreePath,
                aliasBranch = null,
                keptBranch = null,
                hasUncommittedChanges = false,
                unpublishedCommitCount = 0,
                isMissing = !folderExists,
                isGitLocked = false,
                closesHostingWindow = closesHostingWindow
            )
        }

        val branch = worktree.branchName
        val isAlias = branch != null && PrWorktreeBranchNaming.isAliasFor(prNumber = prNumber, branchName = branch)
        val aliasBranch = branch?.takeIf { isAlias }
        val keptBranch = branch?.takeUnless { isAlias }
        val hasChanges = if (folderExists) {
            try {
                hasUncommittedChanges(worktreePath)
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                LOG.debug("Could not read the status of a work tree before removing it", exception)
                false
            }
        } else {
            false
        }
        val unpublished = if (aliasBranch != null) {
            localOnlyCommitCount(sourceCheckoutRoot, aliasBranch) ?: 0
        } else {
            0
        }
        return PullRequestWorktreeRemovalCheck(
            prNumber = prNumber,
            worktreePath = worktreePath,
            aliasBranch = aliasBranch,
            keptBranch = keptBranch,
            hasUncommittedChanges = hasChanges,
            unpublishedCommitCount = unpublished,
            isMissing = worktree.isPrunable || !folderExists,
            isGitLocked = worktree.isLocked,
            closesHostingWindow = closesHostingWindow
        )
    }

    companion object {
        private val LOG = logger<PullRequestWorktreeRemovalChecker>()

        internal fun platform(): PullRequestWorktreeRemovalChecker {
            val worktreeService = DiffyWorktreeService.getInstance()
            return PullRequestWorktreeRemovalChecker(
                entry = worktreeService::worktreeEntry,
                hasUncommittedChanges = worktreeService::hasUncommittedChanges,
                localOnlyCommitCount = worktreeService::localOnlyCommitCount,
                folderIsDirectory = { path -> Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) }
            )
        }
    }
}

/** The plain-text body of the single-removal confirmation, including only the warnings that apply. */
internal fun pullRequestWorktreeRemovalMessage(check: PullRequestWorktreeRemovalCheck): String {
    return buildList {
        add(
            DiffyBundle.message(
                "worktree.removePullRequest.confirm.message",
                check.prNumber,
                check.worktreePath.toString()
            )
        )
        if (check.isMissing) {
            add(DiffyBundle.message("worktree.removePullRequest.confirm.missing"))
        }
        if (check.aliasBranch != null) {
            add(DiffyBundle.message("worktree.removePullRequest.confirm.branch", check.aliasBranch))
        } else if (check.keptBranch != null) {
            add(DiffyBundle.message("worktree.removePullRequest.confirm.branchKept", check.keptBranch))
        }
        if (check.hasUncommittedChanges) {
            add(DiffyBundle.message("worktree.removePullRequest.confirm.uncommitted"))
        }
        if (check.aliasBranch != null && check.unpublishedCommitCount > 0) {
            add(
                DiffyBundle.message(
                    "worktree.removePullRequest.confirm.unpublished",
                    check.unpublishedCommitCount,
                    check.aliasBranch
                )
            )
        }
        if (check.isGitLocked) {
            add(DiffyBundle.message("worktree.removePullRequest.confirm.locked"))
        }
        if (check.closesHostingWindow) {
            add(DiffyBundle.message("worktree.removePullRequest.confirm.currentWindow"))
        }
    }.joinToString(separator = "\n\n")
}

/** The warning lines of a bulk removal, at most [limit] plus a final "and N more" line when anything was cut. */
internal fun bulkRemovalWarningLines(checks: List<PullRequestWorktreeRemovalCheck>, limit: Int = 10): List<String> {
    val lines = buildList {
        checks.filter { check -> check.losesWork }.forEach { check ->
            if (check.hasUncommittedChanges) {
                add(DiffyBundle.message("worktree.removePullRequest.bulk.warningUncommitted", check.prNumber))
            }
            if (check.aliasBranch != null && check.unpublishedCommitCount > 0) {
                add(
                    DiffyBundle.message(
                        "worktree.removePullRequest.bulk.warningUnpublished",
                        check.prNumber,
                        check.unpublishedCommitCount,
                        check.aliasBranch
                    )
                )
            }
        }
    }
    if (lines.size <= limit) {
        return lines
    }
    return lines.take(n = limit) + DiffyBundle.message(
        "worktree.removePullRequest.bulk.warningMore",
        lines.size - limit
    )
}