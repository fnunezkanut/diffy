package com.github.fnunezkanut.bbcloud.ui.worktree

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.git.OpenProjectLocatorImpl
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.platform.ide.progress.TaskCancellation
import com.intellij.platform.ide.progress.withBackgroundProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException

/**
 * Runs a confirmed PR work tree removal in the application scope, so it survives the closing work tree window. The
 * status bar progress is non-cancellable and is hosted by another open window when the removed work tree is the
 * hosting window itself.
 */
@Service(Service.Level.APP)
internal class DiffyPullRequestWorktreeRemovalService(private val coroutineScope: CoroutineScope) {
    private val runner by lazy { PullRequestWorktreeRemovalRunner.platform() }

    /**
     * Starts [target] and returns at once. Returns false when a bulk removal runs or this work tree is already being
     * opened or removed; the caller keeps responsibility for its UI in that case.
     */
    fun start(
        hostingProject: Project,
        target: PullRequestWorktreeRemovalTarget,
        closesHostingWindow: Boolean,
        onFinished: (PullRequestWorktreeRemovalResult) -> Unit
    ): Boolean {
        if (PullRequestWorktreeRemovalRegistry.isBulkRemovalInProgress()) {
            return false
        }
        if (!PullRequestWorktreeRemovalRegistry.tryMarkRemoving(path = target.worktreePath)) {
            return false
        }
        LOG.info("Started removing the work tree of PR #${target.prNumber} in the background")
        coroutineScope.launch {
            try {
                val result = withContext(NonCancellable) {
                    removeWithProgress(
                        hostingProject = hostingProject,
                        target = target,
                        closesHostingWindow = closesHostingWindow
                    )
                }
                LOG.info(
                    "Finished removing the work tree of PR #${target.prNumber}: " +
                        "${result::class.simpleName}"
                )
                withContext(NonCancellable + Dispatchers.EDT) {
                    onFinished(result)
                }
            } catch (exception: CancellationException) {
                if (!currentCoroutineContext().isActive) {
                    LOG.info(
                        "Removing the work tree of PR #${target.prNumber} stopped because the IDE is closing " +
                            "or the plugin unloads"
                    )
                    throw exception
                }
                LOG.warn("Removing the work tree of PR #${target.prNumber} was cancelled unexpectedly", exception)
                withContext(NonCancellable + Dispatchers.EDT) {
                    onFinished(
                        PullRequestWorktreeRemovalResult.RemovalFailed(
                            output = exception.message.orEmpty(),
                            cause = exception
                        )
                    )
                }
            } catch (exception: Exception) {
                LOG.warn("Could not remove the work tree of PR #${target.prNumber}", exception)
                withContext(NonCancellable + Dispatchers.EDT) {
                    onFinished(
                        PullRequestWorktreeRemovalResult.RemovalFailed(
                            output = exception.message.orEmpty(),
                            cause = exception
                        )
                    )
                }
            } finally {
                PullRequestWorktreeRemovalRegistry.unmarkRemoving(path = target.worktreePath)
            }
        }
        return true
    }

    private suspend fun removeWithProgress(
        hostingProject: Project,
        target: PullRequestWorktreeRemovalTarget,
        closesHostingWindow: Boolean
    ): PullRequestWorktreeRemovalResult {
        val progressProject = if (closesHostingWindow) {
            OpenProjectLocatorImpl().findOpenProjectForPath(path = target.sourceCheckoutRoot)
        } else {
            hostingProject
        }
        if (progressProject == null) {
            return runner.run(target = target)
        }
        return withBackgroundProgress(
            project = progressProject,
            title = DiffyBundle.message("worktree.removePullRequest.progress", target.prNumber),
            cancellation = TaskCancellation.nonCancellable()
        ) {
            runner.run(target = target)
        }
    }

    companion object {
        private val LOG = logger<DiffyPullRequestWorktreeRemovalService>()

        fun getInstance(): DiffyPullRequestWorktreeRemovalService {
            return ApplicationManager.getApplication().service<DiffyPullRequestWorktreeRemovalService>()
        }
    }
}