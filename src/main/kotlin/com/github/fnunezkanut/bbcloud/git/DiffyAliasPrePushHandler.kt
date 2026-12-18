package com.github.fnunezkanut.bbcloud.git

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.intellij.dvcs.push.PrePushHandler
import com.intellij.dvcs.push.PushInfo
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.project.Project
import git4idea.push.GitPushTarget

/**
 * Aborts an IntelliJ push whose target is a separate local pull request review branch (`diffy/pr<N>__<branch>`).
 *
 * The branch exists only in this repository, so pushing it would create a `diffy/...` branch on the remote and could
 * confuse Bitbucket and Jira. The guard is always active: aliases created before the setting was turned off must stay
 * protected. The pure [blockedTargets] decision is unit-tested; the handler itself only reads the push specs.
 */
class DiffyAliasPrePushHandler : PrePushHandler {
    override fun getPresentableName(): String {
        return DiffyBundle.message("push.aliasGuard.name")
    }

    override fun handle(project: Project, pushInfos: List<PushInfo>, indicator: ProgressIndicator): PrePushHandler.Result {
        val targetBranches = pushInfos.mapNotNull { pushInfo ->
            (pushInfo.pushSpec.target as? GitPushTarget)?.branch?.nameForRemoteOperations
        }
        val blocked = blockedTargets(targetBranchNames = targetBranches)
        if (blocked.isEmpty()) {
            return PrePushHandler.Result.OK
        }
        LOG.info("Blocked a push to separate pull request review branch(es): ${blocked.joinToString(", ")}")
        val notification = NotificationGroupManager.getInstance()
            .getNotificationGroup(NOTIFICATION_GROUP_ID)
            .createNotification(
                DiffyBundle.message("push.aliasGuard.title"),
                DiffyBundle.message("push.aliasGuard.blocked", blocked.joinToString(", ")),
                NotificationType.WARNING
            )
        notification.notify(project)
        return PrePushHandler.Result.ABORT
    }

    companion object {
        private val LOG = logger<DiffyAliasPrePushHandler>()
        private const val NOTIFICATION_GROUP_ID = "Diffy"

        /** The distinct target branch names of [targetBranchNames] that must not be pushed. */
        fun blockedTargets(targetBranchNames: List<String>): List<String> {
            return targetBranchNames
                .filter { branchName -> PrWorktreeBranchNaming.isAnyPullRequestAlias(branchName = branchName) }
                .distinct()
        }
    }
}