package com.github.fnunezkanut.bbcloud.ui.gitview

import com.intellij.ide.projectView.PresentationData
import com.intellij.ide.projectView.ProjectViewNode
import com.intellij.ide.projectView.ViewSettings
import com.intellij.ide.util.treeView.AbstractTreeNode
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile

/**
 * A leaf node in the Project View that represents the `visual.git` tab at the project content root. It is backed by
 * the same [DiffyGitViewVirtualFile] as the editor tab, so navigating from the tree opens or focuses Visual Git.
 */
class DiffyGitViewProjectViewNode(project: Project, gitViewFile: DiffyGitViewVirtualFile, settings: ViewSettings?) :
    ProjectViewNode<DiffyGitViewVirtualFile>(project, gitViewFile, settings) {
    override fun getChildren(): Collection<AbstractTreeNode<*>> {
        return emptyList()
    }

    override fun contains(file: VirtualFile): Boolean {
        return file == value
    }

    override fun getVirtualFile(): VirtualFile {
        return value
    }

    override fun update(presentation: PresentationData) {
        presentation.presentableText = value.name
        presentation.setIcon(DiffyGitViewFileType.icon)
    }

    override fun isAlwaysLeaf(): Boolean {
        return true
    }

    override fun canNavigate(): Boolean {
        return true
    }

    override fun canNavigateToSource(): Boolean {
        return true
    }

    override fun navigate(requestFocus: Boolean) {
        val currentProject = project ?: return
        LOG.info("Opening Visual Git from the Project View")
        DiffyGitViewEditorOpener.getInstance(currentProject).open(requestFocus = requestFocus)
    }

    companion object {
        private val LOG = logger<DiffyGitViewProjectViewNode>()
    }
}