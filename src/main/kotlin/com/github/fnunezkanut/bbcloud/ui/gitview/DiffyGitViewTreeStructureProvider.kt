package com.github.fnunezkanut.bbcloud.ui.gitview

import com.intellij.ide.projectView.ProjectViewNode
import com.intellij.ide.projectView.TreeStructureProvider
import com.intellij.ide.projectView.ViewSettings
import com.intellij.ide.projectView.impl.nodes.PsiDirectoryNode
import com.intellij.ide.util.treeView.AbstractTreeNode
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project

/**
 * Adds a persistent `visual.git` leaf at the project content root, so Visual Git has a file-like entry in the Project
 * View even when its editor tab is closed.
 */
class DiffyGitViewTreeStructureProvider(private val project: Project) :
    TreeStructureProvider,
    DumbAware {
    override fun modify(parent: AbstractTreeNode<*>, children: Collection<AbstractTreeNode<*>>, settings: ViewSettings?): Collection<AbstractTreeNode<*>> {
        if (parent !is PsiDirectoryNode) {
            return children
        }
        val basePath = project.basePath ?: return children
        val parentPath = parent.virtualFile?.path ?: return children
        if (parentPath != basePath) {
            return children
        }

        return injectVisualGitNode(
            children = children,
            nodeFactory = {
                DiffyGitViewProjectViewNode(
                    project = project,
                    gitViewFile = DiffyGitViewVirtualFile(project = project),
                    settings = settings
                )
            }
        )
    }

    companion object {
        private val LOG = logger<DiffyGitViewTreeStructureProvider>()

        /**
         * Appends a node built by [nodeFactory] unless the Project View already contains a Visual Git file node.
         * Keeping the node construction behind a factory lets the placement and dedupe rule be unit-tested without
         * constructing a live [ProjectViewNode].
         */
        fun injectVisualGitNode(children: Collection<AbstractTreeNode<*>>, nodeFactory: () -> AbstractTreeNode<*>): Collection<AbstractTreeNode<*>> {
            val alreadyPresent = children.any { child -> representsVisualGitFile(child) }
            if (alreadyPresent) {
                return children
            }
            LOG.debug("Added visual.git node to the Project View")
            return children + nodeFactory()
        }

        private fun representsVisualGitFile(child: AbstractTreeNode<*>): Boolean {
            val childFile = (child as? ProjectViewNode<*>)?.virtualFile
            return childFile is DiffyGitViewVirtualFile
        }
    }
}