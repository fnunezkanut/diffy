package com.github.fnunezkanut.bbcloud.workthread

import com.github.fnunezkanut.bbcloud.git.FileLineCount
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.maps.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class BuildDiffParserTest {
    @Nested
    inner class NameStatus {
        @Test
        fun `nameStatus - should map added, modified, type change and deleted codes`() {
            // GIVEN
            val output = "A\u0000src/New.kt\u0000M\u0000src/Main.kt\u0000T\u0000bin/tool\u0000D\u0000old.txt\u0000"

            // WHEN
            val result = BuildDiffParser.nameStatus(output = output)

            // THEN
            result shouldContainExactly mapOf(
                "src/New.kt" to BuildFileStatus.Added,
                "src/Main.kt" to BuildFileStatus.Modified,
                "bin/tool" to BuildFileStatus.Modified,
                "old.txt" to BuildFileStatus.Deleted
            )
        }

        @Test
        fun `nameStatus - should return nothing for empty output`() {
            // WHEN
            val result = BuildDiffParser.nameStatus(output = "")

            // THEN
            result.shouldBeEmpty()
        }

        @Test
        fun `nameStatus - should skip an incomplete trailing pair`() {
            // GIVEN
            val output = "M\u0000src/Main.kt\u0000A\u0000"

            // WHEN
            val result = BuildDiffParser.nameStatus(output = output)

            // THEN
            result shouldContainExactly mapOf("src/Main.kt" to BuildFileStatus.Modified)
        }
    }

    @Nested
    inner class Numstat {
        @Test
        fun `numstat - should read counts, binary files and paths with spaces and tabs`() {
            // GIVEN
            val output = "3\t1\tsrc/Main.kt\u0000-\t-\timage.png\u00000\t5\tdocs/my file\twith tab.md\u0000"

            // WHEN
            val result = BuildDiffParser.numstat(output = output)

            // THEN
            result shouldContainExactly mapOf(
                "src/Main.kt" to FileLineCount(linesAdded = 3, linesRemoved = 1, isBinary = false),
                "image.png" to FileLineCount(linesAdded = 0, linesRemoved = 0, isBinary = true),
                "docs/my file\twith tab.md" to FileLineCount(linesAdded = 0, linesRemoved = 5, isBinary = false)
            )
        }

        @Test
        fun `numstat - should skip malformed records`() {
            // GIVEN
            val output = "x\t1\tsrc/A.kt\u00002\tsrc/B.kt\u00004\t2\t\u00001\t1\tsrc/C.kt\u0000"

            // WHEN
            val result = BuildDiffParser.numstat(output = output)

            // THEN
            result shouldContainExactly mapOf("src/C.kt" to FileLineCount(linesAdded = 1, linesRemoved = 1, isBinary = false))
        }
    }

    @Nested
    inner class ChangedFiles {
        private val repositoryRoot = Path.of("/tmp/project")

        @Test
        fun `changedFiles - should join status and counts and leave out the plan file`() {
            // GIVEN
            val nameStatus = "M\u0000src/Main.kt\u0000A\u0000.agents/plans/x.plan.md\u0000D\u0000old.txt\u0000"
            val numstat = "3\t1\tsrc/Main.kt\u00001\t0\t.agents/plans/x.plan.md\u0000"

            // WHEN
            val files = BuildDiffParser.changedFiles(
                repositoryRoot = repositoryRoot,
                projectRoot = repositoryRoot,
                nameStatus = nameStatus,
                numstat = numstat,
                excluded = Path.of("/tmp/project/.agents/plans/x.plan.md")
            )

            // THEN
            files.map { file -> file.path } shouldContainExactly listOf("src/Main.kt", "old.txt")
            assertSoftly(files[0]) {
                status shouldBe BuildFileStatus.Modified
                linesAdded shouldBe 3
                linesRemoved shouldBe 1
                isBinary shouldBe false
                displayPath shouldBe "src/Main.kt"
                fileName shouldBe "Main.kt"
                folder shouldBe "src"
            }
            assertSoftly(files[1]) {
                status shouldBe BuildFileStatus.Deleted
                linesAdded shouldBe 0
                linesRemoved shouldBe 0
                isBinary shouldBe false
                folder shouldBe ""
            }
        }

        @Test
        fun `changedFiles - should show paths relative to a project root inside the repository`() {
            // GIVEN
            val nameStatus = "M\u0000app/src/Main.kt\u0000"

            // WHEN
            val files = BuildDiffParser.changedFiles(
                repositoryRoot = repositoryRoot,
                projectRoot = Path.of("/tmp/project/app"),
                nameStatus = nameStatus,
                numstat = "",
                excluded = null
            )

            // THEN
            files.map { file -> file.displayPath } shouldContainExactly listOf("src/Main.kt")
        }

        @Test
        fun `changedFiles - should prefix the repository folder for files outside the project root`() {
            // GIVEN
            val nameStatus = "M\u0000lib/Util.kt\u0000"

            // WHEN
            val files = BuildDiffParser.changedFiles(
                repositoryRoot = repositoryRoot,
                projectRoot = Path.of("/tmp/project/app"),
                nameStatus = nameStatus,
                numstat = "",
                excluded = null
            )

            // THEN
            files.map { file -> file.displayPath } shouldContainExactly listOf("project/lib/Util.kt")
        }
    }
}