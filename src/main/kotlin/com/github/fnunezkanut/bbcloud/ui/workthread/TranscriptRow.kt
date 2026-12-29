package com.github.fnunezkanut.bbcloud.ui.workthread

import com.github.fnunezkanut.bbcloud.kiro.acp.KiroToolKind
import com.github.fnunezkanut.bbcloud.kiro.acp.KiroTranscriptItem
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadPlanRunStatus
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadTurnKind

/** One row of the Specy transcript: a single item, or two or more commands kiro-cli ran one after another. */
internal sealed interface TranscriptRow {
    data class Single(val item: KiroTranscriptItem) : TranscriptRow

    data class Commands(val calls: List<KiroTranscriptItem.ToolCall>) : TranscriptRow
}

/**
 * The rows of [items] in order. Two or more execute tool calls directly next to each other become one
 * [TranscriptRow.Commands] row, as the JetBrains Air chat groups them; every other item is a [TranscriptRow.Single] row.
 */
internal fun transcriptRows(items: List<KiroTranscriptItem>): List<TranscriptRow> {
    val rows = mutableListOf<TranscriptRow>()
    val pending = mutableListOf<KiroTranscriptItem.ToolCall>()

    fun flush() {
        when (pending.size) {
            0 -> {}
            1 -> {
                rows.add(TranscriptRow.Single(item = pending.single()))
            }
            else -> {
                rows.add(TranscriptRow.Commands(calls = pending.toList()))
            }
        }
        pending.clear()
    }
    items.forEach { item ->
        if (item is KiroTranscriptItem.ToolCall && item.kind == KiroToolKind.Execute) {
            pending.add(item)
        } else {
            flush()
            rows.add(TranscriptRow.Single(item = item))
        }
    }
    flush()
    return rows
}

/**
 * The index in [rows] of kiro-cli's reply that waits for the user: the last agent message of a completed Plan or Clarify
 * turn, which asks the plan's questions or says the plan is ready. Null while the turn runs, after an Implement turn,
 * or when the turn has no agent message.
 */
internal fun awaitingReplyRowIndex(rows: List<TranscriptRow>, status: WorkThreadPlanRunStatus, kind: WorkThreadTurnKind): Int? {
    if (status != WorkThreadPlanRunStatus.Completed || kind == WorkThreadTurnKind.Implement) {
        return null
    }
    val index = rows.indexOfLast { row -> row is TranscriptRow.Single && row.item is KiroTranscriptItem.AgentMessage }
    return index.takeIf { found -> found >= 0 }
}