package com.github.fnunezkanut.bbcloud.workthread

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import kotlinx.datetime.TimeZone
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.time.Instant

@Tag("unit")
class SpecyProjectAdopterTest {
    private val root = Path.of("/home/dev/projects/my-repo")
    private val now = Instant.parse("2026-12-28T09:15:30Z")
    private val registered = mutableListOf<WorkThreadRecord>()

    private fun adopter(existing: Set<Path> = emptySet()): SpecyProjectAdopter {
        return SpecyProjectAdopter(
            now = { now },
            timeZone = { TimeZone.UTC },
            planFileExists = { path -> path in existing },
            register = { record -> registered += record }
        )
    }

    @Test
    fun `start - should register a plan named after the local time of the first prompt`() {
        // GIVEN
        val plan = SpecyModeDecision.NewPlan(projectRoot = root, projectName = "my-repo", branch = "main")

        // WHEN
        val record = adopter().start(plan = plan)

        // THEN
        assertSoftly {
            record.name shouldBe "20261228-091530"
            record.worktreePath shouldBe root
            record.sourceCheckoutRoot shouldBe root
            record.branchName shouldBe "main"
            record.repoSlug shouldBe "my-repo"
            record.createdAt shouldBe now
            record.isCurrent shouldBe true
            record.isImplementing shouldBe false
            registered shouldBe listOf(record)
        }
    }

    @Test
    fun `start - should add a number when a plan file of that name exists, and work without git`() {
        // GIVEN
        val existing = setOf(WorkThreadPlanFile.path(projectRoot = root, workThreadName = "20261228-091530"))
        val plan = SpecyModeDecision.NewPlan(projectRoot = root, projectName = "my-repo", branch = null)

        // WHEN
        val record = adopter(existing = existing).start(plan = plan)

        // THEN
        assertSoftly {
            record.name shouldBe "20261228-091530-2"
            record.branchName shouldBe "my-repo"
        }
    }
}