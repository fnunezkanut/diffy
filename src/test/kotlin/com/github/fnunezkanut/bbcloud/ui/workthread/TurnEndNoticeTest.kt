package com.github.fnunezkanut.bbcloud.ui.workthread

import com.github.fnunezkanut.bbcloud.workthread.WorkThreadPlanRun
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadPlanRunStatus
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadTurnKind
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class TurnEndNoticeTest {
    private fun run(kind: WorkThreadTurnKind, status: WorkThreadPlanRunStatus, remainingSteps: Int? = null): WorkThreadPlanRun {
        return WorkThreadPlanRun(status = status, kind = kind, remainingSteps = remainingSteps)
    }

    @Test
    fun `turnEndNotice - should report ended Plan, Clarify and Implement turns`() {
        // GIVEN
        val planRunning = run(kind = WorkThreadTurnKind.Plan, status = WorkThreadPlanRunStatus.Running)
        val clarifyRunning = run(kind = WorkThreadTurnKind.Clarify, status = WorkThreadPlanRunStatus.Running)
        val implementRunning = run(kind = WorkThreadTurnKind.Implement, status = WorkThreadPlanRunStatus.Running)

        // WHEN
        val planned = turnEndNotice(previous = planRunning, current = run(kind = WorkThreadTurnKind.Plan, status = WorkThreadPlanRunStatus.Completed))
        val questions = turnEndNotice(previous = clarifyRunning, current = run(kind = WorkThreadTurnKind.Clarify, status = WorkThreadPlanRunStatus.Completed))
        val implemented =
            turnEndNotice(previous = implementRunning, current = run(kind = WorkThreadTurnKind.Implement, status = WorkThreadPlanRunStatus.Completed))
        val partly = turnEndNotice(
            previous = implementRunning,
            current = run(kind = WorkThreadTurnKind.Implement, status = WorkThreadPlanRunStatus.PartlyImplemented, remainingSteps = 3)
        )
        val failed = turnEndNotice(previous = implementRunning, current = run(kind = WorkThreadTurnKind.Implement, status = WorkThreadPlanRunStatus.TimedOut))

        // THEN
        assertSoftly {
            planned shouldBe TurnEndNotice.QuestionsReady
            questions shouldBe TurnEndNotice.QuestionsReady
            implemented shouldBe TurnEndNotice.Implemented
            partly shouldBe TurnEndNotice.PartlyImplemented(remainingSteps = 3)
            failed shouldBe TurnEndNotice.ImplementationFailed
        }
    }

    @Test
    fun `turnEndNotice - should stay quiet for failed plans, stopped turns, replays and turns still running`() {
        // GIVEN
        val planRunning = run(kind = WorkThreadTurnKind.Plan, status = WorkThreadPlanRunStatus.Running)
        val implementRunning = run(kind = WorkThreadTurnKind.Implement, status = WorkThreadPlanRunStatus.Running)
        val restoring = run(kind = WorkThreadTurnKind.Plan, status = WorkThreadPlanRunStatus.Restoring)

        // WHEN
        val plan = turnEndNotice(previous = planRunning, current = run(kind = WorkThreadTurnKind.Plan, status = WorkThreadPlanRunStatus.NoPlanWritten))
        val stopped = turnEndNotice(previous = implementRunning, current = run(kind = WorkThreadTurnKind.Implement, status = WorkThreadPlanRunStatus.Idle))
        val replay = turnEndNotice(previous = restoring, current = run(kind = WorkThreadTurnKind.Implement, status = WorkThreadPlanRunStatus.Completed))
        val compacting =
            turnEndNotice(previous = implementRunning, current = run(kind = WorkThreadTurnKind.Implement, status = WorkThreadPlanRunStatus.Compacting))

        // THEN
        assertSoftly {
            plan shouldBe null
            stopped shouldBe null
            replay shouldBe null
            compacting shouldBe null
        }
    }
}