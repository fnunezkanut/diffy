package com.github.fnunezkanut.bbcloud.workthread

import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.time.Instant

@Tag("unit")
class SpecyPlanRenamerTest {
    @TempDir
    lateinit var root: Path

    private val renamedRecords = mutableListOf<Pair<Path, String>>()

    private fun record(name: String = "20261228-091530"): WorkThreadRecord {
        return WorkThreadRecord(
            name = name,
            branchName = "main",
            worktreePath = root,
            sourceCheckoutRoot = root,
            repoSlug = "my-repo",
            workspace = null,
            createdAt = Instant.parse("2026-12-28T09:15:30Z"),
            startPoint = null,
            fetchFailed = false,
            kiroSessionId = "sess_1"
        )
    }

    private fun renamer(): SpecyPlanRenamer {
        return SpecyPlanRenamer(
            readPlan = { path -> if (Files.isRegularFile(path)) Files.readString(path) else null },
            planFileExists = { path -> Files.exists(path) },
            moveFile = { from, to -> Files.move(from, to) },
            renameRecord = { worktreePath, name ->
                renamedRecords += worktreePath to name
                record().copy(name = name)
            }
        )
    }

    private fun writePlan(name: String, content: String): Path {
        val path = WorkThreadPlanFile.path(projectRoot = root, workThreadName = name)
        Files.createDirectories(path.parent)
        Files.writeString(path, content)
        return path
    }

    @Test
    fun `rename - should move the plan to the slugged name and rename the record`() {
        // GIVEN
        val original = writePlan(name = "20261228-091530", content = "# Plan\n\n- [ ] 1. Do it\n<!-- diffy:slug=FixLoginRetry -->\n")
        val renamer = renamer()

        // WHEN
        val name = renamer.targetName(record = record(), projectRoot = root)
        val renamed = runBlocking { renamer.rename(record = record(), projectRoot = root, name = name) }

        // THEN
        assertSoftly {
            name shouldBe "20261228-091530.FixLoginRetry"
            Files.exists(original) shouldBe false
            Files.readString(WorkThreadPlanFile.path(projectRoot = root, workThreadName = name)).contains("Do it") shouldBe true
            renamed.name shouldBe name
            renamed.kiroSessionId shouldBe "sess_1"
            renamedRecords shouldBe listOf(root to name)
        }
    }

    @Test
    fun `targetName - should never pick a taken name and never rename a plan that has its slug`() {
        // GIVEN
        writePlan(name = "20261228-091530", content = "# Plan\n<!-- diffy:slug=Fix -->\n")
        writePlan(name = "20261228-091530.Fix", content = "older")
        val renamer = renamer()
        val slugged = record(name = "20261228-091530.Other")

        // WHEN
        val name = renamer.targetName(record = record(), projectRoot = root)
        val kept = renamer.targetName(record = slugged, projectRoot = root)
        val unchanged = runBlocking { renamer.rename(record = slugged, projectRoot = root, name = kept) }

        // THEN
        assertSoftly {
            name shouldBe "20261228-091530.Fix2"
            kept shouldBe "20261228-091530.Other"
            unchanged shouldBe slugged
            renamedRecords shouldBe emptyList()
        }
    }

    @Test
    fun `rename - should leave the record alone when the file cannot be moved`() {
        // GIVEN
        writePlan(name = "20261228-091530", content = "# Plan\n")
        writePlan(name = "20261228-091530.Plan", content = "in the way")
        val renamer = renamer()

        // WHEN
        val failure = shouldThrow<IOException> {
            runBlocking { renamer.rename(record = record(), projectRoot = root, name = "20261228-091530.Plan") }
        }

        // THEN
        assertSoftly {
            (failure is FileAlreadyExistsException) shouldBe true
            renamedRecords shouldBe emptyList()
        }
    }

    @Test
    fun `targetName - should keep the name of a plan file without a Specy name`() {
        // GIVEN
        val continued = record(name = "plan_1798453529_x").copy(planFileName = "plan_1798453529_x.md")
        Files.createDirectories(WorkThreadPlanFile.plansFolder(projectRoot = root))
        Files.writeString(WorkThreadPlanFile.path(projectRoot = root, record = continued), "# Plan\n\n- [ ] 1. Do it\n<!-- diffy:slug=DoIt -->\n")

        // WHEN
        val name = renamer().targetName(record = continued, projectRoot = root)

        // THEN
        name shouldBe "plan_1798453529_x"
    }
}