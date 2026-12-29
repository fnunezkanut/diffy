package com.github.fnunezkanut.bbcloud.workthread

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class ChangedFilesComparisonTest {
    @Test
    fun `changedOutsidePlan - should list new and changed files except the plan, relative to the root`() {
        // GIVEN
        val before = mapOf("/repo/src/Old.kt" to "MODIFICATION:1", "/repo/src/Same.kt" to "MODIFICATION:1")
        val after = mapOf(
            "/repo/src/Old.kt" to "MODIFICATION:2",
            "/repo/src/Same.kt" to "MODIFICATION:1",
            "/repo/src/New.kt" to "UNVERSIONED",
            "/repo/.agents/plans/login.plan.md" to "UNVERSIONED",
            "/elsewhere/x.txt" to "UNVERSIONED"
        )

        // WHEN
        val changed = ChangedFilesComparison.changedOutsidePlan(
            before = before,
            after = after,
            planFile = Path.of("/repo/.agents/plans/login.plan.md"),
            projectRoot = Path.of("/repo")
        )

        // THEN
        changed shouldBe listOf("/elsewhere/x.txt", "src/New.kt", "src/Old.kt")
    }
}