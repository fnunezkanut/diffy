package com.github.fnunezkanut.bbcloud.ui.worktree

import com.github.fnunezkanut.bbcloud.git.DiffyWorktreeService
import com.github.fnunezkanut.bbcloud.git.OpenProjectLocator
import com.github.fnunezkanut.bbcloud.git.OpenProjectLocatorImpl
import com.github.fnunezkanut.bbcloud.git.PrWorktreeBranchNaming
import com.github.fnunezkanut.bbcloud.git.PullRequestBranchCleanup
import com.github.fnunezkanut.bbcloud.git.WorktreeRemovalResult
import com.github.fnunezkanut.bbcloud.ui.pullrequest.decline.IntelliJProjectCloser
import com.github.fnunezkanut.bbcloud.ui.pullrequest.decline.ProjectCloser
import com.intellij.openapi.diagnostic.logger
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import kotlin.coroutines.cancellation.CancellationException

/**
 * The single-work-tree removal sequence: close the IDE window on the work tree, remove it, delete a leftover PR-layout
 * folder when one is left, then delete its `diffy/pr<N>` branch. `git worktree prune` is part of
 * [DiffyWorktreeService.removeLinkedWorktreeForCleanup]. Platform-free seams keep the order and edge cases testable.
 */
internal class PullRequestWorktreeRemovalRunner(
    private val openProjectLocator: OpenProjectLocator,
    private val projectCloser: ProjectCloser,
    private val removeWorktree: suspend (sourceCheckoutRoot: Path, worktreePath: Path, workTreeDirectory: Path?) -> WorktreeRemovalResult,
    private val deleteLeftoverFolder: suspend (worktreePath: Path, workTreeDirectory: Path) -> WorktreeRemovalResult,
    private val deleteBranch: suspend (sourceCheckoutRoot: Path, prNumber: Long, branchName: String) -> PullRequestBranchCleanup,
    private val currentBranch: suspend (sourceCheckoutRoot: Path, worktreePath: Path) -> String?,
    private val folderExists: (Path) -> Boolean
) {
    suspend fun run(target: PullRequestWorktreeRemovalTarget): PullRequestWorktreeRemovalResult {
        return try {
            val liveBranch = currentBranch(target.sourceCheckoutRoot, target.worktreePath)
            val branch = if (liveBranch != null) {
                liveBranch.takeIf { name ->
                    PrWorktreeBranchNaming.isAliasFor(prNumber = target.prNumber, branchName = name)
                }
            } else {
                target.aliasBranch
            }

            val openProject = openProjectLocator.findOpenProjectForPath(path = target.worktreePath)
            if (openProject != null && !projectCloser.close(project = openProject)) {
                return PullRequestWorktreeRemovalResult.CloseFailed
            }

            when (val removed = removeWorktree(target.sourceCheckoutRoot, target.worktreePath, target.workTreeDirectory)) {
                WorktreeRemovalResult.Success -> {}
                is WorktreeRemovalResult.Failed -> {
                    return PullRequestWorktreeRemovalResult.RemovalFailed(
                        output = removed.output,
                        cause = removed.cause
                    )
                }
            }

            if (target.workTreeDirectory != null && folderExists(target.worktreePath)) {
                deleteLeftoverFolder(target.worktreePath, target.workTreeDirectory)
            }

            var deletedBranch: String? = null
            var branchNotDeleted: PullRequestWorktreeRemovalResult.BranchNotDeleted? = null
            if (branch != null) {
                when (val cleanup = deleteBranch(target.sourceCheckoutRoot, target.prNumber, branch)) {
                    PullRequestBranchCleanup.AlreadyGone,
                    is PullRequestBranchCleanup.Deleted -> {
                        deletedBranch = branch
                    }
                    is PullRequestBranchCleanup.Failed -> {
                        branchNotDeleted = PullRequestWorktreeRemovalResult.BranchNotDeleted(
                            branchName = branch,
                            output = cleanup.output
                        )
                    }
                    PullRequestBranchCleanup.CheckedOutElsewhere,
                    PullRequestBranchCleanup.NotAlias -> {
                        LOG.debug("Did not delete local branch '$branch' after removing PR #${target.prNumber}: $cleanup")
                        branchNotDeleted = PullRequestWorktreeRemovalResult.BranchNotDeleted(
                            branchName = branch,
                            output = ""
                        )
                    }
                    is PullRequestBranchCleanup.KeptUnpublished,
                    is PullRequestBranchCleanup.KeptUnverified -> {
                        LOG.debug("Unexpected conservative branch cleanup result while removing PR #${target.prNumber}: $cleanup")
                        branchNotDeleted = PullRequestWorktreeRemovalResult.BranchNotDeleted(
                            branchName = branch,
                            output = ""
                        )
                    }
                }
            }

            if (folderExists(target.worktreePath)) {
                PullRequestWorktreeRemovalResult.FolderLeft(
                    path = target.worktreePath,
                    deletedBranch = deletedBranch
                )
            } else {
                branchNotDeleted ?: PullRequestWorktreeRemovalResult.Removed(deletedBranch = deletedBranch)
            }
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            PullRequestWorktreeRemovalResult.RemovalFailed(
                output = exception.message.orEmpty(),
                cause = exception
            )
        }
    }

    companion object {
        private val LOG = logger<PullRequestWorktreeRemovalRunner>()

        internal fun platform(): PullRequestWorktreeRemovalRunner {
            val worktreeService = DiffyWorktreeService.getInstance()
            return PullRequestWorktreeRemovalRunner(
                openProjectLocator = OpenProjectLocatorImpl(),
                projectCloser = IntelliJProjectCloser(),
                removeWorktree = worktreeService::removeLinkedWorktreeForCleanup,
                deleteLeftoverFolder = worktreeService::deleteOrphanWorktreeFolder,
                deleteBranch = worktreeService::deletePullRequestBranch,
                currentBranch = worktreeService::worktreeBranch,
                folderExists = { path -> Files.exists(path, LinkOption.NOFOLLOW_LINKS) }
            )
        }
    }
}