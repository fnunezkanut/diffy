package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.DumbAwareAction

/**
 * The git icon with the "Visual git" label on the right of the main toolbar (and the Git main menu entry). It is
 * visible only when the project has a git repository with a Bitbucket Cloud remote, and it opens the
 * `<project>.bitbucket` tab. The classic UI has no `MainToolbarRight` group, so there the action is reached through
 * the Git menu and Find Action.
 *
 * TODO 1.20.0: the button is hidden for the 1.19.0 release. Set [VISIBLE_IN_UI] to `true` to show it again, and move
 * the "Visual git" entries back from the CHANGELOG "Unreleased (1.20.0)" section and into `plugin.xml` change-notes.
 */
internal class OpenBitbucketGitViewAction : DumbAwareAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(event: AnActionEvent) {
        val project = event.project
        event.presentation.isEnabledAndVisible = VISIBLE_IN_UI && project != null && !project.isDisposed &&
            BitbucketGitViewRepositoryLocator.getInstance(project).current() != null
        if (event.isFromActionToolbar) {
            // On the main toolbar the button shows a short label next to the icon; the Git menu keeps the full name.
            event.presentation.text = DiffyBundle.message("action.Diffy.GitView.Open.toolbarText")
            event.presentation.putClientProperty(ActionUtil.SHOW_TEXT_IN_TOOLBAR, true)
        }
    }

    override fun actionPerformed(event: AnActionEvent) {
        val project = event.project ?: return
        LOG.info("User opened the Bitbucket git view from ${event.place}")
        val repository = BitbucketGitViewRepositoryLocator.getInstance(project).current()
        if (repository == null) {
            LOG.info("Bitbucket git view not opened: the project has no Bitbucket repository")
            return
        }
        DiffyGitViewEditorOpener.getInstance(project).open(repository = repository)
    }

    companion object {
        /** TODO 1.20.0: set to `true` to show the "Visual git" button and Git menu entry again. */
        internal const val VISIBLE_IN_UI = false

        private val LOG = logger<OpenBitbucketGitViewAction>()
    }
}