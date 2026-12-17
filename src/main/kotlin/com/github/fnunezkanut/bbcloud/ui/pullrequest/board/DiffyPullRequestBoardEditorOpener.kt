package com.github.fnunezkanut.bbcloud.ui.pullrequest.board

import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorOpenRequest
import com.intellij.openapi.project.Project

/** Opens the single `kanban.pr` PR Kanban tab for one project, or focuses it when it is already open. */
class DiffyPullRequestBoardEditorOpener(private val project: Project) {
    fun open() {
        val fileManager = FileEditorManager.getInstance(project)
        val existing = fileManager.openFiles
            .filterIsInstance<DiffyPullRequestBoardVirtualFile>()
            .firstOrNull()
        if (existing != null) {
            LOG.debug("Focusing the existing PR Kanban tab")
            fileManager.requestOpenFile(
                existing,
                FileEditorOpenRequest.withFocus(requestFocus = true)
            )
            return
        }
        LOG.debug("Opening a new PR Kanban tab")
        fileManager.requestOpenFile(
            DiffyPullRequestBoardVirtualFile(project = project),
            FileEditorOpenRequest.withFocus(requestFocus = true)
        )
    }

    companion object {
        private val LOG = logger<DiffyPullRequestBoardEditorOpener>()

        fun getInstance(project: Project): DiffyPullRequestBoardEditorOpener {
            return project.service()
        }
    }
}