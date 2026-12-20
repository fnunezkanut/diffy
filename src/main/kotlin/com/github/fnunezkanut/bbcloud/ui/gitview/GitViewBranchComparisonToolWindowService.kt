package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import com.github.fnunezkanut.bbcloud.git.BranchDiffResult
import com.github.fnunezkanut.bbcloud.git.FileLineCount
import com.github.fnunezkanut.bbcloud.ui.diffmain.DiffAgainstMainOpener
import com.github.fnunezkanut.bbcloud.ui.main.PullRequestChangesViewModel
import com.intellij.diff.util.DiffUserDataKeysEx
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.project.Project
import com.intellij.openapi.vcs.changes.Change
import com.intellij.openapi.vcs.changes.actions.diff.ShowDiffAction
import com.intellij.openapi.vcs.changes.actions.diff.ShowDiffContext
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.util.concurrency.annotations.RequiresEdt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.file.Path

/** One comparison shown by the Branch Comparison tool window. [changes] is already in tree display order. */
internal data class GitViewBranchComparison(
    val root: Path,
    val target: CompareWithMainTarget,
    val mode: CompareWithMainMode,
    val baseHash: String,
    val changes: List<Change>,
    val fileLineCounts: Map<String, FileLineCount>,
    val sideTitles: CompareSideTitles,
    val tabTitle: String,
    val header: String
)

/**
 * Owns the view model of the `Diffy - Branch Comparison` tool window.
 *
 * A comparison arrives from [GitViewBranchComparisonRunner] through [show], which fills the file tree and opens the
 * first file's diff in the editor. [refresh] keeps the runner so it can re-read the branch tip after the `visual.git`
 * tab that started the comparison was closed.
 */
@Service(Service.Level.PROJECT)
class GitViewBranchComparisonToolWindowService(private val project: Project, private val coroutineScope: CoroutineScope) : Disposable {
    @Volatile
    private var current: GitViewBranchComparison? = null

    @Volatile
    private var runner: GitViewBranchComparisonRunner? = null

    /** The tab name of the latest comparison; the factory reads it when the tool window content is first created. */
    @Volatile
    var currentTabTitle: String? = null
        private set

    /** The line above the file tree, for example `58 file(s) changed since 1.25.0 branched from main`. */
    val header: MutableState<String?> = mutableStateOf(null)

    /** True while a refresh runs, so the button is disabled and cannot start a second one. */
    val refreshing: MutableState<Boolean> = mutableStateOf(false)

    val viewModel = PullRequestChangesViewModel(
        pullRequestId = { null },
        projectBasePath = { current?.root?.toString() },
        onRefreshRequested = { refresh() },
        onOpenChange = { change -> openChain(changes = listOf(change), index = 0, userTriggered = true) },
        onOpenChangeInList = { changes, index ->
            openChain(changes = changes, index = index, userTriggered = true)
        }
    )

    /**
     * Shows [comparison] in the tool window and opens its first file as a diff. Must be called on the EDT.
     */
    @RequiresEdt
    internal fun show(comparison: GitViewBranchComparison, runner: GitViewBranchComparisonRunner) {
        current = comparison
        this.runner = runner
        currentTabTitle = comparison.tabTitle
        header.value = comparison.header
        refreshing.value = false
        viewModel.showResult(
            BranchDiffResult.Success(
                changes = comparison.changes,
                destinationRef = comparison.baseHash,
                sourceRef = comparison.target.commitHash,
                fileLineCounts = comparison.fileLineCounts
            )
        )
        val toolWindow = ToolWindowManager.getInstance(project)
            .getToolWindow(GitViewBranchComparisonToolWindowFactory.TOOL_WINDOW_ID)
        if (toolWindow == null) {
            LOG.info("Branch Comparison tool window is not registered; opening the first file only")
            openFirstFile()
            return
        }
        if (!toolWindow.isAvailable) {
            toolWindow.setAvailable(true)
        }
        val content = toolWindow.contentManager.contents.firstOrNull()
        if (content != null) {
            content.displayName = comparison.tabTitle
        }
        // autoFocusContents false: the diff opened by the runnable keeps the focus, so the user can use next/previous.
        toolWindow.activate({ openFirstFile() }, false)
        LOG.debug("Branch Comparison tool window opened with ${comparison.changes.size} file(s)")
    }

    /**
     * Recomputes the current comparison. Called by the Refresh Branch Comparison button and the error card's Refresh
     * link. Must be called on the EDT.
     */
    @RequiresEdt
    internal fun refresh() {
        val comparison = current
        val activeRunner = runner
        if (comparison == null || activeRunner == null) {
            LOG.info("Refresh Branch Comparison skipped: no comparison is shown")
            return
        }
        if (refreshing.value) {
            LOG.info("Refresh Branch Comparison skipped: a refresh is already running")
            return
        }
        LOG.info("User chose Refresh Branch Comparison: kind=${comparison.target.kind}, mode=${comparison.mode}")
        refreshing.value = true
        viewModel.showLoading()
        coroutineScope.launch {
            try {
                activeRunner.refresh(target = comparison.target, mode = comparison.mode)
            } finally {
                withContext(Dispatchers.EDT) {
                    if (refreshing.value) {
                        refreshing.value = false
                        restoreAfterFailedRefresh()
                    }
                }
            }
        }
    }

    private fun openFirstFile() {
        val changes = current?.changes ?: return
        if (changes.isEmpty()) {
            return
        }
        // The changes are in tree order, so the first one is the top file of the tree.
        openChain(changes = changes, index = 0, userTriggered = false)
        rescheduleToolWindowShow()
    }

    /**
     * A tool window layout pass, or the Visual Git sidebar swap restore, can hide the panel right after it opened.
     * Show it again once those have run. Without it, the first file's diff opens with no panel next to it.
     */
    private fun rescheduleToolWindowShow() {
        val manager = ToolWindowManager.getInstance(project)
        manager.invokeLater {
            if (project.isDisposed) {
                return@invokeLater
            }
            val toolWindow = manager.getToolWindow(GitViewBranchComparisonToolWindowFactory.TOOL_WINDOW_ID)
            if (toolWindow != null && toolWindow.isAvailable && !toolWindow.isVisible) {
                toolWindow.show(null)
            }
        }
    }

    private fun openChain(changes: List<Change>, index: Int, userTriggered: Boolean) {
        val titles = current?.sideTitles ?: return
        val context = ShowDiffContext()
        changes.forEach { change ->
            context.putChangeContext(change, DiffAgainstMainOpener.DIFF_AGAINST_MAIN_KEY, true)
            context.putChangeContext(change, DiffUserDataKeysEx.VCS_DIFF_LEFT_CONTENT_TITLE, titles.left)
            context.putChangeContext(change, DiffUserDataKeysEx.VCS_DIFF_RIGHT_CONTENT_TITLE, titles.right)
        }
        try {
            ShowDiffAction.showDiffForChange(project, changes, index, context)
            if (userTriggered) {
                LOG.info("User opened the diff of compared file $index of ${changes.size}")
            } else {
                LOG.debug("Opened the diff of the first compared file of ${changes.size} file(s)")
            }
        } catch (exception: ProcessCanceledException) {
            throw exception
        } catch (exception: Exception) {
            LOG.warn("Failed to open the diff of the compared files", exception)
        }
    }

    /** A refresh that ended without a new result (error, target gone, nothing to show) keeps the previous list. */
    private fun restoreAfterFailedRefresh() {
        val comparison = current ?: return
        LOG.debug("Restoring the Branch Comparison panel after a refresh with no new result")
        viewModel.showResult(
            BranchDiffResult.Success(
                changes = comparison.changes,
                destinationRef = comparison.baseHash,
                sourceRef = comparison.target.commitHash,
                fileLineCounts = comparison.fileLineCounts
            )
        )
    }

    override fun dispose() {
        current = null
        runner = null
        currentTabTitle = null
        header.value = null
        refreshing.value = false
        viewModel.reset()
    }

    companion object {
        private val LOG = logger<GitViewBranchComparisonToolWindowService>()

        fun getInstance(project: Project): GitViewBranchComparisonToolWindowService = project.service()
    }
}