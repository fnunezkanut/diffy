package com.github.fnunezkanut.bbcloud.ui.main

import com.github.fnunezkanut.bbcloud.bitbucket.TaskChange
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class TaskInputStateTest {
    private val changes = mutableListOf<TaskChange>()
    private var finish: ((Boolean) -> Unit)? = null
    private val model = CommentTasksModel(
        editor = { change, onResult ->
            changes += change
            finish = onResult
        },
        logContext = { "pull request #273" }
    )

    @Test
    fun `submit - should create a task on the target comment and report acceptance`() {
        // GIVEN
        val input = TaskInputState(target = ConversationComposerTarget(commentId = 5, kind = ConversationComposerKind.AddTask), initialText = "Add tests")
        var accepted = false

        // WHEN
        input.submit(model = model) { accepted = true }
        finish?.invoke(true)

        // THEN
        assertSoftly {
            changes shouldBe listOf(TaskChange.Create(content = "Add tests", commentId = 5))
            accepted shouldBe true
            input.isSubmitting shouldBe false
            input.hasFailed shouldBe false
        }
    }

    @Test
    fun `submit - should keep the text and set hasFailed when rejected`() {
        // GIVEN
        val input = TaskInputState(target = ConversationComposerTarget(commentId = 5, kind = ConversationComposerKind.AddTask), initialText = "Add tests")
        var accepted = false

        // WHEN
        input.submit(model = model) { accepted = true }
        finish?.invoke(false)

        // THEN
        assertSoftly {
            accepted shouldBe false
            input.hasFailed shouldBe true
            input.text.text.toString() shouldBe "Add tests"
        }
    }

    @Test
    fun `submit - should ignore blank text`() {
        // GIVEN
        val input = TaskInputState(target = ConversationComposerTarget(commentId = 5, kind = ConversationComposerKind.AddTask), initialText = "  ")

        // WHEN
        input.submit(model = model) {}

        // THEN
        assertSoftly {
            changes.shouldBeEmpty()
            input.isSubmitting shouldBe false
        }
    }

    @Test
    fun `submit - should fail an edit whose task no longer exists`() {
        // GIVEN
        val target = ConversationComposerTarget(commentId = 5, kind = ConversationComposerKind.EditTask, taskId = 11)
        val input = TaskInputState(target = target, initialText = "Renamed")

        // WHEN
        input.submit(model = model) {}

        // THEN
        assertSoftly {
            changes.shouldBeEmpty()
            input.hasFailed shouldBe true
        }
    }

    @Test
    fun `flatten - should join the lines of a multi-line task with single spaces`() {
        // WHEN
        val input =
            TaskInputState(
                target = ConversationComposerTarget(commentId = 5, kind = ConversationComposerKind.AddTask),
                initialText = "first\n  second\r\nthird"
            )

        // THEN
        input.text.text.toString() shouldBe "first second third"
    }
}