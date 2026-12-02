package com.github.fnunezkanut.bbcloud.ui.main

import com.github.fnunezkanut.bbcloud.bitbucket.InlineCommentSide
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestComment
import com.github.fnunezkanut.bbcloud.bitbucket.TimelineEntry
import kotlin.time.Instant

/** One comment of an existing thread, as quoted in the review prompt. [text] is plain text or Markdown. */
data class ReviewPromptComment(val author: String, val createdOn: Instant, val text: String)

/** One existing thread. [path] is null for a general (pull request level) comment; [line] is null for a file-level comment. */
data class ReviewPromptThread(
    val path: String?,
    val line: Int?,
    val lineEnd: Int?,
    val side: InlineCommentSide?,
    val isResolved: Boolean,
    val comments: List<ReviewPromptComment>
)

/** The existing comments handed to the review prompt. */
sealed interface ReviewPromptComments {
    /** The conversation did not load or failed. */
    data object Unavailable : ReviewPromptComments

    /** [isTruncated] is true when Bitbucket's page limit was reached. */
    data class Loaded(val threads: List<ReviewPromptThread>, val isTruncated: Boolean) : ReviewPromptComments
}

/** Maps the Activity timeline threads to the plain model the review prompt quotes. */
internal object ReviewPromptCommentMapper {
    private const val UNKNOWN_AUTHOR = "Unknown"

    /** [toPlainText] turns Bitbucket HTML into plain text; it is injected so the mapper has no IntelliJ dependency. */
    fun fromThreads(threads: List<TimelineEntry.CommentThread>, isTruncated: Boolean, toPlainText: (String) -> String): ReviewPromptComments.Loaded {
        val mapped = threads
            .map { thread -> toPromptThread(thread = thread, toPlainText = toPlainText) }
            .filter { thread -> thread.comments.any { comment -> comment.text.isNotBlank() } }
        val inline = mapped
            .filter { thread -> thread.path != null }
            .sortedWith(
                compareBy<ReviewPromptThread> { thread -> thread.path }
                    .thenBy(nullsLast()) { thread -> thread.line }
            )
        val general = mapped
            .filter { thread -> thread.path == null }
            .sortedBy { thread -> thread.comments.first().createdOn }
        return ReviewPromptComments.Loaded(threads = inline + general, isTruncated = isTruncated)
    }

    private fun toPromptThread(thread: TimelineEntry.CommentThread, toPlainText: (String) -> String): ReviewPromptThread {
        val root = thread.root
        return ReviewPromptThread(
            path = root.inlinePath,
            line = root.inlineLine,
            lineEnd = root.inlineLineEnd,
            side = root.inlineSide,
            isResolved = root.isResolved,
            comments = (listOf(root) + thread.replies).map { comment ->
                toPromptComment(comment = comment, toPlainText = toPlainText)
            }
        )
    }

    private fun toPromptComment(comment: PullRequestComment, toPlainText: (String) -> String): ReviewPromptComment {
        val raw = comment.raw
        val text = if (raw.isNullOrBlank()) toPlainText(comment.html) else raw
        return ReviewPromptComment(
            author = comment.author?.displayName ?: UNKNOWN_AUTHOR,
            createdOn = comment.createdOn,
            text = text
        )
    }
}