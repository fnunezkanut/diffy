package com.github.fnunezkanut.bbcloud.ui.pullrequest.editor

import com.github.fnunezkanut.bbcloud.config.DiffyConfigurationService
import com.github.fnunezkanut.bbcloud.project.PullRequestWorktreeLayout
import com.github.fnunezkanut.bbcloud.review.DiffyWorktreePullRequestContext
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project

/**
 * The "PR Overview" button on the right of the New UI main toolbar. It is visible only in a PR Work Tree whose
 * pull request is bound, and it opens the `<prNum>.pr` tab of that pull request, or selects and focuses the tab
 * when it is already open.
 *
 * Two action ids share this class: one after the Run/Debug widget (no Air) and one after the Air "New Session"
 * button (registered from `diffy-air.xml`). [placement] tells them apart. The classic UI has no `MainToolbarRight`
 * group, so there the action is reached through Find Action.
 */
internal open class OpenPullRequestOverviewAction
    @JvmOverloads
    constructor(
        private val placement: PullRequestOverviewPlacement = PullRequestOverviewPlacement.AfterRunWidget
    ) : DumbAwareAction() {
        override fun getActionUpdateThread(): ActionUpdateThread {
            return ActionUpdateThread.BGT
        }

        override fun update(event: AnActionEvent) {
            val pullRequestId = visiblePullRequestId(project = event.project)
            event.presentation.isEnabledAndVisible = pullRequestId != null
            event.presentation.putClientProperty(ActionUtil.SHOW_TEXT_IN_TOOLBAR, true)
        }

        override fun actionPerformed(event: AnActionEvent) {
            val project = event.project ?: return
            val pullRequestId = visiblePullRequestId(project = project)
            if (pullRequestId == null) {
                LOG.info("PR Overview not opened: the work tree has no bound pull request")
                return
            }
            LOG.info("User clicked PR Overview for pull request #$pullRequestId from ${event.place}")
            val result = project.service<DiffyPullRequestEditorOpener>().openById(pullRequestId = pullRequestId)
            if (result == PullRequestPageOpenResult.Failed) {
                LOG.info("PR Overview could not open pull request #$pullRequestId")
            }
        }

        private fun visiblePullRequestId(project: Project?): Long? {
            if (project == null || project.isDisposed) {
                return null
            }
            // Check the folder name first so an ordinary project never instantiates the work tree context service.
            val isPullRequestWorkTree =
                PullRequestWorktreeLayout.prNumberFromProjectBasePath(projectBasePath = project.basePath) != null
            val boundPullRequestId = if (isPullRequestWorkTree) {
                DiffyWorktreePullRequestContext.getInstance(project).binding?.pullRequestId
            } else {
                null
            }
            val inputs = PullRequestOverviewInputs(
                placement = placement,
                airNewSessionRegistered = ActionManager.getInstance().getAction(AIR_NEW_SESSION_ACTION_ID) != null,
                isPullRequestWorkTree = isPullRequestWorkTree,
                boundPullRequestId = boundPullRequestId,
                organizationUrlConfigured = DiffyConfigurationService.getInstance().organizationUrlOrNull() != null
            )
            return PullRequestOverviewVisibility.visiblePullRequestId(inputs = inputs)
        }

        companion object {
            private val LOG = logger<OpenPullRequestOverviewAction>()

            /** The "New Session" button the JetBrains Air plugin adds to `MainToolbarRight`. */
            private const val AIR_NEW_SESSION_ACTION_ID = "AgentThreads.MainToolbar.NewThread"
        }
    }

/** The "PR Overview" action registered after the Air "New Session" button, from `diffy-air.xml`. */
internal class OpenPullRequestOverviewAfterNewSessionAction : OpenPullRequestOverviewAction(placement = PullRequestOverviewPlacement.AfterNewSession)