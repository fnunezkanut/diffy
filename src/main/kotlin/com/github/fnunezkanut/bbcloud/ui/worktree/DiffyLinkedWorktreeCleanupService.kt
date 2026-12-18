package com.github.fnunezkanut.bbcloud.ui.worktree

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.platform.ide.progress.TaskCancellation
import com.intellij.platform.ide.progress.withBackgroundProgress
import com.intellij.platform.util.progress.reportSequentialProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.file.Path
import kotlin.coroutines.cancellation.CancellationException

/** One linked work tree of a "Cleanup All Work Trees" run. [isCurrent] marks the work tree of the window that runs it. */
internal data class LinkedWorktreeCleanupTarget(val path: Path, val label: String, val isCurrent: Boolean)

/** What one "Cleanup All Work Trees" run did. [notProcessed] counts the targets skipped after a cancellation. */
internal data class LinkedWorktreeCleanupSummary(val removed: Int = 0, val failed: Int = 0, val skipped: Int = 0, val notProcessed: Int = 0) {
    val total: Int
        get() = removed + failed + skipped + notProcessed

    val notRemoved: Int
        get() = failed + skipped + notProcessed

    operator fun plus(other: LinkedWorktreeCleanupSummary): LinkedWorktreeCleanupSummary {
        return LinkedWorktreeCleanupSummary(
            removed = removed + other.removed,
            failed = failed + other.failed,
            skipped = skipped + other.skipped,
            notProcessed = notProcessed + other.notProcessed
        )
    }
}

/** One item of the bulk cleanup, reported as a progress step. */
internal typealias LinkedWorktreeCleanupStep = suspend (
    index: Int,
    target: LinkedWorktreeCleanupTarget,
    action: suspend () -> LinkedWorktreeCleanupSummary
) -> LinkedWorktreeCleanupSummary

/**
 * Removes all linked work trees as a cancellable background task in the status bar, on the application scope so the
 * job survives the window that started it. The work tree of the hosting window is removed last, after the progress
 * task, and its window is closed as part of it.
 */
@Service(Service.Level.APP)
internal class DiffyLinkedWorktreeCleanupService(private val coroutineScope: CoroutineScope) {
    /**
     * Starts the cleanup and returns at once. Returns false when another bulk removal is already running; the caller
     * then keeps responsibility for its own UI. The bulk guard is released when the job ends.
     */
    fun start(
        project: Project,
        targets: List<LinkedWorktreeCleanupTarget>,
        remove: suspend (LinkedWorktreeCleanupTarget) -> LinkedWorktreeCleanupSummary,
        onFinished: suspend (LinkedWorktreeCleanupSummary) -> Unit
    ): Boolean {
        if (!PullRequestWorktreeRemovalRegistry.tryStartBulkRemoval()) {
            return false
        }
        coroutineScope.launch {
            try {
                val summary = runLinkedWorktreeCleanup(
                    targets = targets,
                    isProjectDisposed = { project.isDisposed },
                    runWithProgress = { size, block -> runWithStatusBarProgress(project = project, size = size, block = block) },
                    removeOne = remove
                )
                withContext(NonCancellable + Dispatchers.EDT) {
                    onFinished(summary)
                }
            } catch (exception: CancellationException) {
                if (!currentCoroutineContext().isActive) {
                    LOG.info("Cleaning up all work trees stopped because the IDE is closing or the plugin unloads")
                    throw exception
                }
                LOG.warn("Cleaning up all work trees was cancelled unexpectedly", exception)
                withContext(NonCancellable + Dispatchers.EDT) {
                    onFinished(LinkedWorktreeCleanupSummary(failed = targets.size))
                }
            } catch (exception: Exception) {
                LOG.warn("Could not clean up all work trees", exception)
                withContext(NonCancellable + Dispatchers.EDT) {
                    onFinished(LinkedWorktreeCleanupSummary(failed = targets.size))
                }
            } finally {
                PullRequestWorktreeRemovalRegistry.finishBulkRemoval()
            }
        }
        return true
    }

    private suspend fun runWithStatusBarProgress(
        project: Project,
        size: Int,
        block: suspend (LinkedWorktreeCleanupStep) -> LinkedWorktreeCleanupSummary
    ): LinkedWorktreeCleanupSummary {
        return withBackgroundProgress(project, DiffyBundle.message("gitView.worktree.cleanup.progress"), TaskCancellation.cancellable()) {
            reportSequentialProgress(size = size) { reporter ->
                block { index, target, action ->
                    val text = DiffyBundle.message(
                        "gitView.worktree.cleanup.progress.item",
                        index + 1,
                        size,
                        target.label
                    )
                    reporter.itemStep(text) { action() }
                }
            }
        }
    }

    companion object {
        private val LOG = logger<DiffyLinkedWorktreeCleanupService>()

        fun getInstance(): DiffyLinkedWorktreeCleanupService {
            return ApplicationManager.getApplication().service<DiffyLinkedWorktreeCleanupService>()
        }
    }
}

/**
 * The decision logic of the bulk cleanup, free of platform calls so it can be unit tested.
 *
 * The work tree of the hosting window is split out and removed last, outside the progress task. When the progress
 * task is cancelled, [isProjectDisposed] tells why: a disposed hosting project means the window was closed by hand,
 * so the remaining targets are removed without progress; otherwise the user cancelled, so the remaining targets (and
 * the hosting one) are counted as not processed and the hosting window stays open. A cancellation of the calling
 * coroutine itself (IDE exit, plugin unload) is rethrown.
 */
internal suspend fun runLinkedWorktreeCleanup(
    targets: List<LinkedWorktreeCleanupTarget>,
    isProjectDisposed: () -> Boolean,
    runWithProgress: suspend (
        size: Int,
        block: suspend (LinkedWorktreeCleanupStep) -> LinkedWorktreeCleanupSummary
    ) -> LinkedWorktreeCleanupSummary,
    removeOne: suspend (LinkedWorktreeCleanupTarget) -> LinkedWorktreeCleanupSummary
): LinkedWorktreeCleanupSummary {
    val current = targets.firstOrNull { target -> target.isCurrent }
    val others = targets.filterNot { target -> target.isCurrent }
    var done = LinkedWorktreeCleanupSummary()
    var completed = 0
    if (others.isNotEmpty()) {
        try {
            runWithProgress(others.size) { onStep ->
                for ((index, target) in others.withIndex()) {
                    currentCoroutineContext().ensureActive()
                    val itemSummary = onStep(index, target) { removeOne(target) }
                    done += itemSummary
                    completed = index + 1
                }
                done
            }
        } catch (exception: CancellationException) {
            if (!currentCoroutineContext().isActive) {
                LOG.info("Cleaning up all work trees was cancelled after $completed of ${others.size} items")
                throw exception
            }
            if (!isProjectDisposed()) {
                LOG.info("User cancelled cleaning up all work trees after $completed of ${others.size} items")
                val skippedCurrent = if (current != null) 1 else 0
                return done + LinkedWorktreeCleanupSummary(notProcessed = others.size - completed + skippedCurrent)
            }
            LOG.info("The hosting window closed; removing the remaining work trees without progress")
            for (target in others.drop(completed)) {
                done += removeOne(target)
            }
        }
    }
    if (current != null) {
        done += removeOne(current)
    }
    return done
}

private val LOG = logger<DiffyLinkedWorktreeCleanupService>()