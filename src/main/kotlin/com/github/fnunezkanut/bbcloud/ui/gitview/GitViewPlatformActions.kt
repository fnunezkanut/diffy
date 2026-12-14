package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.intellij.ide.DataManager
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUiKind
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.CustomizedDataContext
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import javax.swing.JComponent

/**
 * The IntelliJ actions the git view can delegate to. Pull is the fallback when the toolbar's own pull decision is
 * unclear; Fetch, Merge and Tag are run directly. Branch and Push open native Diffy dialogs instead; stashing is done
 * from the pending files header.
 */
enum class GitViewPlatformAction(val actionId: String) {
    PULL("Git.Pull"),
    FETCH("Git.Fetch"),
    MERGE("Git.Merge"),
    TAG("Git.CreateNewTag"),
    RESOLVE_CONFLICTS("Git.ResolveConflicts")
}

/**
 * Runs IntelliJ actions for the git view. Actions are looked up by id at runtime, so a
 * missing or renamed action only hides its button. The data context carries the project and the repository root, so
 * Git4Idea actions that look at the selected file pick the repository the tab shows.
 */
class GitViewPlatformActions(private val project: Project, private val repository: GitViewRepository, private val contextComponent: () -> JComponent) {
    /** The actions that exist in this IDE. Looked up once, when the editor is built. */
    val available: Set<GitViewPlatformAction> = GitViewPlatformAction.entries
        .filter { action -> ActionManager.getInstance().getAction(action.actionId) != null }
        .toSet()

    fun invoke(action: GitViewPlatformAction) {
        LOG.info("User clicked ${action.actionId} in the Visual Git")
        val anAction = ActionManager.getInstance().getAction(action.actionId)
        if (anAction == null) {
            LOG.info("Visual Git action ${action.actionId} is not available in this IDE")
            notify(message = DiffyBundle.message("gitView.action.missing", action.actionId))
            return
        }
        val root = LocalFileSystem.getInstance().findFileByNioFile(repository.root)
        val dataContext = CustomizedDataContext.withSnapshot(DataManager.getInstance().getDataContext(contextComponent())) { sink ->
            sink[CommonDataKeys.PROJECT] = project
            if (root != null) {
                sink[CommonDataKeys.VIRTUAL_FILE] = root
                sink[CommonDataKeys.VIRTUAL_FILE_ARRAY] = arrayOf(root)
            }
        }
        val event = AnActionEvent.createEvent(anAction, dataContext, null, ACTION_PLACE, ActionUiKind.NONE, null)
        ActionUtil.performAction(anAction, event)
    }

    private fun notify(message: String) {
        NotificationGroupManager.getInstance()
            .getNotificationGroup(NOTIFICATION_GROUP)
            .createNotification(message, NotificationType.WARNING)
            .notify(project)
    }

    companion object {
        private val LOG = logger<GitViewPlatformActions>()
        const val ACTION_PLACE = "Diffy.GitView.Toolbar"
        private const val NOTIFICATION_GROUP = "Diffy"
    }
}