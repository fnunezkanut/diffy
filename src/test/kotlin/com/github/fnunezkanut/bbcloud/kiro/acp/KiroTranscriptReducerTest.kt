package com.github.fnunezkanut.bbcloud.kiro.acp

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class KiroTranscriptReducerTest {
    private fun fold(events: List<KiroAgentEvent>, start: KiroTranscript = KiroTranscript()): KiroTranscript {
        return events.fold(start) { transcript, event -> KiroTranscriptReducer.reduce(transcript = transcript, event = event) }
    }

    @Test
    fun `reduce - should merge chunks and split messages around tool calls`() {
        // GIVEN
        val events = listOf(
            KiroAgentEvent.ThoughtChunk(text = "Let me "),
            KiroAgentEvent.ThoughtChunk(text = "read it"),
            KiroAgentEvent.ToolCallStarted(id = "t1", title = "Read File", kind = KiroToolKind.Read, status = KiroToolStatus.Pending, path = "/r/a"),
            KiroAgentEvent.ToolCallUpdated(id = "t1", title = null, status = KiroToolStatus.Completed, path = null),
            KiroAgentEvent.MessageChunk(text = "Done "),
            KiroAgentEvent.MessageChunk(text = "reading."),
            KiroAgentEvent.ToolCallStarted(id = "t2", title = "Replace in File", kind = KiroToolKind.Edit, status = KiroToolStatus.InProgress, path = "/r/p"),
            KiroAgentEvent.MessageChunk(text = "Plan written.")
        )

        // WHEN
        val transcript = fold(events = events)

        // THEN
        transcript.items shouldBe listOf(
            KiroTranscriptItem.Thought(text = "Let me read it", finished = true),
            KiroTranscriptItem.ToolCall(id = "t1", title = "Read File", kind = KiroToolKind.Read, status = KiroToolStatus.Completed, path = "/r/a"),
            KiroTranscriptItem.AgentMessage(text = "Done reading."),
            KiroTranscriptItem.ToolCall(id = "t2", title = "Replace in File", kind = KiroToolKind.Edit, status = KiroToolStatus.InProgress, path = "/r/p"),
            KiroTranscriptItem.AgentMessage(text = "Plan written.")
        )
    }

    @Test
    fun `reduce - should show each display error once and ignore user chunks`() {
        // GIVEN
        val events = listOf(
            KiroAgentEvent.DisplayError(message = "MCP server failed", errorType = "mcp_connection_error"),
            KiroAgentEvent.UserMessageChunk(text = "instructions"),
            KiroAgentEvent.DisplayError(message = "MCP server failed", errorType = "mcp_connection_error"),
            KiroAgentEvent.TurnCompleted(credits = 1.0, elapsedMillis = 10)
        )

        // WHEN
        val transcript = fold(events = events)

        // THEN
        transcript.items shouldBe listOf(KiroTranscriptItem.Notice(text = "MCP server failed", isError = true))
    }

    @Test
    fun `reduceReplay - should show the prompt instead of the replayed instructions`() {
        // GIVEN
        val events = listOf(
            KiroAgentEvent.UserMessageChunk(text = "You are a planning agent..."),
            KiroAgentEvent.MessageChunk(text = "Planned.")
        )

        // WHEN
        val transcript = events.fold(KiroTranscript()) { current, event ->
            KiroTranscriptReducer.reduceReplay(transcript = current, event = event, displayFor = { _ -> "Add a login screen" })
        }

        // THEN
        transcript.items shouldBe listOf(
            KiroTranscriptItem.UserPrompt(text = "Add a login screen", sentText = "You are a planning agent..."),
            KiroTranscriptItem.AgentMessage(text = "Planned.")
        )
    }

    @Test
    fun `reduceReplay - should join the chunks of one message before choosing its text`() {
        // GIVEN
        val events = listOf(
            KiroAgentEvent.UserMessageChunk(text = "<!-- diffy:turn="),
            KiroAgentEvent.UserMessageChunk(text = "clarify -->"),
            KiroAgentEvent.MessageChunk(text = "1. Which option?"),
            KiroAgentEvent.UserMessageChunk(text = "second message")
        )

        // WHEN
        val transcript = events.fold(KiroTranscript()) { current, event ->
            KiroTranscriptReducer.reduceReplay(transcript = current, event = event, displayFor = { sent -> "shown:$sent" })
        }

        // THEN
        transcript.items shouldBe listOf(
            KiroTranscriptItem.UserPrompt(text = "shown:<!-- diffy:turn=clarify -->", sentText = "<!-- diffy:turn=clarify -->"),
            KiroTranscriptItem.AgentMessage(text = "1. Which option?"),
            KiroTranscriptItem.UserPrompt(text = "shown:second message", sentText = "second message")
        )
    }

    @Test
    fun `reduce - should cap very long messages`() {
        // GIVEN
        val long = "x".repeat(KiroTranscriptReducer.MAX_ITEM_CHARS)

        // WHEN
        val transcript = fold(events = listOf(KiroAgentEvent.MessageChunk(text = long), KiroAgentEvent.MessageChunk(text = "more")))

        // THEN
        (transcript.items.single() as KiroTranscriptItem.AgentMessage).text.length shouldBe KiroTranscriptReducer.MAX_ITEM_CHARS
    }

    @Test
    fun `reduce - should keep the command from the start and the output from the update`() {
        // GIVEN
        val events = listOf(
            KiroAgentEvent.ToolCallStarted(
                id = "run_1",
                title = "Run Command",
                kind = KiroToolKind.Execute,
                status = KiroToolStatus.Pending,
                path = null,
                command = "ls"
            ),
            KiroAgentEvent.ToolCallUpdated(id = "run_1", title = null, status = KiroToolStatus.InProgress, path = null),
            KiroAgentEvent.ToolCallUpdated(id = "run_1", title = null, status = KiroToolStatus.Completed, path = null, output = "Output:\nREADME.md")
        )

        // WHEN
        val transcript = fold(events = events)

        // THEN
        transcript.items shouldBe listOf(
            KiroTranscriptItem.ToolCall(
                id = "run_1",
                title = "Run Command",
                kind = KiroToolKind.Execute,
                status = KiroToolStatus.Completed,
                path = null,
                command = "ls",
                output = "Output:\nREADME.md"
            )
        )
    }

    @Test
    fun `reduce - should cap a long command output at MAX_OUTPUT_CHARS`() {
        // GIVEN
        val long = "y".repeat(KiroTranscriptReducer.MAX_OUTPUT_CHARS + 10)

        // WHEN
        val update = KiroAgentEvent.ToolCallUpdated(id = "run_1", title = "Run Command", status = KiroToolStatus.Completed, path = null, output = long)
        val transcript = fold(events = listOf(update))

        // THEN
        (transcript.items.single() as KiroTranscriptItem.ToolCall).output?.length shouldBe KiroTranscriptReducer.MAX_OUTPUT_CHARS
    }
}