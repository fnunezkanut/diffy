package com.github.fnunezkanut.bbcloud.review

import com.github.fnunezkanut.bbcloud.git.SyncNowOutcome
import com.intellij.notification.NotificationGroupManager
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project

/** Shows the balloon of a finished "Sync now", on the EDT. */
internal object SyncNowNotifier {
    private const val NOTIFICATION_GROUP_ID = "Diffy"

    fun notify(project: Project, state: BehindDestinationBarUiState, outcome: SyncNowOutcome) {
        val notification = syncNowNotificationOf(state = state, outcome = outcome) ?: return
        ApplicationManager.getApplication().invokeLater {
            if (project.isDisposed) {
                return@invokeLater
            }
            NotificationGroupManager.getInstance()
                .getNotificationGroup(NOTIFICATION_GROUP_ID)
                .createNotification(notification.title, notification.content.orEmpty(), notification.type)
                .notify(project)
        }
    }
}