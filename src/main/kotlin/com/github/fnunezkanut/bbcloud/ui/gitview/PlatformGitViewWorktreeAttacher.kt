package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.config.DiffyConfigurationService
import com.github.fnunezkanut.bbcloud.git.BranchWorktreeAddResult
import com.github.fnunezkanut.bbcloud.git.DiffyWorktreeService
import com.github.fnunezkanut.bbcloud.git.OpenProjectLocator
import com.github.fnunezkanut.bbcloud.git.OpenProjectLocatorImpl
import com.github.fnunezkanut.bbcloud.git.StashOutcome
import com.github.fnunezkanut.bbcloud.git.WorktreeRemovalResult
import com.github.fnunezkanut.bbcloud.ui.pullrequest.decline.IntelliJProjectCloser
import com.github.fnunezkanut.bbcloud.ui.pullrequest.decline.ProjectCloser
import com.github.fnunezkanut.bbcloud.ui.worktree.PullRequestWorktreeOpener
import com.intellij.openapi.diagnostic.logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Path

/**
 * The production [GitViewWorktreeAttacher]. It shares the "work tree being opened" registry of
 * [PullRequestWorktreeOpener], so the same folder is never added twice at once.
 */
internal class PlatformGitViewWorktreeAttacher(
    private val configurationService: () -> DiffyConfigurationService,
    private val worktreeService: () -> DiffyWorktreeService = { DiffyWorktreeService.getInstance() },
    private val worktreeOpener: () -> PullRequestWorktreeOpener = { PullRequestWorktreeOpener.getInstance() },
    private val openProjectLocator: OpenProjectLocator = OpenProjectLocatorImpl(),
    private val projectCloser: ProjectCloser = IntelliJProjectCloser()
) : GitViewWorktreeAttacher {
    override fun workTreeDirectory(): Path? {
        return configurationService().workTreeDirectoryOrNull()?.let { directory -> Path.of(directory) }
    }

    override suspend fun canMoveToTrash(path: Path): Boolean {
        return withContext(Dispatchers.IO) { worktreeService().canMoveToTrash(path = path) }
    }

    override suspend fun addWorktree(request: AttachWorktreeRequest): BranchWorktreeAddResult {
        val opener = worktreeOpener()
        if (!opener.tryBeginOpen(worktreePath = request.worktreePath)) {
            return BranchWorktreeAddResult.Failed(output = "already in progress")
        }
        try {
            return worktreeService().addBranchWorktree(
                sourceCheckoutRoot = request.sourceCheckoutRoot,
                worktreePath = request.worktreePath,
                workTreeDirectory = request.workTreeDirectory,
                branchName = request.branchName,
                leftoverAction = request.leftoverAction
            )
        } finally {
            opener.endOpen(worktreePath = request.worktreePath)
        }
    }

    override suspend fun openWorktreeWindow(displayName: String, worktreePath: Path): Boolean {
        val opener = worktreeOpener()
        return GitViewWorktreeWindowOpener.open(
            displayName = displayName,
            worktreePath = worktreePath,
            focusProject = { project -> opener.focusProject(project = project) }
        )
    }

    override suspend fun stashWorktreeChanges(worktreePath: Path, message: String): StashOutcome {
        return withContext(Dispatchers.IO) {
            worktreeService().stashWorktreeChanges(worktreePath = worktreePath, message = message)
        }
    }

    override suspend fun unlockWorktree(sourceCheckoutRoot: Path, worktreePath: Path): WorktreeRemovalResult {
        return withContext(Dispatchers.IO) {
            worktreeService().unlockWorktree(sourceCheckoutRoot = sourceCheckoutRoot, worktreePath = worktreePath)
        }
    }

    override suspend fun removeBranchWorktree(
        sourceCheckoutRoot: Path,
        worktreePath: Path,
        workTreeDirectory: Path,
        closeWindow: Boolean
    ): WorktreeRemovalResult {
        val opener = worktreeOpener()
        if (!opener.tryBeginOpen(worktreePath = worktreePath)) {
            return WorktreeRemovalResult.Failed(output = "work tree is already being opened")
        }
        try {
            val openProject = openProjectLocator.findOpenProjectForPath(path = worktreePath)
            if (openProject != null) {
                LOG.info("Closing the window of a work tree before detaching it: currentWindow=$closeWindow")
                if (!projectCloser.close(project = openProject)) {
                    LOG.warn("Could not close the work tree window before detaching it")
                    return WorktreeRemovalResult.Failed(output = WORKTREE_WINDOW_CLOSE_FAILED)
                }
            }
            return withContext(Dispatchers.IO) {
                worktreeService().removeBranchWorktree(
                    sourceCheckoutRoot = sourceCheckoutRoot,
                    worktreePath = worktreePath,
                    workTreeDirectory = workTreeDirectory
                )
            }
        } finally {
            opener.endOpen(worktreePath = worktreePath)
        }
    }

    companion object {
        private val LOG = logger<PlatformGitViewWorktreeAttacher>()
    }
}