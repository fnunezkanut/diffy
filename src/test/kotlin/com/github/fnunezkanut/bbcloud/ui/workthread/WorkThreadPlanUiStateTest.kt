package com.github.fnunezkanut.bbcloud.ui.workthread

import com.github.fnunezkanut.bbcloud.workthread.BuildBaseline
import com.github.fnunezkanut.bbcloud.workthread.BuildChangedFile
import com.github.fnunezkanut.bbcloud.workthread.BuildChanges
import com.github.fnunezkanut.bbcloud.workthread.BuildFileStatus
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadPlanRun
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadPlanRunStatus
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadTurnKind
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class WorkThreadPlanUiStateTest {
    private val root = Path.of("/tmp/project")

    private val changes = BuildChanges(
        baselines = listOf(BuildBaseline(repositoryRoot = root, treeHash = "a".repeat(40))),
        files = listOf(
            BuildChangedFile(
                repositoryRoot = root,
                path = "src/Main.kt",
                displayPath = "src/Main.kt",
                status = BuildFileStatus.Modified,
                linesAdded = 1,
                linesRemoved = 0,
                isBinary = false
            )
        )
    )

    private fun stateWith(status: WorkThreadPlanRunStatus, kind: WorkThreadTurnKind, buildChanges: BuildChanges?): WorkThreadPlanUiState {
        return WorkThreadPlanUiState(run = WorkThreadPlanRun(status = status, kind = kind, buildChanges = buildChanges))
    }

    @Nested
    inner class ShowBuildChanges {
        @Test
        fun `showBuildChanges - should be false while a turn runs`() {
            // GIVEN
            val state = stateWith(status = WorkThreadPlanRunStatus.Running, kind = WorkThreadTurnKind.Implement, buildChanges = changes)

            // WHEN / THEN
            state.showBuildChanges shouldBe false
        }

        @Test
        fun `showBuildChanges - should be false after a Clarify turn`() {
            // GIVEN
            val state = stateWith(status = WorkThreadPlanRunStatus.Completed, kind = WorkThreadTurnKind.Clarify, buildChanges = changes)

            // WHEN / THEN
            state.showBuildChanges shouldBe false
        }

        @Test
        fun `showBuildChanges - should be false without changes`() {
            // GIVEN
            val state = stateWith(status = WorkThreadPlanRunStatus.Completed, kind = WorkThreadTurnKind.Implement, buildChanges = null)

            // WHEN / THEN
            state.showBuildChanges shouldBe false
        }

        @Test
        fun `showBuildChanges - should be true for a finished Implement turn with changes`() {
            // GIVEN
            val statuses = listOf(
                WorkThreadPlanRunStatus.Completed,
                WorkThreadPlanRunStatus.PartlyImplemented,
                WorkThreadPlanRunStatus.Failed,
                WorkThreadPlanRunStatus.TimedOut,
                WorkThreadPlanRunStatus.Idle
            )

            // WHEN
            val shown = statuses.map { status -> stateWith(status = status, kind = WorkThreadTurnKind.Implement, buildChanges = changes).showBuildChanges }

            // THEN
            assertSoftly {
                shown.forEach { value -> value shouldBe true }
            }
        }
    }
}