package com.github.fnunezkanut.bbcloud.toolwindow

import com.github.fnunezkanut.bbcloud.ui.DiffyToolWindowPanel
import com.github.fnunezkanut.bbcloud.ui.components.DiffyPluginIcons
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory

class DiffyToolWindowFactory : ToolWindowFactory {
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        thisLogger().debug("Creating Diffy - Bitbucket PR Review tool window content for project ${project.name}")
        toolWindow.setIcon(DiffyPluginIcons.prIcon)
        val panel = project.service<DiffyToolWindowPanel>()
        // Must run before any content is added: the platform evaluates this only while rebuilding the header, so setting
        // it later leaves the tool window name in the header until an unrelated event rebuilds it.
        DiffyToolWindowIdLabel.hide(toolWindow.component)
        val contentManager = toolWindow.contentManager
        val contents = panel.createContents()
        val currentProjectContent = contents.first()
        contents.forEach { content ->
            contentManager.addContent(content)
        }
        panel.bind(contentManager = contentManager, parentDisposable = currentProjectContent)
        // All contents share the one panel and are disposed together with the tool window, so a single
        // registration covers the whole header.
        Disposer.register(currentProjectContent) {
            panel.disposePanel()
        }
    }

    companion object {
        const val TOOL_WINDOW_ID = "Diffy - Bitbucket PR Review"
    }
}