package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.intellij.openapi.fileEditor.FileEditorManagerKeys
import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.project.Project
import com.intellij.testFramework.LightVirtualFile

/**
 * The in-memory virtual file behind one `<project>.bitbucket` tab. It carries the [repository] the tab shows. It uses
 * the default non-persistent [LightVirtualFile] file system, so the tab is not restored after an IDE restart.
 */
class DiffyGitViewVirtualFile(private val project: Project, val repository: BitbucketGitViewRepository) :
    LightVirtualFile(DiffyBundle.message("gitView.tab.title", project.name), DiffyGitViewFileType, "") {
    init {
        putUserData(FileEditorManagerKeys.FORBID_TAB_SPLIT, true)
    }

    override fun getFileType(): FileType {
        return DiffyGitViewFileType
    }

    override fun isWritable(): Boolean {
        return false
    }

    override fun isValid(): Boolean {
        return project.isOpen && !project.isDisposed
    }
}