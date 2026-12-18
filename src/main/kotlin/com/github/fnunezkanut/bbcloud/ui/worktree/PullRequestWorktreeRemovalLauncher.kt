package com.github.fnunezkanut.bbcloud.ui.worktree

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.config.DiffyConfigurationService
import com.github.fnunezkanut.bbcloud.git.view.BranchWorktreeIndicator
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.EDT
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.MessageDialogBuilder
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.text.StringUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.file.Path
import kotlin.coroutines.cancellation.CancellationException

/** When a caller asks for the shared confirmation before a PR work tree removal. */
internal enum class RemovalConfirmation {
    ALWAYS,
    ONLY_WHEN_LOSING_WORK
}

/**
 * The shared "remove a PR work tree" flow used by Visual Git, Watched Projects and Recent Projects. It pre-checks the
 * work tree, asks the one shared confirmation, then hands over to [DiffyPullRequestWorktreeRemovalService], which
 * removes it in the application scope with non-cancellable background progress. A `diffy/pr<N>` branch is deleted with
 * `-D` after the dialog warned about uncommitted changes and local-only commits; a non-alias branch is kept.
 *
 * It refuses while pruning or a bulk removal runs, or while the work tree is being opened or removed (the guard is
 * application wide). Notifications for every outcome are shown here.
 */
internal class PullRequestWorktreeRemovalLauncher(
    private val project: Project,
    private val configurationService: DiffyConfigurationService,
    private val coroutineScope: CoroutineScope,
    private val worktreeOpener: PullRequestWorktreeOpener,
    private val isPruneInProgress: () -> Boolean,
    private val checker: PullRequestWorktreeRemovalChecker = PullRequestWorktreeRemovalChecker.platform(),
    private val removalService: DiffyPullRequestWorktreeRemovalService = DiffyPullRequestWorktreeRemovalService.getInstance(),
    private val confirm: (Project, String) -> Boolean = ::confirmPullRequestWorktreeRemoval
) {
    /**
     * Starts the removal; call it on the EDT. [onFinished] runs on the EDT after the removal ended and the outcome was
     * reported, unless the project closed in the meantime.
     */
    fun remove(sourceCheckoutRoot: Path, worktreePath: Path, prNumber: Long, confirmation: RemovalConfirmation, onFinished: () -> Unit) {
        val normalizedWorktree = worktreePath.toAbsolutePath().normalize()
        if (isPruneInProgress()) {
            LOG.info("Cannot remove the work tree of PR #$prNumber: pruning is running")
            notify(
                project = project,
                contentKey = "workspace.watchedProjects.worktree.remove.pruneBusy",
                contentArgs = emptyArray(),
                type = NotificationType.WARNING
            )
            return
        }
        if (PullRequestWorktreeRemovalRegistry.isBulkRemovalInProgress()) {
            LOG.info("Cannot remove the work tree of PR #$prNumber: the removal of all PR work trees is running")
            notify(
                project = project,
                contentKey = "recentProjects.removeAllWorktrees.busy",
                contentArgs = emptyArray(),
                type = NotificationType.WARNING
            )
            return
        }
        if (normalizedWorktree in worktreeOpener.worktreesBeingOpened() ||
            PullRequestWorktreeRemovalRegistry.isRemoving(path = normalizedWorktree)
        ) {
            LOG.info("Cannot remove the work tree of PR #$prNumber: it is being opened or removed")
            notify(
                project = project,
                contentKey = "worktree.removePullRequest.inUse",
                contentArgs = arrayOf<Any>(prNumber),
                type = NotificationType.WARNING
            )
            return
        }
        val workTreeDirectory = configurationService.workTreeDirectoryOrNull()?.let { directory -> Path.of(directory) }
        val closesHostingWindow = isHostingWindow(worktreePath = normalizedWorktree)
        coroutineScope.launch {
            try {
                val check = withContext(Dispatchers.IO) {
                    checker.check(
                        sourceCheckoutRoot = sourceCheckoutRoot,
                        worktreePath = normalizedWorktree,
                        prNumber = prNumber,
                        closesHostingWindow = closesHostingWindow
                    )
                }
                val needsConfirmation = confirmation == RemovalConfirmation.ALWAYS || check.losesWork
                if (needsConfirmation) {
                    val confirmed = withContext(Dispatchers.EDT) {
                        confirm(project, pullRequestWorktreeRemovalMessage(check = check))
                    }
                    LOG.info("User ${if (confirmed) "confirmed" else "cancelled"} removal of the work tree of PR #$prNumber")
                    if (!confirmed) {
                        return@launch
                    }
                } else {
                    LOG.info("No confirmation needed to remove the clean work tree of PR #$prNumber")
                }
                val started = removalService.start(
                    hostingProject = project,
                    target = PullRequestWorktreeRemovalTarget(
                        prNumber = prNumber,
                        worktreePath = normalizedWorktree,
                        sourceCheckoutRoot = sourceCheckoutRoot,
                        workTreeDirectory = workTreeDirectory,
                        aliasBranch = check.aliasBranch
                    ),
                    closesHostingWindow = closesHostingWindow,
                    onFinished = { result -> finish(prNumber = prNumber, result = result, onFinished = onFinished) }
                )
                if (!started) {
                    withContext(Dispatchers.EDT) {
                        notify(
                            project = project,
                            contentKey = "worktree.removePullRequest.inUse",
                            contentArgs = arrayOf<Any>(prNumber),
                            type = NotificationType.WARNING
                        )
                    }
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                LOG.warn("Could not start removing the work tree of PR #$prNumber", exception)
                withContext(Dispatchers.EDT) {
                    notify(
                        project = project,
                        contentKey = "worktree.removePullRequest.failed",
                        contentArgs = arrayOf<Any>(prNumber),
                        type = NotificationType.ERROR
                    )
                }
            }
        }
    }

    private fun isHostingWindow(worktreePath: Path): Boolean {
        val basePath = project.basePath ?: return false
        val projectPath = try {
            Path.of(basePath)
        } catch (_: Exception) {
            return false
        }
        return BranchWorktreeIndicator.comparablePath(path = projectPath) ==
            BranchWorktreeIndicator.comparablePath(path = worktreePath)
    }

    /** Reports the outcome on the EDT. When the project has already closed there is no window to notify. */
    private fun finish(prNumber: Long, result: PullRequestWorktreeRemovalResult, onFinished: () -> Unit) {
        val notificationProject = project.takeUnless { candidate -> candidate.isDisposed || !candidate.isOpen }
        when (result) {
            is PullRequestWorktreeRemovalResult.Removed -> {
                LOG.info("Removed the work tree of PR #$prNumber; deleted branch=${result.deletedBranch != null}")
                if (result.deletedBranch != null) {
                    notify(
                        project = notificationProject,
                        contentKey = "worktree.removePullRequest.done",
                        contentArgs = arrayOf<Any>(prNumber, StringUtil.escapeXmlEntities(result.deletedBranch)),
                        type = NotificationType.INFORMATION
                    )
                } else {
                    notify(
                        project = notificationProject,
                        contentKey = "worktree.removePullRequest.doneNoBranch",
                        contentArgs = arrayOf<Any>(prNumber),
                        type = NotificationType.INFORMATION
                    )
                }
            }
            is PullRequestWorktreeRemovalResult.BranchNotDeleted -> {
                LOG.warn(
                    "Removed the work tree of PR #$prNumber but could not delete branch " +
                        "'${result.branchName}': ${result.output}"
                )
                notify(
                    project = notificationProject,
                    contentKey = "worktree.removePullRequest.branchFailed",
                    contentArgs = arrayOf<Any>(prNumber, StringUtil.escapeXmlEntities(result.branchName)),
                    type = NotificationType.WARNING
                )
            }
            is PullRequestWorktreeRemovalResult.FolderLeft -> {
                LOG.warn("Removed the work tree of PR #$prNumber but its folder is left: ${result.path}")
                notify(
                    project = notificationProject,
                    contentKey = "worktree.removePullRequest.folderLeft",
                    contentArgs = arrayOf<Any>(prNumber, StringUtil.escapeXmlEntities(result.path.toString())),
                    type = NotificationType.WARNING
                )
            }
            PullRequestWorktreeRemovalResult.CloseFailed -> {
                LOG.warn("Could not close the IDE window of PR #$prNumber, so its work tree was not removed")
                notify(
                    project = notificationProject,
                    contentKey = "worktree.removePullRequest.closeFailed",
                    contentArgs = arrayOf<Any>(prNumber),
                    type = NotificationType.WARNING
                )
            }
            is PullRequestWorktreeRemovalResult.RemovalFailed -> {
                LOG.warn("Could not remove the work tree of PR #$prNumber: ${result.output}", result.cause)
                notify(
                    project = notificationProject,
                    contentKey = "worktree.removePullRequest.failed",
                    contentArgs = arrayOf<Any>(prNumber),
                    type = NotificationType.ERROR
                )
            }
        }
        if (notificationProject != null) {
            onFinished()
        }
    }

    private fun notify(project: Project?, contentKey: String, contentArgs: Array<Any>, type: NotificationType) {
        NotificationGroupManager.getInstance()
            .getNotificationGroup(NOTIFICATION_GROUP_ID)
            .createNotification(
                title = "",
                content = DiffyBundle.message(contentKey, *contentArgs),
                type = type
            ).notify(project)
    }

    companion object {
        private val LOG = logger<PullRequestWorktreeRemovalLauncher>()
        private const val NOTIFICATION_GROUP_ID = "Diffy"
    }
}

/** The one "Remove PR Work Tree" confirmation, shared by all three views and the bulk flows. */
internal fun confirmPullRequestWorktreeRemoval(project: Project, message: String): Boolean {
    return MessageDialogBuilder.yesNo(
        title = DiffyBundle.message("worktree.removePullRequest.confirm.title"),
        message = message
    )
        .yesText(DiffyBundle.message("worktree.removePullRequest.confirm.yes"))
        .noText(Messages.getCancelButton())
        .asWarning()
        .ask(project)
}