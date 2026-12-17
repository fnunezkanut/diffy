package com.github.fnunezkanut.bbcloud.ui.pullrequest.board

import com.github.fnunezkanut.bbcloud.config.DiffyConfigurationService
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.DumbAwareAction

/**
 * The "PR Kanban" button in the main toolbar, directly after PR Overview. It is visible once a workspace slug is
 * configured and opens the one `kanban.pr` tab of the current project.
 */
internal class OpenPullRequestBoardAction : DumbAwareAction() {
    override fun getActionUpdateThread(): ActionUpdateThread {
        return ActionUpdateThread.BGT
    }

    override fun update(event: AnActionEvent) {
        event.presentation.isEnabledAndVisible = event.project != null &&
            DiffyConfigurationService.getInstance().workspaceSlugOrNull() != null
        event.presentation.putClientProperty(ActionUtil.SHOW_TEXT_IN_TOOLBAR, true)
    }

    override fun actionPerformed(event: AnActionEvent) {
        val project = event.project ?: return
        LOG.info("User clicked PR Kanban in the main toolbar")
        DiffyPullRequestBoardEditorOpener.getInstance(project = project).open()
    }

    companion object {
        private val LOG = logger<OpenPullRequestBoardAction>()
    }
}