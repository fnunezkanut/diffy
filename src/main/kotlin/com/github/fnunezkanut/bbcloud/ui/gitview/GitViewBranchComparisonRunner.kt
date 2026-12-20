package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.git.view.GitViewDataSource
import com.github.fnunezkanut.bbcloud.git.view.GitViewResult
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.platform.ide.progress.TaskCancellation
import com.intellij.platform.ide.progress.withBackgroundProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Runs one Visual Git comparison of a branch tip or a commit with the main branch, and refreshes it.
 *
 * This lives outside [GitViewRepositoryPane] so the Branch Comparison tool window can keep it: a refresh still works
 * after the `visual.git` tab is closed or another repository is selected. [compare] resolves the main branch from
 * Bitbucket, or from the first-parent merge history of the local refs, then:
 * [CompareWithMainMode.SINCE_BRANCHING] diffs the merge-base against the target and
 * [CompareWithMainMode.WITH_MAIN_TIP] the main tip against the target.
 */
internal class GitViewBranchComparisonRunner(
    private val project: Project,
    private val dataSource: GitViewDataSource,
    private val mainBranchResolver: GitViewMainBranchResolver,
    private val opener: GitViewCompareWithMainOpener
) {
    private val running = AtomicBoolean(false)

    /**
     * Runs the comparison in the caller's coroutine and shows the result in the Branch Comparison tool window. A
     * second call while one is running is skipped.
     */
    suspend fun compare(target: CompareWithMainTarget, mode: CompareWithMainMode) {
        if (!running.compareAndSet(false, true)) {
            LOG.info("Compare with main skipped: a comparison is already running")
            return
        }
        try {
            withBackgroundProgress(
                project,
                DiffyBundle.message("gitView.compareMain.progress"),
                TaskCancellation.cancellable()
            ) {
                runComparison(target = target, mode = mode)
            }
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            LOG.warn("Compare with main failed in Visual Git", exception)
            showCompareWithMainNotification(
                message = DiffyBundle.message("gitView.compareMain.error.gitFailed"),
                type = NotificationType.WARNING
            )
        } finally {
            running.set(false)
        }
    }

    /**
     * Re-reads the current tip of the target branch and runs [compare] again. A commit target is immutable. A branch
     * that no longer exists, or a comparison that now has nothing to show, only reports through a notification.
     */
    suspend fun refresh(target: CompareWithMainTarget, mode: CompareWithMainMode) {
        val remoteNames = when (val result = dataSource.loadRemoteNames()) {
            is GitViewResult.Failure -> {
                LOG.info("Refresh branch comparison failed to load the remotes: ${result.message}")
                showCompareWithMainNotification(
                    message = DiffyBundle.message("gitView.compareMain.error.gitFailed"),
                    type = NotificationType.WARNING
                )
                return
            }
            is GitViewResult.Success -> {
                result.value
            }
        }
        val refs = when (val result = dataSource.loadRefs(remoteNames = remoteNames)) {
            is GitViewResult.Failure -> {
                LOG.info("Refresh branch comparison failed to load the refs: ${result.message}")
                showCompareWithMainNotification(
                    message = DiffyBundle.message("gitView.compareMain.error.gitFailed"),
                    type = NotificationType.WARNING
                )
                return
            }
            is GitViewResult.Success -> {
                result.value
            }
        }
        val refreshed = refreshedCompareTarget(target = target, refs = refs)
        if (refreshed == null) {
            LOG.info("Refresh branch comparison found no ref for the target: kind=${target.kind}")
            showCompareWithMainNotification(
                message = DiffyBundle.message("gitView.compareMain.info.targetGone", target.label),
                type = NotificationType.INFORMATION
            )
            return
        }
        LOG.debug("Refreshing the branch comparison: kind=${target.kind}, tipChanged=${refreshed.commitHash != target.commitHash}")
        compare(target = refreshed, mode = mode)
    }

    private suspend fun runComparison(target: CompareWithMainTarget, mode: CompareWithMainMode) {
        val resolution = mainBranchResolver.resolve()
        val main = when (resolution) {
            is MainBranchResolution.Failed -> {
                LOG.info("Compare with main failed to resolve the main branch: ${resolution.message}")
                showCompareWithMainNotification(
                    message = DiffyBundle.message("gitView.compareMain.error.gitFailed"),
                    type = NotificationType.WARNING
                )
                return
            }
            MainBranchResolution.NotFound -> {
                showCompareWithMainNotification(
                    message = DiffyBundle.message("gitView.compareMain.error.noMainBranch"),
                    type = NotificationType.WARNING
                )
                return
            }
            is MainBranchResolution.Found -> {
                resolution
            }
        }
        val mergeBase = if (mode == CompareWithMainMode.SINCE_BRANCHING) {
            when (val result = dataSource.loadMergeBase(first = main.ref.targetHash, second = target.commitHash)) {
                is GitViewResult.Failure -> {
                    LOG.info("Compare with main failed to read the merge base: ${result.message}")
                    showCompareWithMainNotification(
                        message = DiffyBundle.message("gitView.compareMain.error.gitFailed"),
                        type = NotificationType.WARNING
                    )
                    return
                }
                is GitViewResult.Success -> {
                    result.value
                }
            }
        } else {
            null
        }
        when (val outcome = compareOutcome(mode = mode, targetHash = target.commitHash, mainHash = main.ref.targetHash, mergeBase = mergeBase)) {
            CompareWithMainOutcome.AlreadyInMain -> {
                showCompareWithMainNotification(
                    message = DiffyBundle.message("gitView.compareMain.info.alreadyInMain", target.label, main.name),
                    type = NotificationType.INFORMATION
                )
            }
            CompareWithMainOutcome.SameCommit -> {
                showCompareWithMainNotification(
                    message = DiffyBundle.message("gitView.compareMain.info.sameCommit", target.label, main.name),
                    type = NotificationType.INFORMATION
                )
            }
            CompareWithMainOutcome.NoCommonHistory -> {
                showCompareWithMainNotification(
                    message = DiffyBundle.message("gitView.compareMain.error.noCommonHistory", target.label, main.name),
                    type = NotificationType.WARNING
                )
            }
            is CompareWithMainOutcome.ShowChanges -> {
                showChanges(main = main, target = target, mode = mode, outcome = outcome)
            }
        }
    }

    private suspend fun showChanges(
        main: MainBranchResolution.Found,
        target: CompareWithMainTarget,
        mode: CompareWithMainMode,
        outcome: CompareWithMainOutcome.ShowChanges
    ) {
        val changes = withContext(Dispatchers.IO) {
            opener.loadChanges(baseHash = outcome.baseHash, target = target, mode = mode)
        }
        if (changes == null) {
            showCompareWithMainNotification(
                message = DiffyBundle.message("gitView.compareMain.error.gitFailed"),
                type = NotificationType.WARNING
            )
            return
        }
        if (changes.isEmpty()) {
            showCompareWithMainNotification(
                message = DiffyBundle.message("gitView.compareMain.info.noChanges", target.label, main.name),
                type = NotificationType.INFORMATION
            )
            return
        }
        val lineCounts = withContext(Dispatchers.IO) {
            opener.loadLineCounts(baseHash = outcome.baseHash, targetHash = target.commitHash)
        }
        withContext(Dispatchers.EDT) {
            if (project.isDisposed) {
                LOG.info("Compare with main skipped: the project is disposed")
                return@withContext
            }
            opener.show(
                main = main,
                target = target,
                mode = mode,
                baseHash = outcome.baseHash,
                changes = changes,
                lineCounts = lineCounts,
                rerun = this@GitViewBranchComparisonRunner
            )
        }
    }

    private fun showCompareWithMainNotification(message: String, type: NotificationType) {
        ApplicationManager.getApplication().invokeLater {
            if (project.isDisposed) {
                return@invokeLater
            }
            NotificationGroupManager.getInstance()
                .getNotificationGroup(NOTIFICATION_GROUP_ID)
                .createNotification(
                    title = DiffyBundle.message("gitView.compareMain.notification.title"),
                    content = message,
                    type = type
                ).notify(project)
        }
    }

    companion object {
        private val LOG = logger<GitViewBranchComparisonRunner>()
        private const val NOTIFICATION_GROUP_ID = "Diffy"
    }
}