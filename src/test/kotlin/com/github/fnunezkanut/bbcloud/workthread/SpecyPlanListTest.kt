package com.github.fnunezkanut.bbcloud.workthread

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kotlinx.datetime.TimeZone
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.time.Instant

@Tag("unit")
class SpecyPlanListTest {
    private val root = Path.of("/home/dev/projects/my-repo")
    private val folder = WorkThreadPlanFile.plansFolder(projectRoot = root)

    private fun list(files: List<String>, modified: Map<String, Instant> = emptyMap()): SpecyPlanList {
        return SpecyPlanList(
            listMarkdownFiles = { path -> if (path == folder) files.map { name -> folder.resolve(name) } else emptyList() },
            lastModified = { path -> modified[path.fileName.toString()] },
            timeZone = { TimeZone.UTC }
        )
    }

    @Test
    fun `read - should give nothing for an empty or missing folder`() {
        // WHEN
        val plans = list(files = emptyList()).read(projectRoot = root)

        // THEN
        plans.shouldBeEmpty()
    }

    @Test
    fun `read - should order Specy plans by the timestamp in their name, newest first`() {
        // GIVEN files whose last-modified times run the other way
        val files = listOf("20261227-080000.plan.md", "20261228-101111.FixLogin.plan.md", "20261228-090000.plan.md")
        val modified = mapOf(
            "20261227-080000.plan.md" to Instant.parse("2026-12-28T12:00:00Z"),
            "20261228-101111.FixLogin.plan.md" to Instant.parse("2026-12-01T00:00:00Z")
        )

        // WHEN
        val plans = list(files = files, modified = modified).read(projectRoot = root)

        // THEN
        assertSoftly {
            plans.map { entry -> entry.fileName } shouldBe listOf("20261228-101111.FixLogin.plan.md", "20261228-090000.plan.md", "20261227-080000.plan.md")
            plans.first().time shouldBe Instant.parse("2026-12-28T10:11:11Z")
        }
    }

    @Test
    fun `read - should use the last-modified time of names without a date and the Unix seconds of plan_ names`() {
        // GIVEN
        val files = listOf("notes.md", "20261228-090000.plan.md", "plan_1798453529_specy-sessions.md")
        val modified = mapOf(
            "notes.md" to Instant.parse("2026-12-28T09:30:00Z"),
            "plan_1798453529_specy-sessions.md" to Instant.parse("2020-01-01T00:00:00Z")
        )

        // WHEN
        val plans = list(files = files, modified = modified).read(projectRoot = root)

        // THEN
        assertSoftly {
            plans.map { entry -> entry.fileName } shouldBe listOf("plan_1798453529_specy-sessions.md", "notes.md", "20261228-090000.plan.md")
            plans.first().time shouldBe Instant.fromEpochSeconds(epochSeconds = 1_798_453_529)
        }
    }

    @Test
    fun `read - should map file names to record names`() {
        // GIVEN
        val files = listOf("20261228-101111.plan.md", "20261228-101112.FixLogin.plan.md", "plan_1798453529_x.md", "notes.plan.md")

        // WHEN
        val plans = list(files = files).read(projectRoot = root).associateBy { entry -> entry.fileName }

        // THEN
        assertSoftly {
            plans.getValue("20261228-101111.plan.md").recordName shouldBe "20261228-101111"
            plans.getValue("20261228-101111.plan.md").planFileName shouldBe null
            plans.getValue("20261228-101112.FixLogin.plan.md").recordName shouldBe "20261228-101112.FixLogin"
            plans.getValue("20261228-101112.FixLogin.plan.md").planFileName shouldBe null
            plans.getValue("plan_1798453529_x.md").recordName shouldBe "plan_1798453529_x"
            plans.getValue("plan_1798453529_x.md").planFileName shouldBe "plan_1798453529_x.md"
            plans.getValue("notes.plan.md").recordName shouldBe "notes.plan"
            plans.getValue("notes.plan.md").planFileName shouldBe "notes.plan.md"
            plans.getValue("notes.plan.md").path shouldBe folder.resolve("notes.plan.md")
        }
    }

    @Test
    fun `read - should order plans of the same time by file name, last first`() {
        // GIVEN
        val time = Instant.parse("2026-12-28T09:30:00Z")
        val modified = mapOf("alpha.md" to time, "beta.md" to time)

        // WHEN
        val plans = list(files = listOf("alpha.md", "beta.md"), modified = modified).read(projectRoot = root)

        // THEN
        plans.map { entry -> entry.fileName } shouldBe listOf("beta.md", "alpha.md")
    }
}