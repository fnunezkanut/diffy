package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.awt.ComposePanel
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.git.PlatformGitCommandRunner
import com.github.fnunezkanut.bbcloud.git.view.GitCliGitViewDataSource
import com.github.fnunezkanut.bbcloud.git.view.PlatformGitViewProcessRunner
import com.github.fnunezkanut.bbcloud.git.view.WorktreeLocation
import com.github.fnunezkanut.bbcloud.project.LocalRepositoryProjectOpener
import com.intellij.diff.util.FileEditorBase
import com.intellij.dvcs.repo.Repository
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.ui.popup.PopupStep
import com.intellij.openapi.ui.popup.util.BaseListPopupStep
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vcs.changes.ChangeListListener
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.OnePixelSplitter
import com.intellij.util.ui.JBUI
import git4idea.repo.GitRepository
import git4idea.repo.GitRepositoryChangeListener
import git4idea.repo.GitRepositoryManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.jetbrains.jewel.bridge.compose
import java.awt.BorderLayout
import java.awt.Dimension
import javax.swing.JComponent
import javax.swing.JPanel

/**
 * The editor behind a `<project>.bitbucket` tab. It arranges the tab with Swing splitters: the Compose header on top,
 * the sidebar on the left, the history (options bar and commit table) at the top right, and the pending files next to
 * the Swing [GitViewDiffPane] at the bottom right. It owns the [GitViewViewModel], and refreshes it on git and change list
 * events (debounced, and deferred while the tab is hidden).
 */
class DiffyGitViewFileEditor(private val project: Project, private val file: DiffyGitViewVirtualFile) : FileEditorBase() {
    private val repository = file.repository
    private val coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val dataSource = GitCliGitViewDataSource(
        project = project,
        root = repository.root,
        processRunner = PlatformGitViewProcessRunner(),
        writeRunner = PlatformGitCommandRunner()
    )

    private val viewModel = GitViewViewModel(
        repository = repository,
        dataSource = dataSource,
        coroutineScope = coroutineScope,
        runOnEdt = { block -> ApplicationManager.getApplication().invokeLater(block) },
        operationState = { readOperationState() },
        jumpTargetNotLoadedMessage = { DiffyBundle.message("gitView.jump.notLoaded") }
    )

    private val diffPane = GitViewDiffPane(project = project, root = repository.root, dataSource = dataSource, coroutineScope = coroutineScope)

    private val composePanels = mutableListOf<ComposePanel>()

    private val platformActions: GitViewPlatformActions = GitViewPlatformActions(project = project, repository = repository, contextComponent = { headerHost })

    private val screenActions: GitViewScreenActions = GitViewScreenActions(
        available = platformActions.available,
        onPlatformAction = platformActions::invoke,
        onWorktreePillClicked = ::showWorktreePopup,
        onOpenFile = ::openFile
    )

    private val headerHost: JComponent = composeHost(fillAvailableArea = false) { GitViewHeader(viewModel = viewModel, actions = screenActions) }
    private val sidebarHost: JComponent = composeHost(fillAvailableArea = true) { GitViewSidebarPane(viewModel = viewModel) }
    private val historyHost: JComponent = composeHost(fillAvailableArea = true) { GitViewHistoryPane(viewModel = viewModel) }
    private val filesHost: JComponent = composeHost(fillAvailableArea = true) { GitViewFilesPane(viewModel = viewModel, actions = screenActions) }

    private val filesSplitter = OnePixelSplitter(false, FILES_SPLITTER_KEY, DEFAULT_FILES_PROPORTION).apply {
        firstComponent = filesHost
        secondComponent = diffPane
    }

    private val tableSplitter = OnePixelSplitter(true, TABLE_SPLITTER_KEY, DEFAULT_TABLE_PROPORTION).apply {
        firstComponent = historyHost
        secondComponent = filesSplitter
    }

    private val sidebarSplitter = OnePixelSplitter(false, SIDEBAR_SPLITTER_KEY, DEFAULT_SIDEBAR_PROPORTION).apply {
        firstComponent = sidebarHost
        secondComponent = tableSplitter
    }

    private val root: JComponent = JPanel(BorderLayout()).apply {
        add(headerHost, BorderLayout.NORTH)
        add(sidebarSplitter, BorderLayout.CENTER)
    }

    /**
     * Wraps one Compose panel in a host. A host that fills the available area reports an empty preferred and minimum
     * size, so the splitter gives it the whole cell and the lazy lists inside never measure against unbounded height.
     */
    private fun composeHost(fillAvailableArea: Boolean, content: @Composable () -> Unit): JComponent {
        val component = compose(config = { composePanels.add(this) }, content = content)
        val host = if (fillAvailableArea) {
            object : JPanel(BorderLayout()) {
                override fun getPreferredSize(): Dimension {
                    return JBUI.emptySize()
                }

                override fun getMinimumSize(): Dimension {
                    return JBUI.emptySize()
                }
            }
        } else {
            JPanel(BorderLayout())
        }
        host.isOpaque = false
        host.add(component, BorderLayout.CENTER)
        return host
    }

    init {
        Disposer.register(this, diffPane)
        val connection = project.messageBus.connect(this)
        connection.subscribe(
            GitRepository.GIT_REPO_CHANGE,
            GitRepositoryChangeListener { changed ->
                if (changed.root.toNioPath() == repository.root) {
                    viewModel.requestRefresh(reason = "repository changed")
                }
            }
        )
        connection.subscribe(
            ChangeListListener.TOPIC,
            object : ChangeListListener {
                override fun changeListUpdateDone() {
                    viewModel.requestRefresh(reason = "change lists updated")
                }
            }
        )
        coroutineScope.launch(Dispatchers.EDT) {
            snapshotFlow { diffSyncKey(state = viewModel.state.value) }
                .distinctUntilChanged()
                .collect { (target, _) -> diffPane.show(target = target, force = true) }
        }
        coroutineScope.launch(Dispatchers.EDT) {
            snapshotFlow {
                val state = viewModel.state.value
                state.errorMessage != null || state.infoMessage != null
            }
                .distinctUntilChanged()
                .collect {
                    headerHost.revalidate()
                    root.revalidate()
                    root.repaint()
                }
        }
        LOG.debug("Created the Bitbucket git view layout")
        viewModel.refresh()
    }

    fun reload() {
        viewModel.refresh()
    }

    override fun selectNotify() {
        // A stale view refreshes at once; otherwise refresh anyway, because worktrees added in a terminal do not
        // always raise a git4idea repository event.
        val wasStale = viewModel.state.value.isStale
        viewModel.setTabSelected(selected = true)
        if (!wasStale) {
            viewModel.requestRefresh(reason = "tab selected")
        }
    }

    override fun deselectNotify() {
        viewModel.setTabSelected(selected = false)
    }

    private fun readOperationState(): GitOperationState {
        val gitRepository = GitRepositoryManager.getInstance(project).repositories
            .firstOrNull { candidate -> candidate.root.toNioPath() == repository.root } ?: return GitOperationState.NONE
        return when (gitRepository.state) {
            Repository.State.REBASING -> GitOperationState.REBASING
            Repository.State.MERGING -> GitOperationState.MERGING
            Repository.State.GRAFTING -> GitOperationState.CHERRY_PICKING
            Repository.State.REVERTING -> GitOperationState.REVERTING
            else -> GitOperationState.NONE
        }
    }

    private fun openFile(path: String) {
        LOG.info("User opened a pending file from the Bitbucket git view")
        val virtualFile = LocalFileSystem.getInstance().findFileByNioFile(repository.root.resolve(path)) ?: return
        OpenFileDescriptor(project, virtualFile).navigate(true)
    }

    /** The worktree list: choosing a worktree opens (or focuses) its folder as a project. */
    private fun showWorktreePopup() {
        LOG.info("User opened the worktree list in the Bitbucket git view")
        val worktrees = otherWorktrees(state = viewModel.state.value)
        if (worktrees.isEmpty()) {
            return
        }
        val step = object : BaseListPopupStep<WorktreeLocation>(DiffyBundle.message("gitView.worktree.popup.title"), worktrees) {
            override fun getTextFor(value: WorktreeLocation): String {
                val missing = if (value.isMissing) " — ${DiffyBundle.message("gitView.worktree.popup.missing")}" else ""
                return "${worktreeDisplayName(location = value)}  ${value.path}$missing"
            }

            override fun isSelectable(value: WorktreeLocation): Boolean {
                return !value.isMissing
            }

            override fun onChosen(selectedValue: WorktreeLocation, finalChoice: Boolean): PopupStep<*>? {
                openWorktree(location = selectedValue)
                return FINAL_CHOICE
            }
        }
        JBPopupFactory.getInstance().createListPopup(step).showInCenterOf(root)
    }

    private fun openWorktree(location: WorktreeLocation) {
        LOG.info("User opened a worktree from the Bitbucket git view: pr=${location.pullRequestId}, main=${location.isMainWorktree}")
        coroutineScope.launch {
            LocalRepositoryProjectOpener.openOrFocus(repoSlug = repository.repoSlug, checkoutPath = location.path)
        }
    }

    override fun getComponent(): JComponent {
        return root
    }

    override fun getPreferredFocusedComponent(): JComponent {
        return historyHost
    }

    override fun getName(): String {
        return file.name
    }

    override fun getFile(): VirtualFile {
        return file
    }

    override fun isValid(): Boolean {
        return file.isValid
    }

    @OptIn(ExperimentalComposeUiApi::class)
    override fun dispose() {
        coroutineScope.cancel()
        composePanels.forEach { panel -> panel.dispose() }
        super.dispose()
    }

    companion object {
        private val LOG = logger<DiffyGitViewFileEditor>()
        private const val SIDEBAR_SPLITTER_KEY = "Diffy.GitView.SidebarSplitter"
        private const val DEFAULT_SIDEBAR_PROPORTION = 0.2f
        private const val TABLE_SPLITTER_KEY = "Diffy.GitView.TableSplitter"
        private const val DEFAULT_TABLE_PROPORTION = 0.5f
        private const val FILES_SPLITTER_KEY = "Diffy.GitView.FilesSplitter"
        private const val DEFAULT_FILES_PROPORTION = 0.5f
    }
}