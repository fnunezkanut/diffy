@file:Suppress("ktlint:standard:function-naming")

package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.toolwindow.DiffyToolWindowIdLabel
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import org.jetbrains.jewel.bridge.addComposeTab

/**
 * Hosts the `Diffy - Branch Comparison` tool window, a left-docked panel with the file tree of the comparison the user
 * chose with Compare with main or Compare with main tip. It starts unavailable; the service calls `setAvailable(true)`
 * on the first comparison.
 */
class GitViewBranchComparisonToolWindowFactory :
    ToolWindowFactory,
    DumbAware {
    override fun shouldBeAvailable(project: Project): Boolean {
        // The platform evaluates this once. The service makes the tool window available when a comparison is shown.
        return false
    }

    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        LOG.debug("Creating the Branch Comparison tool window content")
        // Must run before addComposeTab: the platform evaluates the property only while rebuilding the header.
        DiffyToolWindowIdLabel.hide(toolWindow.component)
        val service = GitViewBranchComparisonToolWindowService.getInstance(project)
        toolWindow.addComposeTab(
            tabDisplayName = service.currentTabTitle
                ?: DiffyBundle.message("gitView.compareMain.toolWindow.tabTitle.fallback"),
            isLockable = false,
            isCloseable = false
        ) {
            GitViewBranchComparisonScreen(service = service)
        }
    }

    companion object {
        const val TOOL_WINDOW_ID = "Diffy - Branch Comparison"

        private val LOG = logger<GitViewBranchComparisonToolWindowFactory>()
    }
}