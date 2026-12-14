package com.github.fnunezkanut.bbcloud.ui.gitview

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.DumbAwareAction

/**
 * The Git main menu entry for Visual Git. It is visible in any project that has a git repository registered in the
 * IDE VCS mappings, and it opens the `visual.git` tab and the `Diffy - Visual Git` tool window. The action is also
 * available through Find Action; there is no main toolbar button because the tool window stripe button opens it.
 */
internal class OpenGitViewAction : DumbAwareAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(event: AnActionEvent) {
        val project = event.project
        event.presentation.isEnabledAndVisible = project != null && !project.isDisposed &&
            GitViewRepositoryLocator.getInstance(project).hasRepositories()
    }

    override fun actionPerformed(event: AnActionEvent) {
        val project = event.project ?: return
        LOG.info("User opened Visual Git from ${event.place}")
        if (!GitViewRepositoryLocator.getInstance(project).hasRepositories()) {
            LOG.info("Visual Git not opened: the project has no git repository")
            return
        }
        DiffyGitViewEditorOpener.getInstance(project).open()
    }

    companion object {
        private val LOG = logger<OpenGitViewAction>()
    }
}