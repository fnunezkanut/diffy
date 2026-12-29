package com.github.fnunezkanut.bbcloud.ui.workthread

import com.github.fnunezkanut.bbcloud.kiro.acp.KiroTranscriptItem
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadTurnKind
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadTurnSummary
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class TranscriptTurnTest {
    private val plan = WorkThreadTurnSummary(kind = WorkThreadTurnKind.Plan, startedAt = null, credits = 0.5)
    private val clarify = WorkThreadTurnSummary(kind = WorkThreadTurnKind.Clarify, startedAt = null)

    @Test
    fun `transcriptTurns - should start a turn at each prompt and match the summaries by order`() {
        // GIVEN
        val items = listOf(
            KiroTranscriptItem.UserPrompt(text = "Fix the login"),
            KiroTranscriptItem.AgentMessage(text = "Planned."),
            KiroTranscriptItem.UserPrompt(text = "Clarify the plan"),
            KiroTranscriptItem.Notice(text = "Compacted", isError = false),
            KiroTranscriptItem.AgentMessage(text = "1. Which option?")
        )

        // WHEN
        val turns = transcriptTurns(items = items, turns = listOf(plan, clarify))

        // THEN
        turns shouldBe listOf(
            TranscriptTurn(summary = plan, items = items.subList(0, 2)),
            TranscriptTurn(summary = clarify, items = items.subList(2, 5))
        )
    }

    @Test
    fun `transcriptTurns - should keep items before the first prompt and tolerate missing summaries`() {
        // GIVEN
        val notice = KiroTranscriptItem.Notice(text = "Loading", isError = false)
        val first = KiroTranscriptItem.UserPrompt(text = "Fix the login")
        val second = KiroTranscriptItem.UserPrompt(text = "Implement the plan")

        // WHEN
        val turns = transcriptTurns(items = listOf(notice, first, second), turns = listOf(plan))

        // THEN
        turns shouldBe listOf(
            TranscriptTurn(summary = null, items = listOf(notice)),
            TranscriptTurn(summary = plan, items = listOf(first)),
            TranscriptTurn(summary = null, items = listOf(second))
        )
    }
}