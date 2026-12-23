package com.github.fnunezkanut.bbcloud.ui.main

import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestTask
import com.github.fnunezkanut.bbcloud.bitbucket.TaskChange
import com.github.fnunezkanut.bbcloud.bitbucket.TaskEdits
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class CommentTasksModelTest {
    private val editor = RecordingTaskEditor()
    private val model = CommentTasksModel(editor = editor, logContext = { "pull request #273" })

    @Test
    fun `tasksFor - should return only the tasks of that comment sorted by id`() {
        // GIVEN
        model.show(
            listOf(
                task(id = 13, commentId = 5),
                task(id = 11, commentId = 5),
                task(id = 12, commentId = 6),
                task(id = 14, commentId = null)
            )
        )

        // WHEN
        val tasks = model.tasksFor(commentId = 5)

        // THEN
        tasks.map { task -> task.id } shouldBe listOf(11L, 13L)
    }

    @Test
    fun `create - should send a comment task with trimmed content`() {
        // WHEN
        model.create(commentId = 5, content = "  Add tests  ") {}

        // THEN
        editor.changes shouldBe listOf(TaskChange.Create(content = "Add tests", commentId = 5))
    }

    @Test
    fun `create - should reject blank content without a request`() {
        // GIVEN
        var result: Boolean? = null

        // WHEN
        model.create(commentId = 5, content = "   ") { accepted -> result = accepted }

        // THEN
        assertSoftly {
            result shouldBe false
            editor.changes.shouldBeEmpty()
        }
    }

    @Test
    fun `setResolved - should show the new state before Bitbucket answers`() {
        // GIVEN
        val task = task(id = 11, commentId = 5)
        model.show(listOf(task))

        // WHEN
        model.setResolved(task = task, resolved = true)

        // THEN
        assertSoftly {
            model.isResolvedShown(task = task) shouldBe true
            editor.changes shouldBe listOf(TaskChange.SetResolved(taskIds = listOf(11L), resolved = true))
        }
    }

    @Test
    fun `setResolved - should roll back when rejected`() {
        // GIVEN
        val task = task(id = 11, commentId = 5)
        model.show(listOf(task))
        model.setResolved(task = task, resolved = true)

        // WHEN
        editor.finish(accepted = false)

        // THEN
        assertSoftly {
            model.isResolvedShown(task = task) shouldBe false
            model.isBusy shouldBe false
        }
    }

    @Test
    fun `isBusy - should block a second change while one is in flight`() {
        // GIVEN
        val task = task(id = 11, commentId = 5)
        model.show(listOf(task))
        model.setResolved(task = task, resolved = true)
        var secondResult: Boolean? = null

        // WHEN
        model.create(commentId = 5, content = "Second") { accepted -> secondResult = accepted }

        // THEN
        assertSoftly {
            model.isBusy shouldBe true
            secondResult shouldBe false
            editor.changes.size shouldBe 1
        }
    }

    @Test
    fun `edit - should send only the content update`() {
        // GIVEN
        val task = task(id = 11, commentId = 5, content = "Old")
        model.show(listOf(task))

        // WHEN
        model.edit(task = task, content = " New ") {}

        // THEN
        editor.changes shouldBe listOf(TaskChange.Edit(TaskEdits(contentUpdates = mapOf(11L to "New"), deletedIds = emptySet())))
    }

    @Test
    fun `edit - should not send a request for a resolved task`() {
        // GIVEN
        val task = task(id = 11, commentId = 5, isResolved = true)
        model.show(listOf(task))
        var result: Boolean? = null

        // WHEN
        model.edit(task = task, content = "New") { accepted -> result = accepted }

        // THEN
        assertSoftly {
            result shouldBe false
            editor.changes.shouldBeEmpty()
        }
    }

    @Test
    fun `delete - should send the task id as deleted`() {
        // GIVEN
        val task = task(id = 11, commentId = 5)
        model.show(listOf(task))

        // WHEN
        model.delete(task = task)

        // THEN
        editor.changes shouldBe listOf(TaskChange.Edit(TaskEdits(contentUpdates = emptyMap(), deletedIds = setOf(11L))))
    }

    @Test
    fun `show - should keep the tasks when the load failed`() {
        // GIVEN
        model.show(listOf(task(id = 11, commentId = 5)))

        // WHEN
        model.show(null)

        // THEN
        model.tasksFor(commentId = 5).map { task -> task.id } shouldBe listOf(11L)
    }

    @Test
    fun `show - should drop a pending resolve once the server confirms it`() {
        // GIVEN
        val task = task(id = 11, commentId = 5)
        model.show(listOf(task))
        model.setResolved(task = task, resolved = true)
        editor.finish(accepted = true)

        // WHEN
        model.show(listOf(task.copy(isResolved = true)))
        val reopenedRemotely = task.copy(isResolved = false)
        model.show(listOf(reopenedRemotely))

        // THEN
        model.isResolvedShown(task = reopenedRemotely) shouldBe false
    }

    private fun task(id: Long, commentId: Long?, content: String = "Task $id", isResolved: Boolean = false): PullRequestTask {
        return PullRequestTask(id = id, content = content, isResolved = isResolved, commentId = commentId)
    }

    /** Records the changes and keeps the callback of the last one, so a test decides when and how it finishes. */
    private class RecordingTaskEditor : CommentTaskEditor {
        val changes = mutableListOf<TaskChange>()
        private var pending: ((Boolean) -> Unit)? = null

        override fun applyTaskChange(change: TaskChange, onResult: (Boolean) -> Unit) {
            changes += change
            pending = onResult
        }

        fun finish(accepted: Boolean) {
            val callback = pending ?: return
            pending = null
            callback(accepted)
        }
    }
}