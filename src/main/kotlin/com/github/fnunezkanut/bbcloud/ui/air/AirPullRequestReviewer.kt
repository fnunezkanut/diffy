package com.github.fnunezkanut.bbcloud.ui.air

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.ui.main.AiPullRequestRequest
import com.github.fnunezkanut.bbcloud.ui.main.AirReviewPullRequestPrompt
import com.github.fnunezkanut.bbcloud.ui.main.ReviewPromptComments
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project

/** Builds the "Review this PR with AI" prompt and puts it into a new Air chat thread, without submitting it. */
internal object AirPullRequestReviewer {
    private const val NOTIFICATION_GROUP_ID = "Diffy"

    private val LOG = logger<AirPullRequestReviewer>()

    /** Call it on the EDT from the button click. */
    fun review(project: Project?, request: AiPullRequestRequest, comments: ReviewPromptComments) {
        if (project == null) {
            LOG.info("Review this PR with AI ignored for pull request #${request.pullRequestId}: no project")
            return
        }
        val text = AirReviewPullRequestPrompt.build(
            request = request,
            repositoryPath = project.basePath,
            comments = comments
        )
        LOG.debug(
            "Sending the review prompt for pull request #${request.pullRequestId} to a new Air chat; " +
                "comments: ${describe(comments = comments)}"
        )
        AirChatBridge.sendToNewChatInput(project = project, text = text, label = AirChatBridge.REVIEW_LABEL) { outcome ->
            if (outcome == AirSendOutcome.CopiedToClipboard) {
                NotificationGroupManager.getInstance()
                    .getNotificationGroup(NOTIFICATION_GROUP_ID)
                    .createNotification(DiffyBundle.message("air.review.copiedToClipboard"), NotificationType.WARNING)
                    .notify(project)
            }
        }
    }

    private fun describe(comments: ReviewPromptComments): String {
        return when (comments) {
            ReviewPromptComments.Unavailable -> "unavailable"
            is ReviewPromptComments.Loaded -> "${comments.threads.size} threads"
        }
    }
}