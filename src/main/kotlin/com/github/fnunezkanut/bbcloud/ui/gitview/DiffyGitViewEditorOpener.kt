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
 * @param requestFocus whether opening the file should move focus into the editor. Project View navigation passes its
 * own focus request through, so a background selection does not steal focus.
 */
@Service(Service.Level.PROJECT)
class DiffyGitViewEditorOpener(private val project: Project) {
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

    companion object {
        private val LOG = logger<DiffyGitViewEditorOpener>()

        fun getInstance(project: Project): DiffyGitViewEditorOpener {
            return project.service()
        }
    }
}