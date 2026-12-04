package com.github.fnunezkanut.bbcloud.ui.gitview

import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorOpenRequest
import com.intellij.openapi.project.Project

/**
 * Opens the `<project>.bitbucket` tab for a repository. When a tab for the same repository root is already open it is
 * focused and refreshed instead.
 */
@Service(Service.Level.PROJECT)
class DiffyGitViewEditorOpener(private val project: Project) {
    fun open(repository: BitbucketGitViewRepository) {
        val fileManager = FileEditorManager.getInstance(project)
        val existing = fileManager.openFiles
            .filterIsInstance<DiffyGitViewVirtualFile>()
            .firstOrNull { file -> file.repository.root == repository.root }
        if (existing != null) {
            LOG.debug("Focusing the existing Bitbucket git view tab")
            fileManager.requestOpenFile(existing, FileEditorOpenRequest.withFocus(requestFocus = true))
            fileManager.getEditors(existing)
                .filterIsInstance<DiffyGitViewFileEditor>()
                .forEach { editor -> editor.reload() }
            return
        }
        LOG.debug("Opening a new Bitbucket git view tab")
        fileManager.requestOpenFile(
            DiffyGitViewVirtualFile(project = project, repository = repository),
            FileEditorOpenRequest.withFocus(requestFocus = true)
        )
    }

    companion object {
        private val LOG = logger<DiffyGitViewEditorOpener>()

        fun getInstance(project: Project): DiffyGitViewEditorOpener {
            return project.service()
        }
    }
}