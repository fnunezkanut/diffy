package com.github.fnunezkanut.bbcloud.git

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import java.nio.file.Path

/**
 * The production [RebaseBackupPruneNotifier]. It posts one balloon per clone per pass in the Diffy notification group,
 * on the open project of the clone when there is one.
 */
internal class BalloonRebaseBackupPruneNotifier(private val openProjectLocator: OpenProjectLocator = OpenProjectLocatorImpl()) : RebaseBackupPruneNotifier {
    override fun notifyPruned(root: Path, repoSlug: String, pullRequestIds: List<Long>) {
        val project = openProjectLocator.findOpenProjectForPath(path = root)
        val ids = pullRequestIds.joinToString(separator = ", ") { id -> "#$id" }
        val content = DiffyBundle.message("rebaseBackup.prune.notification", repoSlug, ids)
        ApplicationManager.getApplication().invokeLater { notify(project = project, content = content) }
    }

    private fun notify(project: Project?, content: String) {
        if (project?.isDisposed == true) {
            return
        }
        NotificationGroupManager.getInstance()
            .getNotificationGroup(NOTIFICATION_GROUP_ID)
            .createNotification(content, NotificationType.INFORMATION)
            .notify(project)
    }

    companion object {
        private const val NOTIFICATION_GROUP_ID = "Diffy"
    }
}