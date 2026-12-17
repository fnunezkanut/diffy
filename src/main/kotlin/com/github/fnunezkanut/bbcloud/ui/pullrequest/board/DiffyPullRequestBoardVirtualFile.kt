package com.github.fnunezkanut.bbcloud.ui.pullrequest.board

import com.intellij.openapi.fileEditor.FileEditorManagerKeys
import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.project.Project
import com.intellij.testFramework.LightVirtualFile

/**
 * The in-memory virtual file behind the `kanban.pr` PR Kanban tab. The default [LightVirtualFile] file system is not
 * persistent, so the tab is not restored after an IDE restart (decision 12a). Reopening the board is one click.
 */
class DiffyPullRequestBoardVirtualFile(private val project: Project) : LightVirtualFile(FILE_NAME, DiffyPullRequestBoardFileType, "") {
    init {
        putUserData(FileEditorManagerKeys.FORBID_TAB_SPLIT, true)
    }

    override fun getFileType(): FileType {
        return DiffyPullRequestBoardFileType
    }

    override fun getName(): String {
        return FILE_NAME
    }

    override fun isWritable(): Boolean {
        return false
    }

    override fun isValid(): Boolean {
        return project.isOpen && !project.isDisposed
    }

    companion object {
        const val FILE_NAME = "kanban.pr"
    }
}