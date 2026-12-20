package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.runtime.mutableStateOf
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.intellij.diff.util.FileEditorBase
import com.intellij.openapi.application.EDT
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.components.JBLabel
import com.intellij.util.concurrency.annotations.RequiresEdt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.awt.BorderLayout
import java.nio.file.Path
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.SwingConstants

/**
 * The editor behind the `visual.git` tab. It is a shell around one [GitViewRepositoryPane]: the pane shows one git
 * repository of the project, and this editor disposes it and builds a new one when the user picks another repository in
 * the tool window dropdown (or when the repository list of the project changes). Without any git repository it shows a
 * message. The editor supplies the sidebar composition to [GitViewSidebarToolWindowController]; the sidebar is never
 * laid out inside the tab. A newly created pane fetches in the background; subsequent open/focus calls use the same
 * coalesced fetch path, with a failed fetch retried only after the pane is recreated.
 */
class DiffyGitViewFileEditor(private val project: Project, private val file: DiffyGitViewVirtualFile) : FileEditorBase() {
    private val locator = GitViewRepositoryLocator.getInstance(project)
    private val sidebarController = GitViewSidebarToolWindowController.getInstance(project)
    private val coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val host = JPanel(BorderLayout())
    private val choices = mutableStateOf(GitViewRepositoryChoices.EMPTY)
    private var pane: GitViewRepositoryPane? = null
    private var tabSelected = false
    private var skipNextSelectFetch = false

    init {
        updateChoices(repositories = locator.repositories.value)
        switchTo(repository = locator.current())
        coroutineScope.launch(Dispatchers.EDT) {
            locator.repositories.collect { repositories -> onRepositoriesChanged(repositories = repositories) }
        }
    }

    private fun onRepositoriesChanged(repositories: GitViewRepositories) {
        updateChoices(repositories = repositories)
        val selected = repositories.selected
        if (selected?.root != pane?.repository?.root) {
            switchTo(repository = selected)
        }
    }

    private fun updateChoices(repositories: GitViewRepositories) {
        val labels = GitViewRepositoryLabels.labels(
            projectBasePath = project.basePath?.let { path -> Path.of(path) },
            repositories = repositories.all
        )
        choices.value = GitViewRepositoryChoices(
            labels = repositories.all.map { repository -> labels[repository.root] ?: repository.displayName },
            selectedIndex = repositories.all.indexOfFirst { repository -> repository.root == repositories.selected?.root }.coerceAtLeast(0),
            onSelected = { index -> onRepositoryChosen(roots = repositories.all.map { repository -> repository.root }, index = index) }
        )
    }

    private fun onRepositoryChosen(roots: List<Path>, index: Int) {
        val root = roots.getOrNull(index) ?: return
        LOG.info("User switched the Visual Git repository: index=${index + 1} of ${roots.size}")
        locator.select(root = root)
    }

    private fun switchTo(repository: GitViewRepository?) {
        val old = pane
        pane = null
        if (old != null) {
            host.remove(old.component)
        }
        host.removeAll()
        if (repository == null) {
            LOG.debug("Visual Git has no repository to show")
            sidebarController.showEmpty(message = DiffyBundle.message("gitView.repository.none"))
            host.add(JBLabel(DiffyBundle.message("gitView.repository.none"), SwingConstants.CENTER), BorderLayout.CENTER)
        } else {
            LOG.debug("Switching Visual Git to another repository")
            val next = GitViewRepositoryPane(project = project, repository = repository, repositoryChoices = { choices.value })
            skipNextSelectFetch = true
            sidebarController.replaceSidebar(component = next.sidebarComponent)
            Disposer.register(this, next)
            next.setTabSelected(selected = tabSelected)
            host.add(next.component, BorderLayout.CENTER)
            pane = next
        }
        if (old != null) {
            Disposer.dispose(old)
        }
        host.revalidate()
        host.repaint()
    }

    @RequiresEdt
    fun sidebarComponent(): JComponent? {
        return pane?.sidebarComponent
    }

    fun reload() {
        pane?.reload()
    }

    /** Shows the commit view of the current repository pane for a request from outside Visual Git. */
    fun showCommitView() {
        if (DiffyGitViewEditorOpener.getInstance(project).consumeCommitViewRequest()) {
            pane?.showCommitView()
        }
    }

    /** Opens the push dialog of the current repository pane for a request from outside Visual Git. */
    fun openPush() {
        if (DiffyGitViewEditorOpener.getInstance(project).consumePushRequest()) {
            pane?.openPush()
        }
    }

    /** Fetches for an open action that targets this already-selected editor; suppresses a redundant selection callback. */
    fun fetchOnOpen() {
        skipNextSelectFetch = true
        pane?.fetchOnOpen()
    }

    override fun selectNotify() {
        tabSelected = true
        locator.requestScan(reason = "tab selected")
        pane?.setTabSelected(selected = true)
        if (skipNextSelectFetch) {
            skipNextSelectFetch = false
            LOG.debug("Visual Git skipped the duplicate fetch for its initial selection")
            return
        }
        pane?.fetchOnOpen()
    }

    override fun deselectNotify() {
        tabSelected = false
        skipNextSelectFetch = false
        pane?.setTabSelected(selected = false)
    }

    override fun getComponent(): JComponent {
        return host
    }

    override fun getPreferredFocusedComponent(): JComponent {
        return pane?.preferredFocusedComponent ?: host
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

    override fun dispose() {
        coroutineScope.cancel()
        sidebarController.releaseEditor(editor = this)
        super.dispose()
    }

    companion object {
        private val LOG = logger<DiffyGitViewFileEditor>()
    }
}