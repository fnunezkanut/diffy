package com.github.fnunezkanut.bbcloud.ui.main

import com.github.fnunezkanut.bbcloud.bitbucket.ActivityUser
import com.github.fnunezkanut.bbcloud.bitbucket.InlineCommentSide
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestComment
import com.github.fnunezkanut.bbcloud.bitbucket.TimelineEntry
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.time.Instant

@Tag("unit")
class ReviewPromptCommentMapperTest {
    private fun comment(
        id: Long,
        raw: String? = "text",
        html: String = "<p>html</p>",
        author: ActivityUser? = ActivityUser(uuid = null, displayName = "Alice", avatarUrl = null),
        createdOn: String = "2026-11-10T09:15:00Z",
        path: String? = null,
        line: Int? = null
    ): PullRequestComment {
        return PullRequestComment(
            id = id,
            parentId = null,
            createdOn = Instant.parse(createdOn),
            author = author,
            html = html,
            inlinePath = path,
            inlineLine = line,
            inlineSide = if (path != null) InlineCommentSide.AFTER else null,
            isResolved = false,
            isDeleted = false,
            isPending = false,
            raw = raw
        )
    }

    private fun thread(root: PullRequestComment): TimelineEntry.CommentThread {
        return TimelineEntry.CommentThread(root = root, replies = emptyList())
    }

    private fun map(vararg threads: TimelineEntry.CommentThread, isTruncated: Boolean = false): ReviewPromptComments.Loaded {
        return ReviewPromptCommentMapper.fromThreads(
            threads = threads.toList(),
            isTruncated = isTruncated,
            toPlainText = { html -> html.replace(Regex("<[^>]*>"), "") }
        )
    }

    @Test
    fun `fromThreads - should prefer raw Markdown over HTML`() {
        // GIVEN
        val input = thread(comment(id = 1, raw = "**bold**", html = "<p>bold</p>"))

        // WHEN
        val result = map(input)

        // THEN
        result.threads.single().comments.single().text shouldBe "**bold**"
    }

    @Test
    fun `fromThreads - should use plain text from HTML when raw is missing`() {
        // GIVEN
        val input = thread(comment(id = 1, raw = null, html = "<p>plain</p>"))

        // WHEN
        val result = map(input)

        // THEN
        result.threads.single().comments.single().text shouldBe "plain"
    }

    @Test
    fun `fromThreads - should use Unknown for a missing author`() {
        // GIVEN
        val input = thread(comment(id = 1, author = null))

        // WHEN
        val result = map(input)

        // THEN
        result.threads.single().comments.single().author shouldBe "Unknown"
    }

    @Test
    fun `fromThreads - should keep each comment's creation time`() {
        // GIVEN
        val input = thread(comment(id = 1, createdOn = "2026-11-10T09:15:42Z"))

        // WHEN
        val result = map(input)

        // THEN
        result.threads.single().comments.single().createdOn shouldBe Instant.parse("2026-11-10T09:15:42Z")
    }

    @Test
    fun `fromThreads - should order inline threads by path and line before general threads`() {
        // GIVEN
        val general = thread(comment(id = 1, raw = "general"))
        val b = thread(comment(id = 2, raw = "b", path = "src/B.kt", line = 1))
        val a20 = thread(comment(id = 3, raw = "a20", path = "src/A.kt", line = 20))
        val a5 = thread(comment(id = 4, raw = "a5", path = "src/A.kt", line = 5))

        // WHEN
        val result = map(general, b, a20, a5)

        // THEN
        result.threads.map { it.comments.single().text } shouldBe listOf("a5", "a20", "b", "general")
    }

    @Test
    fun `fromThreads - should skip threads with only blank text`() {
        // GIVEN
        val blank = thread(comment(id = 1, raw = "  ", html = "<p> </p>"))
        val real = thread(comment(id = 2, raw = "real"))

        // WHEN
        val result = map(blank, real)

        // THEN
        result.threads.size shouldBe 1
    }

    @Test
    fun `fromThreads - should keep the truncation flag and the thread location`() {
        // GIVEN
        val input = thread(comment(id = 1, path = "src/A.kt", line = 7))

        // WHEN
        val result = map(input, isTruncated = true)

        // THEN
        assertSoftly {
            result.isTruncated shouldBe true
            result.threads.single().path shouldBe "src/A.kt"
            result.threads.single().line shouldBe 7
            result.threads.single().side shouldBe InlineCommentSide.AFTER
        }
    }
}