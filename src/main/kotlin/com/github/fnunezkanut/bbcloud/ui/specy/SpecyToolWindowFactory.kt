package com.github.fnunezkanut.bbcloud.ui.specy

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory

/**
 * Hosts the Specy panel on the right, titled "Specy: Plan -> Build with Kiro". The platform asks [shouldBeAvailable]
 * once, before kiro-cli is checked, so the stripe button starts hidden and [DiffySpecyService] makes it available in
 * every project window with a root once a working `kiro-cli` is set up.
 */
class SpecyToolWindowFactory :
    ToolWindowFactory,
    DumbAware {
    override fun shouldBeAvailable(project: Project): Boolean {
        return false
    }

    override fun init(toolWindow: ToolWindow) {
        toolWindow.stripeTitle = DiffyBundle.message("specy.title")
        val project = toolWindow.project
        if (!project.isDisposed) {
            DiffySpecyService.getInstance(project = project).applyAvailability(toolWindow = toolWindow)
        }
    }

    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        LOG.debug("Creating the Specy tool window content")
        val content = toolWindow.contentManager.factory.createContent(DiffySpecyService.getInstance(project = project).contentHost, null, false)
        content.isCloseable = false
        toolWindow.contentManager.addContent(content)
        toolWindow.setTitleActions(listOf(SpecyNewPlanAction()))
    }

    companion object {
        const val TOOL_WINDOW_ID = "Specy"

        private val LOG = logger<SpecyToolWindowFactory>()
    }
}