package com.github.fnunezkanut.bbcloud.ui.main

import com.github.fnunezkanut.bbcloud.bitbucket.CommentChange
import com.github.fnunezkanut.bbcloud.bitbucket.CommentImageRejection
import com.github.fnunezkanut.bbcloud.bitbucket.CommentImageUploadResult
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestComment
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestConversation
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestTask
import com.github.fnunezkanut.bbcloud.bitbucket.TaskChange
import com.github.fnunezkanut.bbcloud.bitbucket.TimelineEntry
import com.intellij.openapi.project.Project
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.time.Instant

@Tag("unit")
class PullRequestConversationViewModelTest {
    @Test
    fun `showConversation - should not force scroll for an in-place refresh`() {
        // GIVEN
        val scope = CoroutineScope(SupervisorJob())
        val pullRequestId = 273L
        val viewModel = PullRequestConversationViewModel(
            pullRequestId = { pullRequestId },
            commentEditor = mockk(relaxed = true)
        )
        val conversation = emptyConversation()

        try {
            // WHEN
            viewModel.showConversation(conversation = conversation, coroutineScope = scope)
            viewModel.showConversation(
                conversation = conversation,
                coroutineScope = scope,
                inPlaceRefresh = true
            )

            // THEN
            assertSoftly {
                viewModel.state.value.scrollRequest?.force shouldBe false
                pullRequestId shouldBe 273L
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `showConversation - should force scroll after a full reset`() {
        // GIVEN
        val scope = CoroutineScope(SupervisorJob())
        val viewModel = PullRequestConversationViewModel(
            pullRequestId = { 273L },
            commentEditor = mockk(relaxed = true)
        )
        val conversation = emptyConversation()

        try {
            viewModel.showConversation(conversation = conversation, coroutineScope = scope)
            viewModel.reset()

            // WHEN
            viewModel.showConversation(conversation = conversation, coroutineScope = scope)

            // THEN
            viewModel.state.value.scrollRequest?.force shouldBe true
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `showConversation - should force the scroll request when forceScrollToTop is set on an in-place refresh`() {
        // GIVEN a pull request that is already displayed
        val scope = CoroutineScope(SupervisorJob())
        val pullRequestId = 273L
        val viewModel = PullRequestConversationViewModel(
            pullRequestId = { pullRequestId },
            commentEditor = mockk(relaxed = true)
        )
        val conversation = emptyConversation()

        try {
            viewModel.showConversation(conversation = conversation, coroutineScope = scope)

            // WHEN an in-place refresh of the same pull request forces the scroll
            viewModel.showConversation(
                conversation = conversation,
                coroutineScope = scope,
                inPlaceRefresh = true,
                forceScrollToTop = true
            )

            // THEN the scroll is still forced
            viewModel.state.value.scrollRequest?.force shouldBe true
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `showConversation - should not force the scroll request on an in-place refresh of the same pull request`() {
        // GIVEN a pull request that is already displayed
        val scope = CoroutineScope(SupervisorJob())
        val pullRequestId = 273L
        val viewModel = PullRequestConversationViewModel(
            pullRequestId = { pullRequestId },
            commentEditor = mockk(relaxed = true)
        )
        val conversation = emptyConversation()

        try {
            viewModel.showConversation(conversation = conversation, coroutineScope = scope)

            // WHEN an in-place refresh of the same pull request does not force the scroll
            viewModel.showConversation(
                conversation = conversation,
                coroutineScope = scope,
                inPlaceRefresh = true,
                forceScrollToTop = false
            )

            // THEN the scroll is not forced
            viewModel.state.value.scrollRequest?.force shouldBe false
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `composerViewModel - should return the same instance for the same target until it closes`() {
        // GIVEN a conversation view model with an open edit composer
        val viewModel = PullRequestConversationViewModel(
            pullRequestId = { 273L },
            commentEditor = mockk(relaxed = true)
        )
        viewModel.openEdit(commentId = 5)
        val target = requireNotNull(viewModel.openComposer)
        val comment = comment(id = 5, raw = "hello")

        // WHEN the view model is requested twice for the same target
        val first = viewModel.composerViewModel(target = target, comment = comment, scope = Unit)
        val second = viewModel.composerViewModel(target = target, comment = comment, scope = Unit)

        // THEN the same instance is returned, so the draft survives a recomposition
        first shouldBe second
    }

    @Test
    fun `composerViewModel - should return a new instance after closeComposer`() {
        // GIVEN a conversation view model with a cached edit composer
        val viewModel = PullRequestConversationViewModel(
            pullRequestId = { 273L },
            commentEditor = mockk(relaxed = true)
        )
        viewModel.openEdit(commentId = 5)
        val target = requireNotNull(viewModel.openComposer)
        val comment = comment(id = 5, raw = "hello")
        val first = viewModel.composerViewModel(target = target, comment = comment, scope = Unit)

        // WHEN the composer closes and is opened again
        viewModel.closeComposer()
        viewModel.openEdit(commentId = 5)
        val reopened = requireNotNull(viewModel.openComposer)
        val second = viewModel.composerViewModel(target = reopened, comment = comment, scope = Unit)

        // THEN a fresh instance is returned, so the submitted or cancelled draft is not reused
        first shouldNotBe second
    }

    @Test
    fun `fileExists - should be true for a path that has not been resolved yet`() {
        // GIVEN
        val viewModel = PullRequestConversationViewModel(
            pullRequestId = { 273L },
            commentEditor = mockk(relaxed = true),
            isLocalFile = { _, _ -> false }
        )

        // WHEN
        val result = viewModel.fileExists(path = "src/Main.kt")

        // THEN
        result shouldBe true
    }

    @Nested
    inner class ApplyMentionNamesTests {
        private val annaKey = "11111111-1111-1111-1111-111111111111"
        private val benKey = "22222222-2222-2222-2222-222222222222"

        @Test
        fun `applyMentionNames - should merge the names and clear the pending flag`() {
            // GIVEN
            val scope = CoroutineScope(SupervisorJob())
            val viewModel = PullRequestConversationViewModel(
                pullRequestId = { 273L },
                commentEditor = mockk(relaxed = true)
            )
            val conversation = emptyConversation().copy(mentions = mapOf(annaKey to "Anna"), mentionsPending = true)
            try {
                viewModel.showConversation(conversation = conversation, coroutineScope = scope)

                // WHEN
                viewModel.applyMentionNames(revision = viewModel.conversationRevision(), names = mapOf(benKey to "Ben"))

                // THEN
                assertSoftly(viewModel.state.value) {
                    mentions shouldBe mapOf(annaKey to "Anna", benKey to "Ben")
                    mentionsPending shouldBe false
                }
            } finally {
                scope.cancel()
            }
        }

        @Test
        fun `applyMentionNames - should ignore names for an older conversation revision`() {
            // GIVEN a conversation that is replaced before its lookup finishes
            val scope = CoroutineScope(SupervisorJob())
            val viewModel = PullRequestConversationViewModel(
                pullRequestId = { 273L },
                commentEditor = mockk(relaxed = true)
            )
            try {
                viewModel.showConversation(
                    conversation = emptyConversation().copy(mentionsPending = true),
                    coroutineScope = scope
                )
                val staleRevision = viewModel.conversationRevision()
                val newer = emptyConversation().copy(mentions = mapOf(annaKey to "Anna"), mentionsPending = true)
                viewModel.showConversation(conversation = newer, coroutineScope = scope)

                // WHEN the lookup of the older conversation completes
                viewModel.applyMentionNames(revision = staleRevision, names = mapOf(benKey to "Ben"))

                // THEN the newer conversation keeps its own names and its pending flag
                assertSoftly(viewModel.state.value) {
                    mentions shouldBe mapOf(annaKey to "Anna")
                    mentionsPending shouldBe true
                }
            } finally {
                scope.cancel()
            }
        }

        @Test
        fun `applyMentionNames - should keep the scroll request and threads`() {
            // GIVEN
            val scope = CoroutineScope(SupervisorJob())
            val viewModel = PullRequestConversationViewModel(
                pullRequestId = { 273L },
                commentEditor = mockk(relaxed = true)
            )
            val conversation = emptyConversation().copy(mentionsPending = true)
            try {
                viewModel.showConversation(conversation = conversation, coroutineScope = scope)
                val before = viewModel.state.value

                // WHEN
                viewModel.applyMentionNames(revision = viewModel.conversationRevision(), names = mapOf(annaKey to "Anna"))

                // THEN
                assertSoftly(viewModel.state.value) {
                    scrollRequest shouldBe before.scrollRequest
                    threads shouldBe before.threads
                }
            } finally {
                scope.cancel()
            }
        }
    }

    @Nested
    inner class OptimisticResolveTests {
        private val scope = CoroutineScope(SupervisorJob())
        private var finish: ((Boolean) -> Unit)? = null
        private val commentEditor = object : CommentEditor {
            override fun project(): Project? {
                return null
            }

            override fun addComment(content: String, onResult: (Boolean) -> Unit) {
                onResult(true)
            }

            override fun applyCommentChange(change: CommentChange, onResult: (Boolean) -> Unit) {
                finish = onResult
            }

            override fun uploadCommentImage(file: Path, onResult: (CommentImageUploadResult) -> Unit) {
                onResult(CommentImageUploadResult.Rejected(reason = CommentImageRejection.NoRepository))
            }
        }
        private val viewModel = PullRequestConversationViewModel(pullRequestId = { 273L }, commentEditor = commentEditor)

        private fun showOpenThread() {
            val thread = TimelineEntry.CommentThread(root = comment(id = 5, raw = "hello"), replies = emptyList())
            viewModel.showConversation(conversation = emptyConversation().copy(threads = listOf(thread)), coroutineScope = scope)
        }

        @Test
        fun `applyCommentChange - should show the thread as resolved before the request finishes`() {
            // GIVEN
            showOpenThread()

            try {
                // WHEN
                viewModel.applyCommentChange(change = CommentChange.Resolve(commentId = 5))

                // THEN
                assertSoftly {
                    viewModel.state.value.threads.single().root.isResolved shouldBe true
                    viewModel.isUpdating(commentId = 5) shouldBe true
                }
            } finally {
                scope.cancel()
            }
        }

        @Test
        fun `applyCommentChange - should restore the thread when the request is rejected`() {
            // GIVEN
            showOpenThread()
            viewModel.applyCommentChange(change = CommentChange.Resolve(commentId = 5))

            try {
                // WHEN
                finish?.invoke(false)

                // THEN
                assertSoftly {
                    viewModel.state.value.threads.single().root.isResolved shouldBe false
                    viewModel.isUpdating(commentId = 5) shouldBe false
                }
            } finally {
                scope.cancel()
            }
        }

        @Test
        fun `applyCommentChange - should keep the resolved thread when the request is accepted`() {
            // GIVEN
            showOpenThread()
            viewModel.applyCommentChange(change = CommentChange.Resolve(commentId = 5))

            try {
                // WHEN
                finish?.invoke(true)

                // THEN
                assertSoftly {
                    viewModel.state.value.threads.single().root.isResolved shouldBe true
                    viewModel.isUpdating(commentId = 5) shouldBe false
                }
            } finally {
                scope.cancel()
            }
        }

        @Test
        fun `applyCommentChange - should not roll back over a newer conversation`() {
            // GIVEN
            showOpenThread()
            viewModel.applyCommentChange(change = CommentChange.Resolve(commentId = 5))
            val newerThread = TimelineEntry.CommentThread(root = comment(id = 5, raw = "newer"), replies = emptyList())
            viewModel.showConversation(conversation = emptyConversation().copy(threads = listOf(newerThread)), coroutineScope = scope)

            try {
                // WHEN
                finish?.invoke(false)

                // THEN
                viewModel.state.value.threads shouldBe listOf(newerThread)
            } finally {
                scope.cancel()
            }
        }

        @Test
        fun `applyCommentChange - should ignore a second change while the first is in flight`() {
            // GIVEN
            showOpenThread()
            viewModel.applyCommentChange(change = CommentChange.Resolve(commentId = 5))
            var secondResult: Boolean? = null

            try {
                // WHEN
                viewModel.applyCommentChange(change = CommentChange.Unresolve(commentId = 5), onResult = { accepted -> secondResult = accepted })

                // THEN
                assertSoftly {
                    secondResult shouldBe false
                    viewModel.state.value.threads.single().root.isResolved shouldBe true
                }
            } finally {
                scope.cancel()
            }
        }
    }

    @Nested
    inner class CommentTaskTests {
        private val scope = CoroutineScope(SupervisorJob())
        private val changes = mutableListOf<TaskChange>()
        private var finish: ((Boolean) -> Unit)? = null
        private var isOpen = true
        private val viewModel = PullRequestConversationViewModel(
            pullRequestId = { 273L },
            commentEditor = mockk(relaxed = true),
            taskEditor = { change, onResult ->
                changes += change
                finish = onResult
            },
            isPullRequestOpen = { isOpen }
        )

        private fun showThread(tasks: List<PullRequestTask>, resolved: Boolean = false) {
            val root = comment(id = 5, raw = "root").copy(isResolved = resolved)
            val thread = TimelineEntry.CommentThread(root = root, replies = listOf(comment(id = 6, raw = "reply")))
            val conversation = emptyConversation().copy(threads = listOf(thread), currentUserUuid = "{me}")
            viewModel.showConversation(conversation = conversation, coroutineScope = scope, tasks = tasks)
        }

        @Test
        fun `tasksFor - should be empty when the pull request is not open`() {
            // GIVEN
            isOpen = false

            try {
                // WHEN
                showThread(tasks = listOf(task(id = 11, commentId = 5)))

                // THEN
                assertSoftly {
                    viewModel.tasksFor(commentId = 5).shouldBeEmpty()
                    viewModel.tasksEditable shouldBe false
                }
            } finally {
                scope.cancel()
            }
        }

        @Test
        fun `openAddTask - should open an add-task field on the root comment and close a reply composer`() {
            // GIVEN
            showThread(tasks = emptyList())
            viewModel.openReply(commentId = 5)

            try {
                // WHEN
                viewModel.openAddTask(rootCommentId = 5)

                // THEN
                val expected = ConversationComposerTarget(commentId = 5, kind = ConversationComposerKind.AddTask)
                assertSoftly {
                    viewModel.openComposer shouldBe expected
                    viewModel.taskInput?.target shouldBe expected
                }
            } finally {
                scope.cancel()
            }
        }

        @Test
        fun `submitTaskInput - should create a task on the root comment and close the field`() {
            // GIVEN
            showThread(tasks = emptyList())
            viewModel.openAddTask(rootCommentId = 5)
            viewModel.taskInput?.text?.edit { append("Add tests") }

            try {
                // WHEN
                viewModel.submitTaskInput()
                finish?.invoke(true)

                // THEN
                assertSoftly {
                    changes shouldBe listOf(TaskChange.Create(content = "Add tests", commentId = 5))
                    viewModel.taskInput.shouldBeNull()
                    viewModel.openComposer.shouldBeNull()
                }
            } finally {
                scope.cancel()
            }
        }

        @Test
        fun `openEditTask - should not open for a resolved task`() {
            // GIVEN
            val resolvedTask = task(id = 11, commentId = 5, isResolved = true)
            showThread(tasks = listOf(resolvedTask))

            try {
                // WHEN
                viewModel.openEditTask(task = resolvedTask)

                // THEN
                viewModel.taskInput.shouldBeNull()
            } finally {
                scope.cancel()
            }
        }

        @Test
        fun `showConversation - should close an edit-task field whose task was deleted`() {
            // GIVEN
            val task = task(id = 11, commentId = 6)
            showThread(tasks = listOf(task))
            viewModel.openEditTask(task = task)

            try {
                // WHEN
                showThread(tasks = emptyList())

                // THEN
                assertSoftly {
                    viewModel.taskInput.shouldBeNull()
                    viewModel.openComposer.shouldBeNull()
                }
            } finally {
                scope.cancel()
            }
        }

        @Test
        fun `revealComment - should request a reveal of the thread that contains a reply`() {
            // GIVEN
            showThread(tasks = emptyList())

            try {
                // WHEN
                viewModel.revealComment(commentId = 6)

                // THEN
                viewModel.revealRequest?.rootCommentId shouldBe 5L
            } finally {
                scope.cancel()
            }
        }

        @Test
        fun `revealComment - should expand a resolved thread`() {
            // GIVEN
            showThread(tasks = emptyList(), resolved = true)

            try {
                // WHEN
                viewModel.revealComment(commentId = 5)

                // THEN
                assertSoftly {
                    viewModel.isResolvedThreadExpanded(rootCommentId = 5) shouldBe true
                    viewModel.revealRequest?.rootCommentId shouldBe 5L
                }
            } finally {
                scope.cancel()
            }
        }

        @Test
        fun `revealComment - should do nothing for an unknown comment`() {
            // GIVEN
            showThread(tasks = emptyList())

            try {
                // WHEN
                viewModel.revealComment(commentId = 99)

                // THEN
                viewModel.revealRequest.shouldBeNull()
            } finally {
                scope.cancel()
            }
        }

        @Test
        fun `onRevealConsumed - should clear the request it handled`() {
            // GIVEN
            showThread(tasks = emptyList())
            viewModel.revealComment(commentId = 5)
            val requestId = viewModel.revealRequest?.id ?: error("expected a reveal request")

            try {
                // WHEN
                viewModel.onRevealConsumed(requestId = requestId)

                // THEN
                viewModel.revealRequest.shouldBeNull()
            } finally {
                scope.cancel()
            }
        }

        private fun task(id: Long, commentId: Long, isResolved: Boolean = false): PullRequestTask {
            return PullRequestTask(id = id, content = "Task $id", isResolved = isResolved, commentId = commentId)
        }
    }

    private fun emptyConversation(): PullRequestConversation {
        return PullRequestConversation(
            threads = emptyList(),
            currentUserUuid = null,
            currentUserAvatarUrl = null,
            isTruncated = false
        )
    }

    private fun comment(id: Long, raw: String?): PullRequestComment {
        return PullRequestComment(
            id = id,
            parentId = null,
            createdOn = Instant.parse("2026-10-31T00:00:00Z"),
            author = null,
            html = "<p>$raw</p>",
            inlinePath = null,
            inlineLine = null,
            inlineSide = null,
            isResolved = false,
            isDeleted = false,
            isPending = false,
            raw = raw
        )
    }
}