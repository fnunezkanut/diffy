package com.github.fnunezkanut.bbcloud.ui.workthread

import com.github.fnunezkanut.bbcloud.workthread.WorkThreadPlanRunStatus
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class KiroPlanPromptTextTest {
    @Test
    fun `kiroCliLabelText - should be only the version`() {
        // WHEN
        val text = kiroCliLabelText(version = "3.13.0")

        // THEN
        text shouldBe "3.13.0"
    }

    @Test
    fun `kiroCliLabelText - should be null when the version is unknown`() {
        // WHEN
        val text = kiroCliLabelText(version = null)

        // THEN
        text.shouldBeNull()
    }

    @Test
    fun `kiroCliLabelTooltip - should name kiro-cli with the version when known`() {
        // THEN
        assertSoftly {
            kiroCliLabelTooltip(version = "3.13.0") shouldBe "kiro-cli 3.13.0"
            kiroCliLabelTooltip(version = null) shouldBe "kiro-cli"
        }
    }

    @Test
    fun `memoryReflectionLabel - should say on or off`() {
        // THEN
        assertSoftly {
            memoryReflectionLabel(enabled = true) shouldBe "Memory reflection: On"
            memoryReflectionLabel(enabled = false) shouldBe "Memory reflection: Off"
        }
    }

    @Test
    fun `newLineHintText - should put the shortcut in the hint`() {
        // GIVEN
        val macShortcut = "⇧⏎"
        val otherShortcut = "Shift+Enter"

        // WHEN
        val macHint = newLineHintText(shortcut = macShortcut)
        val otherHint = newLineHintText(shortcut = otherShortcut)

        // THEN
        assertSoftly {
            macHint shouldBe "Press ⇧⏎ for a new line"
            otherHint shouldBe "Press Shift+Enter for a new line"
        }
    }

    @Test
    fun `newLineAndSkillsHintText - should mention the slash for Kiro skills`() {
        // WHEN
        val hint = newLineAndSkillsHintText(shortcut = "⇧⏎")

        // THEN
        hint shouldBe "Press ⇧⏎ for a new line, / for Kiro skills"
    }

    @Test
    fun `sendTooltipText - should put the shortcut in the tooltip`() {
        // GIVEN
        val macShortcut = "⏎"
        val otherShortcut = "Enter"

        // WHEN
        val macTooltip = sendTooltipText(shortcut = macShortcut)
        val otherTooltip = sendTooltipText(shortcut = otherShortcut)

        // THEN
        assertSoftly {
            macTooltip shouldBe "Send (⏎)"
            otherTooltip shouldBe "Send (Enter)"
        }
    }

    @Test
    fun `stopKiroCliEnabled - should be true only while a turn can be stopped`() {
        // THEN
        assertSoftly {
            stopKiroCliEnabled(status = WorkThreadPlanRunStatus.Starting) shouldBe true
            stopKiroCliEnabled(status = WorkThreadPlanRunStatus.Compacting) shouldBe true
            stopKiroCliEnabled(status = WorkThreadPlanRunStatus.Running) shouldBe true
            stopKiroCliEnabled(status = WorkThreadPlanRunStatus.Restoring) shouldBe false
            stopKiroCliEnabled(status = WorkThreadPlanRunStatus.Cancelling) shouldBe false
            stopKiroCliEnabled(status = WorkThreadPlanRunStatus.Idle) shouldBe false
            stopKiroCliEnabled(status = WorkThreadPlanRunStatus.Completed) shouldBe false
        }
    }

    @Test
    fun `stopKiroCliLabel - should say stopping while cancelling`() {
        // THEN
        assertSoftly {
            stopKiroCliLabel(status = WorkThreadPlanRunStatus.Cancelling) shouldBe "Stopping kiro-cli..."
            stopKiroCliLabel(status = WorkThreadPlanRunStatus.Running) shouldBe "Stop kiro-cli"
        }
    }
}