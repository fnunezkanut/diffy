package com.github.fnunezkanut.bbcloud.ui.gitview

import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory

/**
 * Hosts the Visual Git sidebar. The stripe button is available whenever the project has at least one git repository;
 * [GitViewSidebarToolWindowController] updates `ToolWindow.setAvailable` when the repository list changes.
 */
class GitViewSidebarToolWindowFactory :
    ToolWindowFactory,
    DumbAware {
    override fun shouldBeAvailable(project: Project): Boolean {
        // The platform calls this once. Keep isApplicableAsync at its default true so the tool window stays
        // registered and the controller can make it available when the first repository appears.
        return GitViewRepositoryLocator.getInstance(project).hasRepositories()
    }

    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        LOG.debug("Creating the Visual Git sidebar tool window content")
        val controller = GitViewSidebarToolWindowController.getInstance(project)
        val content = toolWindow.contentManager.factory.createContent(controller.contentHost, null, false)
        content.isCloseable = false
        toolWindow.contentManager.addContent(content)
    }

    companion object {
        const val TOOL_WINDOW_ID = "Diffy - Visual Git"

        private val LOG = logger<GitViewSidebarToolWindowFactory>()
    }
}