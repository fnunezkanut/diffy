package com.github.fnunezkanut.bbcloud.ui.workthread

import com.github.fnunezkanut.bbcloud.kiro.acp.KiroToolKind
import com.github.fnunezkanut.bbcloud.kiro.acp.KiroToolStatus
import com.github.fnunezkanut.bbcloud.kiro.acp.KiroTranscriptItem
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadPlanRunStatus
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadTurnKind
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class TranscriptRowTest {
    private fun command(id: String): KiroTranscriptItem.ToolCall {
        return KiroTranscriptItem.ToolCall(
            id = id,
            title = "Run Command",
            kind = KiroToolKind.Execute,
            status = KiroToolStatus.Completed,
            path = null,
            command = "ls"
        )
    }

    private val read = KiroTranscriptItem.ToolCall(id = "r1", title = "Read File", kind = KiroToolKind.Read, status = KiroToolStatus.Completed, path = "/r/a")
    private val message = KiroTranscriptItem.AgentMessage(text = "Done")

    @Test
    fun `transcriptRows - should group commands that follow each other`() {
        // GIVEN
        val items = listOf(command(id = "c1"), command(id = "c2"))

        // WHEN
        val rows = transcriptRows(items = items)

        // THEN
        rows shouldBe listOf(TranscriptRow.Commands(calls = listOf(command(id = "c1"), command(id = "c2"))))
    }

    @Test
    fun `transcriptRows - should keep single commands and commands split by other items as single rows`() {
        // GIVEN
        val items = listOf(command(id = "c1"), message, command(id = "c2"))

        // WHEN
        val rows = transcriptRows(items = items)

        // THEN
        rows shouldBe listOf(
            TranscriptRow.Single(item = command(id = "c1")),
            TranscriptRow.Single(item = message),
            TranscriptRow.Single(item = command(id = "c2"))
        )
    }

    @Test
    fun `transcriptRows - should group three commands after a read`() {
        // GIVEN
        val items = listOf(read, command(id = "c1"), command(id = "c2"), command(id = "c3"))

        // WHEN
        val rows = transcriptRows(items = items)

        // THEN
        rows shouldBe listOf(
            TranscriptRow.Single(item = read),
            TranscriptRow.Commands(calls = listOf(command(id = "c1"), command(id = "c2"), command(id = "c3")))
        )
    }

    @Test
    fun `transcriptRows - should be empty for an empty transcript`() {
        // GIVEN
        val items = emptyList<KiroTranscriptItem>()

        // WHEN
        val rows = transcriptRows(items = items)

        // THEN
        rows.shouldBeEmpty()
    }

    @Test
    fun `awaitingReplyRowIndex - should pick the last agent message of a completed Plan or Clarify turn`() {
        // GIVEN
        val question = KiroTranscriptItem.AgentMessage(text = "1. Which option?")
        val rows = transcriptRows(items = listOf(KiroTranscriptItem.UserPrompt(text = "Plan it"), message, read, question))

        // WHEN
        val afterPlan = awaitingReplyRowIndex(rows = rows, status = WorkThreadPlanRunStatus.Completed, kind = WorkThreadTurnKind.Plan)
        val afterClarify = awaitingReplyRowIndex(rows = rows, status = WorkThreadPlanRunStatus.Completed, kind = WorkThreadTurnKind.Clarify)

        // THEN
        assertSoftly {
            afterPlan shouldBe 3
            afterClarify shouldBe 3
        }
    }

    @Test
    fun `awaitingReplyRowIndex - should pick nothing while running, after Implement or without a message`() {
        // GIVEN
        val rows = transcriptRows(items = listOf(KiroTranscriptItem.UserPrompt(text = "Plan it"), message))
        val noMessage = transcriptRows(items = listOf(KiroTranscriptItem.UserPrompt(text = "Plan it"), read))

        // WHEN
        val running = awaitingReplyRowIndex(rows = rows, status = WorkThreadPlanRunStatus.Running, kind = WorkThreadTurnKind.Plan)
        val implemented = awaitingReplyRowIndex(rows = rows, status = WorkThreadPlanRunStatus.Completed, kind = WorkThreadTurnKind.Implement)
        val failed = awaitingReplyRowIndex(rows = rows, status = WorkThreadPlanRunStatus.Failed, kind = WorkThreadTurnKind.Clarify)
        val empty = awaitingReplyRowIndex(rows = noMessage, status = WorkThreadPlanRunStatus.Completed, kind = WorkThreadTurnKind.Plan)

        // THEN
        assertSoftly {
            running.shouldBeNull()
            implemented.shouldBeNull()
            failed.shouldBeNull()
            empty.shouldBeNull()
        }
    }
}