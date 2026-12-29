package com.github.fnunezkanut.bbcloud.kiro.acp

import io.kotest.matchers.shouldBe
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class KiroSessionUpdateParserTest {
    private fun parse(update: String): KiroAgentEvent {
        val params: JsonObject = Json.parseToJsonElement("""{"sessionId":"s","update":$update}""").jsonObject
        return KiroSessionUpdateParser.parse(params = params)
    }

    @Test
    fun `parse - should read text chunks`() {
        // GIVEN
        val message = """{"sessionUpdate":"agent_message_chunk","content":{"type":"text","text":"Hello"}}"""
        val thought = """{"sessionUpdate":"agent_thought_chunk","content":{"type":"text","text":"Hmm"}}"""
        val user = """{"sessionUpdate":"user_message_chunk","content":{"type":"text","text":"Plan"}}"""
        val image = """{"sessionUpdate":"agent_message_chunk","content":{"type":"image","data":"x"}}"""

        // WHEN
        val events = listOf(message, thought, user, image).map { update -> parse(update = update) }

        // THEN
        events shouldBe listOf(
            KiroAgentEvent.MessageChunk(text = "Hello"),
            KiroAgentEvent.ThoughtChunk(text = "Hmm"),
            KiroAgentEvent.UserMessageChunk(text = "Plan"),
            KiroAgentEvent.Ignored
        )
    }

    @Test
    fun `parse - should read tool calls and their updates`() {
        // GIVEN
        val started = """{"sessionUpdate":"tool_call","toolCallId":"t1","title":"Read File","kind":"read","status":"pending",
            "rawInput":{"path":"/repo/a.kt"},"locations":[{"path":"/repo/b.kt"}]}"""
        val updated = """{"sessionUpdate":"tool_call_update","toolCallId":"t1","status":"completed","locations":[{"path":"/repo/b.kt"}]}"""
        val switchMode = """{"sessionUpdate":"tool_call","toolCallId":"t2","title":"Mode","kind":"switch_mode","status":"weird"}"""

        // WHEN
        val events = listOf(started, updated, switchMode).map { update -> parse(update = update) }

        // THEN
        events shouldBe listOf(
            KiroAgentEvent.ToolCallStarted(id = "t1", title = "Read File", kind = KiroToolKind.Read, status = KiroToolStatus.Pending, path = "/repo/a.kt"),
            KiroAgentEvent.ToolCallUpdated(id = "t1", title = null, status = KiroToolStatus.Completed, path = "/repo/b.kt"),
            KiroAgentEvent.ToolCallStarted(id = "t2", title = "Mode", kind = KiroToolKind.SwitchMode, status = KiroToolStatus.Pending, path = null)
        )
    }

    @Test
    fun `parse - should read display errors and turn completion, and ignore other info`() {
        // GIVEN
        val error = """{"sessionUpdate":"session_info_update","_meta":{"kiro":{"kind":"display_error",
            "message":"MCP server failed","errorType":"mcp_connection_error"}}}"""
        val completion = """{"sessionUpdate":"session_info_update","_meta":{"kiro":{"kind":"turn_completion",
            "promptTurnSummaries":[{"usage":0.5},{"usage":0.25}],"elapsedTime":4849}}}"""
        val usage = """{"sessionUpdate":"session_info_update","_meta":{"kiro":{"kind":"context_usage"}}}"""
        val other = """{"sessionUpdate":"available_commands_update"}"""

        // WHEN
        val events = listOf(error, completion, usage, other).map { update -> parse(update = update) }

        // THEN
        events shouldBe listOf(
            KiroAgentEvent.DisplayError(message = "MCP server failed", errorType = "mcp_connection_error"),
            KiroAgentEvent.TurnCompleted(credits = 0.75, elapsedMillis = 4849),
            KiroAgentEvent.Ignored,
            KiroAgentEvent.Ignored
        )
    }

    @Test
    fun `parse - should read the end of a compaction`() {
        // GIVEN
        val update = """{"sessionUpdate":"session_info_update","_meta":{"kiro":{"kind":"summarization_completed"}}}"""

        // WHEN
        val event = parse(update = update)

        // THEN
        event shouldBe KiroAgentEvent.SummarizationCompleted
    }

    @Test
    fun `parse - should read the command of an execute tool call and its output`() {
        // GIVEN
        val started = """{"sessionUpdate":"tool_call","toolCallId":"run_1","title":"Run Command","kind":"execute","status":"pending",
            "rawInput":{"command":"cd /home/dev/.worktrees/my-repo--JIRA-123 && ls"}}"""
        val withRawOutput = """{"sessionUpdate":"tool_call_update","toolCallId":"run_1","status":"completed","title":"Run Command",
            "kind":"execute","rawOutput":"Output:\nREADME.md\n\nExit Code: 0"}"""
        val withContentOnly = """{"sessionUpdate":"tool_call_update","toolCallId":"run_2","status":"completed",
            "content":[{"type":"diff","path":"/x"},{"type":"content","content":{"type":"text","text":"Output:\n\n\nExit Code: 1"}}]}"""
        val read = """{"sessionUpdate":"tool_call","toolCallId":"t1","title":"Read File","kind":"read","status":"pending",
            "rawInput":{"path":"/repo/a.kt"}}"""

        // WHEN
        val events = listOf(started, withRawOutput, withContentOnly, read).map { update -> parse(update = update) }

        // THEN
        events shouldBe listOf(
            KiroAgentEvent.ToolCallStarted(
                id = "run_1",
                title = "Run Command",
                kind = KiroToolKind.Execute,
                status = KiroToolStatus.Pending,
                path = null,
                command = "cd /home/dev/.worktrees/my-repo--JIRA-123 && ls"
            ),
            KiroAgentEvent.ToolCallUpdated(
                id = "run_1",
                title = "Run Command",
                status = KiroToolStatus.Completed,
                path = null,
                output = "Output:\nREADME.md\n\nExit Code: 0"
            ),
            KiroAgentEvent.ToolCallUpdated(id = "run_2", title = null, status = KiroToolStatus.Completed, path = null, output = "Output:\n\n\nExit Code: 1"),
            KiroAgentEvent.ToolCallStarted(id = "t1", title = "Read File", kind = KiroToolKind.Read, status = KiroToolStatus.Pending, path = "/repo/a.kt")
        )
    }
}