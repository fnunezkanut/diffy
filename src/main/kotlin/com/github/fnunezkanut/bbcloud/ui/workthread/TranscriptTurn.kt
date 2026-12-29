package com.github.fnunezkanut.bbcloud.ui.workthread

import com.github.fnunezkanut.bbcloud.kiro.acp.KiroTranscriptItem
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadTurnSummary

/** One kiro-cli turn of the Specy transcript: its [summary] (null when unknown) and its [items], prompt first. */
internal data class TranscriptTurn(val summary: WorkThreadTurnSummary?, val items: List<KiroTranscriptItem>)

/**
 * [items] split into turns: a turn starts at each [KiroTranscriptItem.UserPrompt], and the n-th turn gets the n-th of
 * [turns] as its summary. Items before the first prompt form a turn without a summary.
 */
internal fun transcriptTurns(items: List<KiroTranscriptItem>, turns: List<WorkThreadTurnSummary>): List<TranscriptTurn> {
    val groups = mutableListOf<MutableList<KiroTranscriptItem>>()
    var leading: MutableList<KiroTranscriptItem>? = null
    items.forEach { item ->
        when {
            item is KiroTranscriptItem.UserPrompt -> groups.add(mutableListOf(item))
            groups.isEmpty() -> (leading ?: mutableListOf<KiroTranscriptItem>().also { list -> leading = list }).add(item)
            else -> groups.last().add(item)
        }
    }
    val prompted = groups.mapIndexed { index, group -> TranscriptTurn(summary = turns.getOrNull(index), items = group) }
    return listOfNotNull(leading?.let { list -> TranscriptTurn(summary = null, items = list) }) + prompted
}