package com.github.fnunezkanut.bbcloud.kiro.acp

/**
 * Folds [KiroAgentEvent]s into a [KiroTranscript]. Consecutive chunks extend the last thought or message; a tool call in
 * between starts a new message, so the order matches what kiro-cli did. Error notices are shown once per message.
 */
internal object KiroTranscriptReducer {
    /** The most text one thought or message keeps. */
    const val MAX_ITEM_CHARS = 200_000

    /** The most text one command output keeps. */
    const val MAX_OUTPUT_CHARS = 50_000

    fun reduce(transcript: KiroTranscript, event: KiroAgentEvent): KiroTranscript {
        return when (event) {
            is KiroAgentEvent.ThoughtChunk -> {
                appendThought(transcript = transcript, text = event.text)
            }
            is KiroAgentEvent.MessageChunk -> {
                appendMessage(transcript = finishThought(transcript = transcript), text = event.text)
            }
            is KiroAgentEvent.ToolCallStarted -> {
                add(
                    transcript = finishThought(transcript = transcript),
                    item = KiroTranscriptItem.ToolCall(
                        id = event.id,
                        title = event.title,
                        kind = event.kind,
                        status = event.status,
                        path = event.path,
                        command = event.command?.let { command -> capped(text = command) }
                    )
                )
            }
            is KiroAgentEvent.ToolCallUpdated -> {
                updateToolCall(transcript = transcript, event = event)
            }
            is KiroAgentEvent.DisplayError -> {
                addNotice(transcript = transcript, text = event.message)
            }
            is KiroAgentEvent.UserMessageChunk,
            is KiroAgentEvent.TurnCompleted,
            KiroAgentEvent.SummarizationCompleted,
            KiroAgentEvent.Ignored -> {
                transcript
            }
        }
    }

    /**
     * Like [reduce] for a replayed session: a replayed user message is the instructions text Diffy sent, so each one
     * becomes a single [KiroTranscriptItem.UserPrompt] whose text is [displayFor] of the whole sent text. Chunks of one
     * message are joined in [KiroTranscriptItem.UserPrompt.sentText] before [displayFor] reads them.
     */
    fun reduceReplay(transcript: KiroTranscript, event: KiroAgentEvent, displayFor: (String) -> String): KiroTranscript {
        if (event !is KiroAgentEvent.UserMessageChunk) {
            return reduce(transcript = transcript, event = event)
        }
        val last = transcript.items.lastOrNull()
        if (last is KiroTranscriptItem.UserPrompt && last.sentText != null) {
            val sentText = capped(text = last.sentText + event.text)
            return replaceLast(transcript = transcript, item = last.copy(text = displayFor(sentText), sentText = sentText))
        }
        val sentText = capped(text = event.text)
        return add(
            transcript = finishThought(transcript = transcript),
            item = KiroTranscriptItem.UserPrompt(text = displayFor(sentText), sentText = sentText)
        )
    }

    private fun appendThought(transcript: KiroTranscript, text: String): KiroTranscript {
        val last = transcript.items.lastOrNull()
        if (last is KiroTranscriptItem.Thought && !last.finished) {
            return replaceLast(transcript = transcript, item = last.copy(text = capped(text = last.text + text)))
        }
        return add(transcript = transcript, item = KiroTranscriptItem.Thought(text = capped(text = text), finished = false))
    }

    private fun appendMessage(transcript: KiroTranscript, text: String): KiroTranscript {
        val last = transcript.items.lastOrNull()
        if (last is KiroTranscriptItem.AgentMessage) {
            return replaceLast(transcript = transcript, item = last.copy(text = capped(text = last.text + text)))
        }
        return add(transcript = transcript, item = KiroTranscriptItem.AgentMessage(text = capped(text = text)))
    }

    private fun updateToolCall(transcript: KiroTranscript, event: KiroAgentEvent.ToolCallUpdated): KiroTranscript {
        val index = transcript.items.indexOfLast { item -> item is KiroTranscriptItem.ToolCall && item.id == event.id }
        if (index < 0) {
            return add(
                transcript = finishThought(transcript = transcript),
                item = KiroTranscriptItem.ToolCall(
                    id = event.id,
                    title = event.title.orEmpty(),
                    kind = KiroToolKind.Other,
                    status = event.status ?: KiroToolStatus.Pending,
                    path = event.path,
                    command = event.command?.let { command -> capped(text = command) },
                    output = event.output?.let { output -> cappedOutput(text = output) }
                )
            )
        }
        val current = transcript.items[index] as KiroTranscriptItem.ToolCall
        val updated = current.copy(
            title = event.title?.takeIf { title -> title.isNotBlank() } ?: current.title,
            status = event.status ?: current.status,
            path = event.path ?: current.path,
            command = event.command?.let { command -> capped(text = command) } ?: current.command,
            output = event.output?.let { output -> cappedOutput(text = output) } ?: current.output
        )
        return KiroTranscript(items = transcript.items.toMutableList().also { items -> items[index] = updated })
    }

    private fun addNotice(transcript: KiroTranscript, text: String): KiroTranscript {
        val known = transcript.items.any { item -> item is KiroTranscriptItem.Notice && item.text == text }
        if (known) {
            return transcript
        }
        return add(transcript = finishThought(transcript = transcript), item = KiroTranscriptItem.Notice(text = text, isError = true))
    }

    private fun finishThought(transcript: KiroTranscript): KiroTranscript {
        val last = transcript.items.lastOrNull()
        if (last is KiroTranscriptItem.Thought && !last.finished) {
            return replaceLast(transcript = transcript, item = last.copy(finished = true))
        }
        return transcript
    }

    private fun add(transcript: KiroTranscript, item: KiroTranscriptItem): KiroTranscript {
        return KiroTranscript(items = transcript.items + item)
    }

    private fun replaceLast(transcript: KiroTranscript, item: KiroTranscriptItem): KiroTranscript {
        return KiroTranscript(items = transcript.items.dropLast(1) + item)
    }

    private fun cappedOutput(text: String): String {
        return if (text.length > MAX_OUTPUT_CHARS) text.take(MAX_OUTPUT_CHARS) else text
    }

    private fun capped(text: String): String {
        return if (text.length > MAX_ITEM_CHARS) text.take(MAX_ITEM_CHARS) else text
    }
}