package com.github.fnunezkanut.bbcloud.workthread

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class RestoredRunTest {
    @Test
    fun `restoredRun - should complete Plan and Clarify only with a written plan`() {
        // GIVEN
        val plan = WorkThreadTurnKind.Plan
        val clarify = WorkThreadTurnKind.Clarify

        // WHEN
        val planWritten = restoredRun(lastKind = plan, hasPlan = true, uncheckedSteps = 3)
        val planMissing = restoredRun(lastKind = plan, hasPlan = false, uncheckedSteps = 0)
        val clarifyWritten = restoredRun(lastKind = clarify, hasPlan = true, uncheckedSteps = 3)
        val nothingReplayed = restoredRun(lastKind = null, hasPlan = true, uncheckedSteps = 3)

        // THEN
        assertSoftly {
            planWritten shouldBe RestoredRun(kind = plan, status = WorkThreadPlanRunStatus.Completed)
            planMissing shouldBe RestoredRun(kind = plan, status = WorkThreadPlanRunStatus.Idle)
            clarifyWritten shouldBe RestoredRun(kind = clarify, status = WorkThreadPlanRunStatus.Completed)
            nothingReplayed shouldBe RestoredRun(kind = plan, status = WorkThreadPlanRunStatus.Completed)
        }
    }

    @Test
    fun `restoredRun - should complete Implement only when no plan step is left unchecked`() {
        // GIVEN
        val implement = WorkThreadTurnKind.Implement

        // WHEN
        val continuing = restoredRun(lastKind = implement, hasPlan = true, uncheckedSteps = 2)
        val done = restoredRun(lastKind = implement, hasPlan = true, uncheckedSteps = 0)

        // THEN
        assertSoftly {
            continuing shouldBe RestoredRun(kind = implement, status = WorkThreadPlanRunStatus.Idle)
            done shouldBe RestoredRun(kind = implement, status = WorkThreadPlanRunStatus.Completed)
        }
    }
}