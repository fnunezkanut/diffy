package com.github.fnunezkanut.bbcloud.git.view

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class GitUnifiedDiffParserTest {
    private fun header(indexLine: String = "index 1111111111111111111111111111111111111111..2222222222222222222222222222222222222222 100644"): String {
        return "diff --git a/file.txt b/file.txt\n$indexLine\n--- a/file.txt\n+++ b/file.txt\n"
    }

    private fun parse(output: String): GitFileDiff {
        return GitUnifiedDiffParser.parse(output = output).shouldBeInstanceOf<GitViewResult.Success<GitFileDiff>>().value
    }

    @Nested
    inner class Hunks {
        @Test
        fun `one hunk - should keep the header, heading and lines`() {
            // GIVEN
            val output = header() +
                "@@ -1,3 +1,3 @@ fun main()\n" + " one\n" + "-two\n" + "+two changed\n" + " three\n"

            // WHEN
            val diff = parse(output = output)

            // THEN
            assertSoftly {
                diff.oldBlobId shouldBe "1111111111111111111111111111111111111111"
                diff.newBlobId shouldBe "2222222222222222222222222222222222222222"
                diff.oldMode shouldBe "100644"
                diff.hunks shouldHaveSize 1
                val hunk = diff.hunks.single()
                hunk.oldStart shouldBe 1
                hunk.oldCount shouldBe 3
                hunk.newStart shouldBe 1
                hunk.newCount shouldBe 3
                hunk.heading shouldBe "fun main()"
                hunk.lines.map { line -> line.kind } shouldContainExactly listOf(
                    GitDiffLineKind.CONTEXT,
                    GitDiffLineKind.REMOVED,
                    GitDiffLineKind.ADDED,
                    GitDiffLineKind.CONTEXT
                )
                hunk.lines.map { line -> line.text } shouldContainExactly listOf("one", "two", "two changed", "three")
            }
        }

        @Test
        fun `two hunks with a missing count - should default the count to one`() {
            // GIVEN
            val output = header() +
                "@@ -2 +2 @@\n-b\n+B\n" + "@@ -10,2 +10,2 @@\n j\n-k\n+K\n"

            // WHEN
            val diff = parse(output = output)

            // THEN
            assertSoftly {
                diff.hunks shouldHaveSize 2
                diff.hunks[0].oldCount shouldBe 1
                diff.hunks[0].newCount shouldBe 1
                diff.hunks[1].oldStart shouldBe 10
                diff.hunks[1].newCount shouldBe 2
            }
        }

        @Test
        fun `newline markers - should mark the line on both sides`() {
            // GIVEN
            val output = header() +
                "@@ -1,2 +1,3 @@\n a\n-b\n\\ No newline at end of file\n+B\n+c\n\\ No newline at end of file\n"

            // WHEN
            val hunk = parse(output = output).hunks.single()

            // THEN
            assertSoftly {
                hunk.lines[1].noNewlineAtEnd shouldBe true
                hunk.lines[2].noNewlineAtEnd shouldBe false
                hunk.lines[3].noNewlineAtEnd shouldBe true
            }
        }

        @Test
        fun `CRLF lines - should keep the carriage return in raw and drop it in text`() {
            // GIVEN
            val output = header() + "@@ -1 +1 @@\n-old\r\n+new\r\n"

            // WHEN
            val hunk = parse(output = output).hunks.single()

            // THEN
            assertSoftly {
                hunk.lines[0].raw shouldBe "old\r"
                hunk.lines[0].text shouldBe "old"
                hunk.lines[1].raw shouldBe "new\r"
                hunk.lines[1].text shouldBe "new"
            }
        }

        @Test
        fun `suppressBlankEmpty - should read an empty context line`() {
            // GIVEN
            val output = header() + "@@ -1,3 +1,3 @@\n a\n\n-b\n+c\n"

            // WHEN
            val hunk = parse(output = output).hunks.single()

            // THEN
            hunk.lines.map { line -> line.kind } shouldContainExactly listOf(
                GitDiffLineKind.CONTEXT,
                GitDiffLineKind.CONTEXT,
                GitDiffLineKind.REMOVED,
                GitDiffLineKind.ADDED
            )
        }

        @Test
        fun `content that looks like a header - should stay inside the hunk`() {
            // GIVEN
            val output = header() + "@@ -1,2 +1,3 @@\n-a\n+diff --git a/x b/x\n+b\n c\n"

            // WHEN
            val hunk = parse(output = output).hunks.single()

            // THEN
            hunk.lines.map { line -> line.text } shouldContainExactly listOf("a", "diff --git a/x b/x", "b", "c")
        }

        @Test
        fun `non UTF-8 bytes - should round trip through raw`() {
            // GIVEN
            val raw = String(byteArrayOf(0xFF.toByte(), 0xFE.toByte()), Charsets.ISO_8859_1)
            val output = header() + "@@ -0,0 +1 @@\n+$raw\n"

            // WHEN
            val line = parse(output = output).hunks.single().lines.single()

            // THEN
            line.raw.toByteArray(Charsets.ISO_8859_1) shouldContainExactly byteArrayOf(0xFF.toByte(), 0xFE.toByte())
        }

        @Test
        fun `malformed hunk counts - should fail`() {
            // GIVEN
            val output = header() + "@@ -1,2 +1,2 @@\n-only one line\n"

            // WHEN
            val result = GitUnifiedDiffParser.parse(output = output)

            // THEN
            result.shouldBeInstanceOf<GitViewResult.Failure>()
        }

        @Test
        fun `empty output - should be empty`() {
            // WHEN
            val diff = parse(output = "")

            // THEN
            diff shouldBe GitFileDiff.EMPTY
        }
    }

    @Nested
    inner class FileHeaders {
        @Test
        fun `new file - should read the mode and omit the old blob`() {
            // GIVEN
            val output =
                "diff --git a/new.txt b/new.txt\nnew file mode 100644\n" +
                    "index 0000000000000000000000000000000000000000..2222222222222222222222222222222222222222\n" +
                    "--- /dev/null\n+++ b/new.txt\n@@ -0,0 +1 @@\n+new\n"

            // WHEN
            val diff = parse(output = output)

            // THEN
            assertSoftly {
                diff.isNewFile shouldBe true
                diff.oldBlobId shouldBe null
                diff.newBlobId shouldBe "2222222222222222222222222222222222222222"
                diff.newMode shouldBe "100644"
            }
        }

        @Test
        fun `deleted file - should read the old mode`() {
            // GIVEN
            val output =
                "diff --git a/gone.txt b/gone.txt\ndeleted file mode 100644\n" +
                    "index 1111111111111111111111111111111111111111..0000000000000000000000000000000000000000\n" +
                    "--- a/gone.txt\n+++ /dev/null\n@@ -1 +0,0 @@\n-gone\n"

            // WHEN
            val diff = parse(output = output)

            // THEN
            assertSoftly {
                diff.isDeletedFile shouldBe true
                diff.newBlobId shouldBe null
                diff.oldMode shouldBe "100644"
            }
        }

        @Test
        fun `rename with content changes - should read the old path and blob ids`() {
            // GIVEN
            val output =
                "diff --git a/old.txt b/new.txt\nsimilarity index 60%\nrename from old.txt\nrename to new.txt\n" +
                    "index 1111111111111111111111111111111111111111..2222222222222222222222222222222222222222 100644\n" +
                    "--- a/old.txt\n+++ b/new.txt\n@@ -1 +1 @@\n-a\n+b\n"

            // WHEN
            val diff = parse(output = output)

            // THEN
            assertSoftly {
                diff.renamedFrom shouldBe "old.txt"
                diff.oldBlobId shouldBe "1111111111111111111111111111111111111111"
                diff.oldMode shouldBe "100644"
            }
        }

        @Test
        fun `mode only change - should have no hunks`() {
            // GIVEN
            val output = "diff --git a/script.sh b/script.sh\nold mode 100644\nnew mode 100755\n"

            // WHEN
            val diff = parse(output = output)

            // THEN
            assertSoftly {
                diff.oldMode shouldBe "100644"
                diff.newMode shouldBe "100755"
                diff.hunks shouldHaveSize 0
            }
        }

        @Test
        fun `binary file - should be marked binary`() {
            // GIVEN
            val output =
                "diff --git a/img.png b/img.png\n" + "index 1111111111111111111111111111111111111111..2222222222222222222222222222222222222222 100644\n" +
                    "Binary files a/img.png and b/img.png differ\n"

            // WHEN
            val diff = parse(output = output)

            // THEN
            diff.isBinary shouldBe true
        }

        @Test
        fun `two file entries - should fail`() {
            // GIVEN
            val output = header() + "@@ -1 +1 @@\n-a\n+b\n" + header() + "@@ -1 +1 @@\n-c\n+d\n"

            // WHEN
            val result = GitUnifiedDiffParser.parse(output = output)

            // THEN
            result.shouldBeInstanceOf<GitViewResult.Failure>()
        }
    }

    @Nested
    inner class UntrackedFiles {
        @Test
        fun `content - should be one all-added hunk`() {
            // WHEN
            val diff = GitUnifiedDiffParser.untrackedFileDiff(content = "one\ntwo")

            // THEN
            assertSoftly {
                diff.isNewFile shouldBe true
                val hunk = diff.hunks.single()
                hunk.oldCount shouldBe 0
                hunk.newStart shouldBe 1
                hunk.newCount shouldBe 2
                hunk.lines.map { line -> line.text } shouldContainExactly listOf("one", "two")
                hunk.lines[1].noNewlineAtEnd shouldBe true
            }
        }

        @Test
        fun `content ending with a newline - should leave the last line terminated`() {
            // WHEN
            val hunk = GitUnifiedDiffParser.untrackedFileDiff(content = "one\ntwo\n").hunks.single()

            // THEN
            assertSoftly {
                hunk.newCount shouldBe 2
                hunk.lines.last().noNewlineAtEnd shouldBe false
            }
        }

        @Test
        fun `empty content - should be a new file without hunks`() {
            // WHEN
            val diff = GitUnifiedDiffParser.untrackedFileDiff(content = "")

            // THEN
            assertSoftly {
                diff.isNewFile shouldBe true
                diff.hunks shouldHaveSize 0
            }
        }
    }
}