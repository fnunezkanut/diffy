package com.github.fnunezkanut.bbcloud.ui.gitview

import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorOpenRequest
import com.intellij.openapi.project.Project

/**
 * Opens the `visual.git` tab of the project. There is one tab per IDE project; when it is already open it is focused and
 * refreshed instead. Opening or focusing the tab also shows the `Diffy - Visual Git` tool window. The repository it
 * shows comes from [GitViewRepositoryLocator]. An open/focus starts a coalesced unattended fetch in the selected pane;
 * failures leave the local view intact and block automatic retries until a new pane is created.
 *
 * [openCommitView] and [openPush] are the entry points of the pull request work tree's orange bar: they open the tab
 * and raise a one-shot request that its editor or a newly created pane fulfills.
 *
 * @param requestFocus whether opening the file should move focus into the editor. Project View navigation passes its
 * own focus request through, so a background selection does not steal focus.
 */
@Service(Service.Level.PROJECT)
class DiffyGitViewEditorOpener(private val project: Project) {
    private val openRequests = GitViewOpenRequests()

    fun open(requestFocus: Boolean = true) {
        val fileManager = FileEditorManager.getInstance(project)
        val existing = fileManager.openFiles
            .filterIsInstance<DiffyGitViewVirtualFile>()
            .firstOrNull()
        if (existing != null) {
            LOG.debug("Focusing the existing Visual Git tab")
            val alreadySelected = fileManager.selectedFiles.contains(existing)
            if (alreadySelected) {
                fileManager.getEditors(existing)
                    .filterIsInstance<DiffyGitViewFileEditor>()
                    .forEach { editor -> editor.fetchOnOpen() }
            }
            fileManager.requestOpenFile(existing, FileEditorOpenRequest.withFocus(requestFocus = requestFocus))
            val sidebarController = GitViewSidebarToolWindowController.getInstance(project)
            fileManager.getEditors(existing)
                .filterIsInstance<DiffyGitViewFileEditor>()
                .forEach { editor ->
                    editor.reload()
                    sidebarController.startSwap(editor = editor)
                }
            return
        }
        LOG.debug("Opening a new Visual Git tab")
        fileManager.requestOpenFile(
            DiffyGitViewVirtualFile(project = project),
            FileEditorOpenRequest.withFocus(requestFocus = requestFocus)
        )
    }

    /**
     * Opens the `visual.git` tab on its commit view: the Uncommitted changes row selected and the commit panel shown.
     * Replaces the IDE commit tool window that the orange bar's Commit link used to open.
     */
    fun openCommitView() {
        LOG.info("Opening Visual Git on its commit view")
        if (!hasRepository()) return
        openRequests.requestCommitView()
        open()
        currentEditor()?.showCommitView()
    }

    /**
     * Opens the `visual.git` tab and its native Push dialog, replacing the IDE push dialog that the orange bar's Push
     * link used to open. The dialog opens once the first refresh has loaded the refs.
     */
    fun openPush() {
        LOG.info("Opening Visual Git on its push dialog")
        if (!hasRepository()) return
        openRequests.requestPush()
        open()
        currentEditor()?.openPush()
    }

    /** Consumes the pending commit-view request. True at most once per request. */
    fun consumeCommitViewRequest(): Boolean {
        return openRequests.consumeCommitView()
    }

    /** Consumes the pending push request. True at most once per request. */
    fun consumePushRequest(): Boolean {
        return openRequests.consumePush()
    }

    private fun hasRepository(): Boolean {
        if (GitViewRepositoryLocator.getInstance(project).hasRepositories()) {
            return true
        }
        LOG.info("Visual Git not opened: the project has no git repository")
        return false
    }

    private fun currentEditor(): DiffyGitViewFileEditor? {
        val fileManager = FileEditorManager.getInstance(project)
        val existing = fileManager.openFiles
            .filterIsInstance<DiffyGitViewVirtualFile>()
            .firstOrNull() ?: return null
        return fileManager.getEditors(existing)
            .filterIsInstance<DiffyGitViewFileEditor>()
            .firstOrNull()
    }

    companion object {
        private val LOG = logger<DiffyGitViewEditorOpener>()

        fun getInstance(project: Project): DiffyGitViewEditorOpener {
            return project.service()
        }
    }
}