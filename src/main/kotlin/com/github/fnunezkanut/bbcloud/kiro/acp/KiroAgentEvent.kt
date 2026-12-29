package com.github.fnunezkanut.bbcloud.kiro.acp

/** One ACP `session/update` from kiro-cli, reduced to what the Plan step shows. */
sealed interface KiroAgentEvent {
    data class UserMessageChunk(val text: String) : KiroAgentEvent

    data class MessageChunk(val text: String) : KiroAgentEvent

    data class ThoughtChunk(val text: String) : KiroAgentEvent

    /** A tool call began; [command] is the shell command of an execute call (`rawInput.command`). */
    data class ToolCallStarted(
        val id: String,
        val title: String,
        val kind: KiroToolKind,
        val status: KiroToolStatus,
        val path: String?,
        val command: String? = null
    ) : KiroAgentEvent

    /** A tool call changed; [output] is the text output kiro-cli reported (`rawOutput`, else the text content). */
    data class ToolCallUpdated(
        val id: String,
        val title: String?,
        val status: KiroToolStatus?,
        val path: String?,
        val command: String? = null,
        val output: String? = null
    ) : KiroAgentEvent

    data class DisplayError(val message: String, val errorType: String?) : KiroAgentEvent

    data class TurnCompleted(val credits: Double?, val elapsedMillis: Long?) : KiroAgentEvent

    /** kiro-cli finished summarizing the conversation (`_kiro/session/compact`). */
    data object SummarizationCompleted : KiroAgentEvent

    data object Ignored : KiroAgentEvent
}

/** The ACP tool call kinds. */
enum class KiroToolKind {
    Read,
    Edit,
    Delete,
    Move,
    Search,
    Execute,
    Think,
    Fetch,
    SwitchMode,
    Other;

    companion object {
        fun fromAcp(value: String?): KiroToolKind {
            return when (value) {
                "read" -> Read
                "edit" -> Edit
                "delete" -> Delete
                "move" -> Move
                "search" -> Search
                "execute" -> Execute
                "think" -> Think
                "fetch" -> Fetch
                "switch_mode" -> SwitchMode
                else -> Other
            }
        }
    }
}

/** The ACP tool call states. */
enum class KiroToolStatus {
    Pending,
    InProgress,
    Completed,
    Failed;

    companion object {
        fun fromAcp(value: String?): KiroToolStatus? {
            return when (value) {
                "pending" -> Pending
                "in_progress" -> InProgress
                "completed" -> Completed
                "failed" -> Failed
                else -> null
            }
        }
    }
}