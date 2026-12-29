package com.github.fnunezkanut.bbcloud.workthread

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.time.Instant

@Tag("unit")
class SpecyModeDecisionTest {
    private val basePath = Path.of("/home/dev/projects/my-repo")
    private val record = WorkThreadRecord(
        name = "20261228-091530",
        branchName = "main",
        worktreePath = basePath,
        sourceCheckoutRoot = basePath,
        repoSlug = "my-repo",
        workspace = null,
        createdAt = Instant.parse("2026-12-28T09:15:30Z"),
        startPoint = null,
        fetchFailed = false
    )

    private fun input(projectBasePath: Path? = basePath, record: WorkThreadRecord? = null, branch: String? = "main"): WorkThreadEntryInput {
        return WorkThreadEntryInput(projectBasePath = projectBasePath, projectName = "my-repo", record = record, currentBranch = branch)
    }

    @Test
    fun `decide - a project with a current plan shows it`() {
        // GIVEN
        val entry = input(record = record)

        // WHEN
        val decision = SpecyModeDecision.decide(input = entry)

        // THEN
        decision shouldBe SpecyModeDecision.WorkThread(record = record)
    }

    @Test
    fun `decide - a renamed plan is still current`() {
        // GIVEN
        val renamed = record.copy(name = "20261228-091530.AddLoginRetry")

        // WHEN
        val decision = SpecyModeDecision.decide(input = input(record = renamed))

        // THEN
        decision shouldBe SpecyModeDecision.WorkThread(record = renamed)
    }

    @Test
    fun `decide - a project without a plan starts a new one`() {
        // GIVEN
        val entry = input()

        // WHEN
        val decision = SpecyModeDecision.decide(input = entry)

        // THEN
        decision shouldBe SpecyModeDecision.NewPlan(projectRoot = basePath, projectName = "my-repo", branch = "main")
    }

    @Test
    fun `decide - an older Specy record is ignored`() {
        // GIVEN
        val legacy = record.copy(name = "PROJ-482_login-fix")

        // WHEN
        val decision = SpecyModeDecision.decide(input = input(record = legacy))

        // THEN
        decision shouldBe SpecyModeDecision.NewPlan(projectRoot = basePath, projectName = "my-repo", branch = "main")
    }

    @Test
    fun `decide - a project without git or with a detached HEAD can still plan`() {
        // GIVEN
        val entry = input(branch = null)

        // WHEN
        val decision = SpecyModeDecision.decide(input = entry)

        // THEN
        decision shouldBe SpecyModeDecision.NewPlan(projectRoot = basePath, projectName = "my-repo", branch = null)
    }

    @Test
    fun `decide - a window without a base path has no project`() {
        // GIVEN
        val entry = input(projectBasePath = null)

        // WHEN
        val decision = SpecyModeDecision.decide(input = entry)

        // THEN
        decision shouldBe SpecyModeDecision.NoProject
    }

    @Test
    fun `decide - a continued plan file without a Specy name is current`() {
        // GIVEN
        val continued = record.copy(name = "notes", planFileName = "notes.md")

        // WHEN
        val decision = SpecyModeDecision.decide(input = input(record = continued))

        // THEN
        decision shouldBe SpecyModeDecision.WorkThread(record = continued)
    }
}