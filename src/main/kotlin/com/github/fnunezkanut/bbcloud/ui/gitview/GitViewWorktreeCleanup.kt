@file:Suppress("ktlint:standard:function-naming")

package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.git.DiffyWorktreeService
import com.github.fnunezkanut.bbcloud.git.OpenProjectLocator
import com.github.fnunezkanut.bbcloud.git.OpenProjectLocatorImpl
import com.github.fnunezkanut.bbcloud.git.WorktreeEntry
import com.github.fnunezkanut.bbcloud.git.WorktreeRemovalResult
import com.github.fnunezkanut.bbcloud.git.view.BranchWorktreeIndicator
import com.github.fnunezkanut.bbcloud.ui.components.DiffyTooltip
import com.github.fnunezkanut.bbcloud.ui.pullrequest.decline.IntelliJProjectCloser
import com.github.fnunezkanut.bbcloud.ui.pullrequest.decline.ProjectCloser
import com.github.fnunezkanut.bbcloud.ui.worktree.DiffyLinkedWorktreeCleanupService
import com.github.fnunezkanut.bbcloud.ui.worktree.LinkedWorktreeCleanupSummary
import com.github.fnunezkanut.bbcloud.ui.worktree.LinkedWorktreeCleanupTarget
import com.github.fnunezkanut.bbcloud.ui.worktree.PullRequestWorktreeOpener
import com.github.fnunezkanut.bbcloud.ui.worktree.PullRequestWorktreeRemovalRegistry
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.EDT
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.jewel.ui.Orientation
import org.jetbrains.jewel.ui.component.Divider
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.component.OutlinedButton
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.icons.AllIconsKeys
import java.nio.file.Files
import java.nio.file.Path
import kotlin.coroutines.cancellation.CancellationException

/** What one "Cleanup All Work Trees" run did. */
internal typealias WorktreeCleanupSummary = LinkedWorktreeCleanupSummary

/**
 * The linked work trees "Cleanup All Work Trees" removes: every non-bare entry of `git worktree list` except the
 * main work tree, which is always first. The work tree of this window is included when it is a linked one; the
 * cleanup removes it last and closes its window. Missing (prunable) entries are included, so the cleanup also clears
 * stale registrations.
 */
internal fun cleanupWorktreeTargets(state: GitViewUiState): List<WorktreeEntry> {
    return state.worktrees.withIndex()
        .filter { (index, entry) -> index > 0 && !entry.isBare }
        .map { (_, entry) -> entry }
}

/** The warning lines of the dirty work trees, one per work tree. */
internal fun cleanupWarningLines(dirty: List<WorktreeEntry>): List<String> {
    return dirty.map { entry ->
        val branch = entry.branchName ?: DiffyBundle.message("gitView.worktree.cleanup.detached")
        "  • $branch (${entry.path})"
    }
}

/**
 * The button at the bottom of the Visual Git sidebar, with a one-line label. Shown whenever [cleanupWorktreeTargets] has something to
 * remove; it removes every linked work tree and its folder, then prunes.
 */
@Composable
internal fun WorktreeCleanupBar(onClick: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Divider(orientation = Orientation.Horizontal)
        OutlinedButton(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(space = 6.dp)
            ) {
                Icon(key = AllIconsKeys.General.Delete, contentDescription = null)
                // One line: a narrow sidebar ellipsizes the label and shows it in full in a tooltip.
                val label = DiffyBundle.message("gitView.worktree.cleanup.button")
                var clipped by remember { mutableStateOf(false) }
                DiffyTooltip(tooltip = { Text(text = label) }, modifier = Modifier.weight(1f, fill = false), enabled = clipped) {
                    Text(
                        text = label,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        onTextLayout = { layout -> clipped = layout.hasVisualOverflow }
                    )
                }
            }
        }
    }
}

/**
 * Asks for confirmation once, then hands the removal to [DiffyLinkedWorktreeCleanupService], which runs it as an
 * application-scoped background task so it survives the window of a linked work tree that is removed last. Work trees
 * with uncommitted changes are listed in a warning before anything is removed. The main work tree is never removed.
 */
internal class GitViewWorktreeCleanupLauncher(
    private val project: Project,
    private val coroutineScope: CoroutineScope,
    private val repository: GitViewRepository,
    private val stateProvider: () -> GitViewUiState,
    private val workTreeDirectory: () -> Path?,
    private val confirm: (count: Int, warningLines: List<String>) -> Boolean,
    private val onFinished: () -> Unit,
    private val worktreeService: DiffyWorktreeService = DiffyWorktreeService.getInstance(),
    private val openProjectLocator: OpenProjectLocator = OpenProjectLocatorImpl(),
    private val projectCloser: ProjectCloser = IntelliJProjectCloser(),
    private val worktreesBeingOpened: () -> Set<Path> = { PullRequestWorktreeOpener.getInstance().worktreesBeingOpened() },
    private val cleanupService: DiffyLinkedWorktreeCleanupService = DiffyLinkedWorktreeCleanupService.getInstance()
) {
    fun start(targets: List<WorktreeEntry>) {
        if (targets.isEmpty()) {
            LOG.info("Cannot clean up work trees: there are no linked work trees")
            notify(messageKey = "gitView.worktree.cleanup.none", type = NotificationType.INFORMATION)
            onFinished()
            return
        }
        if (PullRequestWorktreeRemovalRegistry.isBulkRemovalInProgress()) {
            LOG.info("Cannot clean up work trees: another bulk removal is running")
            notify(messageKey = "gitView.worktree.cleanup.busy", type = NotificationType.WARNING)
            onFinished()
            return
        }
        coroutineScope.launch {
            try {
                clean(targets = targets)
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                LOG.warn("Could not clean up all work trees", exception)
                withContext(Dispatchers.EDT) {
                    notify(messageKey = "gitView.worktree.cleanup.failed", type = NotificationType.ERROR)
                    onFinished()
                }
            }
        }
    }

    private suspend fun clean(targets: List<WorktreeEntry>) {
        val state = stateProvider()
        val sourceCheckoutRoot = state.currentWorktree?.mainWorktreePath
            ?: state.worktrees.firstOrNull { entry -> !entry.isBare }?.path
            ?: repository.root
        val workTreeDirectory = workTreeDirectory()
        val dirty = withContext(Dispatchers.IO) {
            targets.filter { entry ->
                !entry.isPrunable && Files.exists(entry.path) && worktreeService.hasUncommittedChanges(entry.path)
            }
        }
        val warningLines = cleanupWarningLines(dirty = dirty)
        val confirmed = withContext(Dispatchers.EDT) { confirm(targets.size, warningLines) }
        LOG.info(
            "User ${if (confirmed) "confirmed" else "cancelled"} cleaning up ${targets.size} work trees " +
                "(${dirty.size} with uncommitted changes)"
        )
        if (!confirmed) {
            withContext(Dispatchers.EDT) { onFinished() }
            return
        }
        val cleanupTargets = targets.map { entry -> cleanupTarget(entry = entry) }
        val started = cleanupService.start(
            project = project,
            targets = cleanupTargets,
            remove = { target ->
                removeOne(
                    target = target,
                    sourceCheckoutRoot = sourceCheckoutRoot,
                    workTreeDirectory = workTreeDirectory
                )
            },
            onFinished = { summary -> finish(summary = summary, sourceCheckoutRoot = sourceCheckoutRoot) }
        )
        if (!started) {
            withContext(Dispatchers.EDT) {
                notify(messageKey = "gitView.worktree.cleanup.busy", type = NotificationType.WARNING)
                onFinished()
            }
        }
    }

    private fun cleanupTarget(entry: WorktreeEntry): LinkedWorktreeCleanupTarget {
        val currentPath = BranchWorktreeIndicator.comparablePath(path = repository.root)
        return LinkedWorktreeCleanupTarget(
            path = entry.path,
            label = entry.branchName ?: entry.path.fileName?.toString() ?: entry.path.toString(),
            isCurrent = BranchWorktreeIndicator.comparablePath(path = entry.path) == currentPath
        )
    }

    /** Runs after the application-scoped removal, including when this window was the one removed. */
    private suspend fun finish(summary: WorktreeCleanupSummary, sourceCheckoutRoot: Path) {
        val pruned = withContext(Dispatchers.IO) {
            worktreeService.pruneWorktrees(sourceCheckoutRoot = sourceCheckoutRoot)
        } is WorktreeRemovalResult.Success
        val closed = project.isDisposed || !project.isOpen
        if (!closed) {
            onFinished()
        }
        notify(summary = summary, pruned = pruned, targetProject = if (closed) null else project)
    }

    private suspend fun removeOne(target: LinkedWorktreeCleanupTarget, sourceCheckoutRoot: Path, workTreeDirectory: Path?): WorktreeCleanupSummary {
        val path = target.path.toAbsolutePath().normalize()
        if (path in worktreesBeingOpened()) {
            LOG.info("Skipping a work tree that is being opened: ${target.label}")
            return WorktreeCleanupSummary(skipped = 1)
        }
        if (!PullRequestWorktreeRemovalRegistry.tryMarkRemoving(path)) {
            LOG.info("Skipping a work tree that is already being removed: ${target.label}")
            return WorktreeCleanupSummary(skipped = 1)
        }
        try {
            val openProject = openProjectLocator.findOpenProjectForPath(path = path)
            if (openProject != null) {
                if (openProject == project && !target.isCurrent) {
                    LOG.warn("Refusing to remove the work tree of the window that runs the cleanup: $path")
                    return WorktreeCleanupSummary(failed = 1)
                }
                if (!projectCloser.close(project = openProject)) {
                    LOG.warn("Could not close the window of a work tree before cleanup: $path")
                    return WorktreeCleanupSummary(failed = 1)
                }
            }
            return when (
                val result = worktreeService.removeLinkedWorktreeForCleanup(
                    sourceCheckoutRoot = sourceCheckoutRoot,
                    worktreePath = path,
                    workTreeDirectory = workTreeDirectory
                )
            ) {
                WorktreeRemovalResult.Success -> {
                    WorktreeCleanupSummary(removed = 1)
                }
                is WorktreeRemovalResult.Failed -> {
                    LOG.warn("Could not remove a work tree during cleanup: $path: ${result.output}", result.cause)
                    WorktreeCleanupSummary(failed = 1)
                }
            }
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            LOG.warn("Could not remove a work tree during cleanup: $path", exception)
            return WorktreeCleanupSummary(failed = 1)
        } finally {
            PullRequestWorktreeRemovalRegistry.unmarkRemoving(path)
        }
    }

    private fun notify(summary: WorktreeCleanupSummary, pruned: Boolean, targetProject: Project?) {
        val (content, type) = when {
            summary.notRemoved == 0 && pruned -> {
                DiffyBundle.message("gitView.worktree.cleanup.done", summary.removed) to NotificationType.INFORMATION
            }
            summary.notRemoved == 0 -> {
                DiffyBundle.message("gitView.worktree.cleanup.pruneFailed") to NotificationType.WARNING
            }
            else -> {
                DiffyBundle.message(
                    "gitView.worktree.cleanup.partial",
                    summary.removed,
                    summary.total,
                    summary.notRemoved
                ) to NotificationType.WARNING
            }
        }
        LOG.info(
            "Cleaned up work trees: removed=${summary.removed}, failed=${summary.failed}, " +
                "skipped=${summary.skipped}, notProcessed=${summary.notProcessed}, pruned=$pruned"
        )
        notify(content = content, type = type, targetProject = targetProject)
    }

    private fun notify(messageKey: String, type: NotificationType) {
        notify(content = DiffyBundle.message(messageKey), type = type, targetProject = project)
    }

    private fun notify(content: String, type: NotificationType, targetProject: Project?) {
        NotificationGroupManager.getInstance()
            .getNotificationGroup(NOTIFICATION_GROUP_ID)
            .createNotification(title = "", content = content, type = type)
            .notify(targetProject)
    }

    private companion object {
        val LOG = logger<GitViewWorktreeCleanupLauncher>()
        const val NOTIFICATION_GROUP_ID = "Diffy"
    }
}

/** Asks once for consent to remove [count] work trees, warning about the dirty ones in [warningLines]. */
internal fun confirmWorktreeCleanup(project: Project, count: Int, warningLines: List<String>): Boolean {
    val message = buildString {
        append(DiffyBundle.message("gitView.worktree.cleanup.confirm.message", count))
        if (warningLines.isNotEmpty()) {
            append("\n\n")
            append(DiffyBundle.message("gitView.worktree.cleanup.confirm.warning"))
            append("\n")
            append(warningLines.joinToString(separator = "\n"))
        }
    }
    val yesKey = if (warningLines.isEmpty()) {
        "gitView.worktree.cleanup.confirm.yes"
    } else {
        "gitView.worktree.cleanup.confirm.yesDirty"
    }
    return Messages.showYesNoDialog(
        project,
        message,
        DiffyBundle.message("gitView.worktree.cleanup.confirm.title"),
        DiffyBundle.message(yesKey),
        DiffyBundle.message("gitView.worktree.cleanup.confirm.no"),
        Messages.getWarningIcon()
    ) == Messages.YES
}