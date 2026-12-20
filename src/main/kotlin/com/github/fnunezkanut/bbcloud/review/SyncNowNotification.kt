package com.github.fnunezkanut.bbcloud.review

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.git.SyncNowBlockReason
import com.github.fnunezkanut.bbcloud.git.SyncNowOutcome
import com.intellij.notification.NotificationType

/** What a balloon after "Sync now" says. */
data class SyncNowNotification(val title: String, val content: String?, val type: NotificationType)

/** Builds the balloon of a finished sync from [outcome], or null when nothing should be shown. */
internal fun syncNowNotificationOf(state: BehindDestinationBarUiState, outcome: SyncNowOutcome): SyncNowNotification? {
    return when (outcome) {
        is SyncNowOutcome.Pushed -> {
            SyncNowNotification(
                title = DiffyBundle.message(
                    "worktree.behindDestinationBar.syncNow.success.title",
                    state.destinationBranch,
                    state.sourceBranch
                ),
                content = null,
                type = NotificationType.INFORMATION
            )
        }
        SyncNowOutcome.AlreadyUpToDate -> {
            SyncNowNotification(
                title = DiffyBundle.message(
                    "worktree.behindDestinationBar.syncNow.upToDate",
                    state.destinationBranch
                ),
                content = null,
                type = NotificationType.INFORMATION
            )
        }
        is SyncNowOutcome.NotReady -> {
            SyncNowNotification(
                title = DiffyBundle.message("worktree.behindDestinationBar.syncNow.failed.title"),
                content = notReadyMessage(state = state, reason = outcome.reason),
                type = NotificationType.WARNING
            )
        }
        SyncNowOutcome.FetchFailed -> {
            SyncNowNotification(
                title = DiffyBundle.message("worktree.behindDestinationBar.syncNow.failed.title"),
                content = DiffyBundle.message(
                    "worktree.behindDestinationBar.syncNow.fetchFailed",
                    state.destinationBranch,
                    state.sourceBranch
                ),
                type = NotificationType.WARNING
            )
        }
        SyncNowOutcome.Conflicts -> {
            SyncNowNotification(
                title = DiffyBundle.message("worktree.behindDestinationBar.syncNow.failed.title"),
                content = DiffyBundle.message(
                    "worktree.behindDestinationBar.syncNow.conflicts",
                    state.destinationBranch,
                    state.sourceBranch
                ),
                type = NotificationType.WARNING
            )
        }
        SyncNowOutcome.CheckFailed -> {
            SyncNowNotification(
                title = DiffyBundle.message("worktree.behindDestinationBar.syncNow.failed.title"),
                content = DiffyBundle.message("worktree.behindDestinationBar.syncNow.checkFailed"),
                type = NotificationType.WARNING
            )
        }
        is SyncNowOutcome.MergeFailed -> {
            SyncNowNotification(
                title = DiffyBundle.message("worktree.behindDestinationBar.syncNow.mergeFailed.title"),
                content = DiffyBundle.message(
                    if (outcome.aborted) {
                        "worktree.behindDestinationBar.syncNow.mergeFailed.aborted"
                    } else {
                        "worktree.behindDestinationBar.syncNow.mergeFailed.notAborted"
                    },
                    detailOrGeneric(gitMessage = outcome.gitMessage)
                ),
                type = NotificationType.ERROR
            )
        }
        is SyncNowOutcome.PushFailed -> {
            SyncNowNotification(
                title = DiffyBundle.message("worktree.behindDestinationBar.syncNow.pushFailed.title"),
                content = DiffyBundle.message(
                    "worktree.behindDestinationBar.syncNow.pushFailed",
                    detailOrGeneric(gitMessage = outcome.gitMessage)
                ),
                type = NotificationType.ERROR
            )
        }
    }
}

/**
 * Removes the userinfo of URLs from git output, so a push failure cannot show a token embedded in a remote URL.
 * For example `https://user:token@host/path` becomes `https://{redacted}@host/path`.
 */
internal fun redactUrlCredentials(text: String): String {
    return URL_CREDENTIALS.replace(text) { match -> "${match.groupValues[1]}***@" }
}

private fun notReadyMessage(state: BehindDestinationBarUiState, reason: SyncNowBlockReason): String {
    return when (reason) {
        SyncNowBlockReason.NoRepository -> {
            DiffyBundle.message("worktree.behindDestinationBar.syncNow.reason.noRepository")
        }
        SyncNowBlockReason.OperationInProgress -> {
            DiffyBundle.message("worktree.behindDestinationBar.syncNow.reason.operationInProgress")
        }
        SyncNowBlockReason.DetachedHead -> {
            DiffyBundle.message("worktree.behindDestinationBar.syncNow.reason.detachedHead")
        }
        SyncNowBlockReason.UncommittedChanges -> {
            DiffyBundle.message("worktree.behindDestinationBar.syncNow.reason.uncommittedChanges")
        }
        SyncNowBlockReason.UnsavedDocuments -> {
            DiffyBundle.message("worktree.behindDestinationBar.syncNow.reason.unsavedDocuments")
        }
        SyncNowBlockReason.BranchNotInSyncWithRemote -> {
            DiffyBundle.message("worktree.behindDestinationBar.syncNow.reason.notInSync", state.sourceBranch)
        }
        SyncNowBlockReason.Busy -> {
            DiffyBundle.message("worktree.behindDestinationBar.syncNow.reason.busy")
        }
    }
}

/** The redacted git line, or a generic text so a message with a `{0}` placeholder never shows an empty detail. */
private fun detailOrGeneric(gitMessage: String?): String {
    val detail = gitMessage
        ?.let { message -> redactUrlCredentials(message) }
        ?.takeIf { message -> message.isNotBlank() }
    return detail ?: DiffyBundle.message("worktree.behindDestinationBar.syncNow.noDetail")
}

private val URL_CREDENTIALS = Regex("([a-zA-Z][a-zA-Z0-9+.-]*://)[^/@\\s]+@")