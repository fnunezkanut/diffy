package com.github.fnunezkanut.bbcloud.ui.pullrequest.board

import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.fileEditor.FileEditorPolicy
import com.intellij.openapi.fileEditor.FileEditorProvider
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile

class DiffyPullRequestBoardFileEditorProvider :
    FileEditorProvider,
    DumbAware {
    override fun accept(project: Project, file: VirtualFile): Boolean {
        return file is DiffyPullRequestBoardVirtualFile
    }

    override fun createEditor(project: Project, file: VirtualFile): FileEditor {
        LOG.debug("Creating the PR Kanban editor")
        return DiffyPullRequestBoardFileEditor(
            project = project,
            file = file as DiffyPullRequestBoardVirtualFile
        )
    }

    override fun getEditorTypeId(): String {
        return EDITOR_TYPE_ID
    }

    override fun getPolicy(): FileEditorPolicy {
        return FileEditorPolicy.HIDE_DEFAULT_EDITOR
    }

    companion object {
        private val LOG = logger<DiffyPullRequestBoardFileEditorProvider>()
        const val EDITOR_TYPE_ID = "DiffyPullRequestBoard"
    }
}