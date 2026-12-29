package com.github.fnunezkanut.bbcloud.workthread

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString

@Tag("unit")
class WorkThreadPlanFileTest {
    @TempDir
    lateinit var projectRoot: Path

    @Test
    fun `path - should point at the plan file under agents plans`() {
        // GIVEN
        val name = "JIRA-123_test"

        // WHEN
        val path = WorkThreadPlanFile.path(projectRoot = projectRoot, workThreadName = name)

        // THEN
        path.invariantSeparatorsPathString.endsWith("/.agents/plans/JIRA-123_test.plan.md") shouldBe true
    }

    @Test
    fun `createIfMissing - should create the folders and write the content`() {
        // GIVEN
        val path = WorkThreadPlanFile.path(projectRoot = projectRoot, workThreadName = "JIRA-123_test")

        // WHEN
        val created = WorkThreadPlanFile.createIfMissing(path = path, content = "# JIRA-123_test\n")

        // THEN
        assertSoftly {
            created shouldBe true
            Files.readString(path) shouldBe "# JIRA-123_test\n"
        }
    }

    @Test
    fun `createIfMissing - should keep an existing file`() {
        // GIVEN
        val path = WorkThreadPlanFile.path(projectRoot = projectRoot, workThreadName = "JIRA-123_test")
        Files.createDirectories(path.parent)
        Files.writeString(path, "## User's plan prompt\n\nKeep me\n")

        // WHEN
        val created = WorkThreadPlanFile.createIfMissing(path = path, content = "# JIRA-123_test\n")

        // THEN
        assertSoftly {
            created shouldBe false
            Files.readString(path) shouldBe "## User's plan prompt\n\nKeep me\n"
        }
    }
}