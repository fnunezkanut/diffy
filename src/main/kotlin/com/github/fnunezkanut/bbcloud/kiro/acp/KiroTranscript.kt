package com.github.fnunezkanut.bbcloud.kiro.acp

/** What kiro-cli did in a Plan run, in order, as the Plan step shows it. */
data class KiroTranscript(val items: List<KiroTranscriptItem> = emptyList())

sealed interface KiroTranscriptItem {
    /**
     * A prompt; [sentText] is the raw text kiro-cli replayed for it (only set while replaying, never shown). [attachments]
     * are the absolute paths of the files attached to a live prompt.
     */
    data class UserPrompt(val text: String, val sentText: String? = null, val attachments: List<String> = emptyList()) : KiroTranscriptItem

    data class Thought(val text: String, val finished: Boolean) : KiroTranscriptItem

    /** A tool call; [command] and [output] are set for execute calls (the shell command and its text output). */
    data class ToolCall(
        val id: String,
        val title: String,
        val kind: KiroToolKind,
        val status: KiroToolStatus,
        val path: String?,
        val command: String? = null,
        val output: String? = null
    ) : KiroTranscriptItem

    data class AgentMessage(val text: String) : KiroTranscriptItem

    data class Notice(val text: String, val isError: Boolean) : KiroTranscriptItem
}