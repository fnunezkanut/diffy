package com.github.fnunezkanut.bbcloud.kiro.acp

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/** Maps the `params` of an ACP `session/update` notification from kiro-cli to a [KiroAgentEvent]. */
internal object KiroSessionUpdateParser {
    fun parse(params: JsonObject?): KiroAgentEvent {
        val update = params?.get("update") as? JsonObject ?: return KiroAgentEvent.Ignored
        return when (update.string(key = "sessionUpdate")) {
            "user_message_chunk" -> textOf(update = update)?.let { text -> KiroAgentEvent.UserMessageChunk(text = text) }
            "agent_message_chunk" -> textOf(update = update)?.let { text -> KiroAgentEvent.MessageChunk(text = text) }
            "agent_thought_chunk" -> textOf(update = update)?.let { text -> KiroAgentEvent.ThoughtChunk(text = text) }
            "tool_call" -> toolCallStarted(update = update)
            "tool_call_update" -> toolCallUpdated(update = update)
            "session_info_update" -> sessionInfo(update = update)
            else -> null
        } ?: KiroAgentEvent.Ignored
    }

    private fun textOf(update: JsonObject): String? {
        val content = update["content"] as? JsonObject ?: return null
        if (content.string(key = "type") != "text") {
            return null
        }
        return content.string(key = "text")
    }

    private fun toolCallStarted(update: JsonObject): KiroAgentEvent? {
        val id = update.string(key = "toolCallId") ?: return null
        return KiroAgentEvent.ToolCallStarted(
            id = id,
            title = update.string(key = "title").orEmpty(),
            kind = KiroToolKind.fromAcp(value = update.string(key = "kind")),
            status = KiroToolStatus.fromAcp(value = update.string(key = "status")) ?: KiroToolStatus.Pending,
            path = pathOf(update = update),
            command = commandOf(update = update)
        )
    }

    private fun toolCallUpdated(update: JsonObject): KiroAgentEvent? {
        val id = update.string(key = "toolCallId") ?: return null
        return KiroAgentEvent.ToolCallUpdated(
            id = id,
            title = update.string(key = "title"),
            status = KiroToolStatus.fromAcp(value = update.string(key = "status")),
            path = pathOf(update = update),
            command = commandOf(update = update),
            output = outputOf(update = update)
        )
    }

    private fun commandOf(update: JsonObject): String? {
        return (update["rawInput"] as? JsonObject)?.string(key = "command")?.takeIf { command -> command.isNotBlank() }
    }

    /** `rawOutput` when it is text, else the text of the first `content` entry. */
    private fun outputOf(update: JsonObject): String? {
        val rawOutput = update.string(key = "rawOutput")
        if (!rawOutput.isNullOrBlank()) {
            return rawOutput
        }
        val text = (update["content"] as? JsonArray)
            ?.mapNotNull { element -> element as? JsonObject }
            ?.firstOrNull { element -> element.string(key = "type") == "content" && (element["content"] as? JsonObject)?.string(key = "type") == "text" }
            ?.let { element -> (element["content"] as? JsonObject)?.string(key = "text") }
        return text?.takeIf { value -> value.isNotBlank() }
    }

    private fun pathOf(update: JsonObject): String? {
        val rawPath = (update["rawInput"] as? JsonObject)?.string(key = "path")
        if (!rawPath.isNullOrBlank()) {
            return rawPath
        }
        val location = (update["locations"] as? JsonArray)?.firstOrNull() as? JsonObject
        return location?.string(key = "path")?.takeIf { path -> path.isNotBlank() }
    }

    private fun sessionInfo(update: JsonObject): KiroAgentEvent? {
        val kiro = ((update["_meta"] as? JsonObject)?.get("kiro") as? JsonObject) ?: return null
        return when (kiro.string(key = "kind")) {
            "display_error" -> {
                val message = kiro.string(key = "message") ?: return null
                KiroAgentEvent.DisplayError(message = message, errorType = kiro.string(key = "errorType"))
            }
            "turn_completion" -> {
                val summaries = (kiro["promptTurnSummaries"] as? JsonArray)?.mapNotNull { summary ->
                    ((summary as? JsonObject)?.get("usage") as? JsonPrimitive)?.doubleOrNull
                }
                KiroAgentEvent.TurnCompleted(
                    credits = summaries?.takeIf { usages -> usages.isNotEmpty() }?.sum(),
                    elapsedMillis = (kiro["elapsedTime"] as? JsonPrimitive)?.longOrNull
                )
            }
            "summarization_completed" -> {
                KiroAgentEvent.SummarizationCompleted
            }
            else -> {
                null
            }
        }
    }

    private fun JsonObject.string(key: String): String? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        return if (primitive.isString) primitive.contentOrNull else null
    }
}