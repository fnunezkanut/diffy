package com.github.fnunezkanut.bbcloud.ui.gitview

import com.intellij.openapi.application.EDT
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Restores tool windows that the Visual Git panel hid before the IDE closed, hides the panel because `visual.git` is
 * not restored across restarts, and initializes the Visual Git stripe availability.
 */
class GitViewSidebarSwapStartupActivity : ProjectActivity {
    override suspend fun execute(project: Project) {
        withContext(Dispatchers.EDT) {
            GitViewSidebarToolWindowController.getInstance(project).restoreAfterStartup()
        }
    }
}