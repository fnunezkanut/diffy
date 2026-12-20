package com.github.fnunezkanut.bbcloud.ui.main

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class PullRequestChangesTreeTest {
    @Test
    fun `selectedFileRow - should return the row for a single selected file id`() {
        // GIVEN
        val row = rowFor("src/main/App.kt")
        val rowsById = mapOf(fileId(row.relativePath) to row)

        // WHEN
        val resolved = selectedFileRow(selectedKeys = setOf(fileId(row.relativePath)), rowsById = rowsById)

        // THEN
        resolved shouldBe row
    }

    @Test
    fun `selectedFileRow - should return null for a directory id`() {
        // GIVEN
        val row = rowFor("src/main/App.kt")
        val rowsById = mapOf(fileId(row.relativePath) to row)

        // WHEN
        val resolved = selectedFileRow(selectedKeys = setOf(directoryId("src/main")), rowsById = rowsById)

        // THEN
        resolved.shouldBeNull()
    }

    @Test
    fun `selectedFileRow - should return null for zero or multiple selected keys`() {
        // GIVEN
        val row = rowFor("src/main/App.kt")
        val rowsById = mapOf(fileId(row.relativePath) to row)

        // WHEN
        val none = selectedFileRow(selectedKeys = emptySet(), rowsById = rowsById)
        val several = selectedFileRow(
            selectedKeys = setOf(fileId(row.relativePath), directoryId("src/main")),
            rowsById = rowsById
        )

        // THEN
        none.shouldBeNull()
        several.shouldBeNull()
    }

    @Test
    fun `fileRowsByDirectory - should list a file under every folder above it`() {
        // GIVEN
        val row = rowFor("src/main/App.kt")

        // WHEN
        val rowsByDirectory = fileRowsByDirectory(rows = listOf(row))

        // THEN
        assertSoftly {
            rowsByDirectory["src"] shouldBe listOf(row)
            rowsByDirectory["src/main"] shouldBe listOf(row)
            rowsByDirectory.containsKey("src/main/App.kt") shouldBe false
        }
    }

    @Test
    fun `directoryFullyViewed - should be true when every file below the folder is viewed`() {
        // GIVEN
        val rows = listOf(rowFor("src/a/One.kt"), rowFor("src/b/Two.kt"))
        val rowsByDirectory = fileRowsByDirectory(rows = rows)

        // WHEN
        val fullyViewed = directoryFullyViewed(
            descendantRows = rowsByDirectory.getValue("src"),
            isViewed = { true }
        )

        // THEN
        fullyViewed shouldBe true
    }

    @Test
    fun `directoryFullyViewed - should be false when one nested file is not viewed`() {
        // GIVEN
        val rows = listOf(rowFor("src/a/One.kt"), rowFor("src/b/Two.kt"))
        val rowsByDirectory = fileRowsByDirectory(rows = rows)
        val viewedPaths = setOf("src/a/One.kt")

        // WHEN
        val fullyViewed = directoryFullyViewed(
            descendantRows = rowsByDirectory.getValue("src"),
            isViewed = { row -> row.relativePath in viewedPaths }
        )

        // THEN
        fullyViewed shouldBe false
    }

    @Test
    fun `directoryFullyViewed - should be false for a folder with no file below it`() {
        // GIVEN
        val descendantRows = emptyList<PullRequestFileChangeRow>()

        // WHEN
        val fullyViewed = directoryFullyViewed(descendantRows = descendantRows, isViewed = { true })

        // THEN
        fullyViewed shouldBe false
    }

    @Test
    fun `directoryFullyViewed - should not count a sibling folder with a similar name`() {
        // GIVEN
        val rows = listOf(rowFor("src/a/One.kt"), rowFor("src/ab/Two.kt"))
        val rowsByDirectory = fileRowsByDirectory(rows = rows)
        val viewedPaths = setOf("src/a/One.kt")

        // WHEN
        val fullyViewed = directoryFullyViewed(
            descendantRows = rowsByDirectory.getValue("src/a"),
            isViewed = { row -> row.relativePath in viewedPaths }
        )

        // THEN
        fullyViewed shouldBe true
    }

    private fun rowFor(relativePath: String): PullRequestFileChangeRow {
        return PullRequestFileChangeRow(
            changeId = 0,
            relativePath = relativePath,
            fileName = relativePath.substringAfterLast('/'),
            commentCount = 0,
            statusColorArgb = null
        )
    }

    @Nested
    inner class RowsInTreeOrder {
        @Test
        fun `rowsInTreeOrder - should be empty for no rows`() {
            // WHEN
            val ordered = rowsInTreeOrder(rows = emptyList())

            // THEN
            ordered shouldBe emptyList()
        }

        @Test
        fun `rowsInTreeOrder - should sort the root files by name`() {
            // GIVEN
            val rows = listOf(rowFor("b.kt").copy(changeId = 0), rowFor("a.kt").copy(changeId = 1))

            // WHEN
            val ordered = rowsInTreeOrder(rows = rows)

            // THEN
            ordered.map { row -> row.relativePath } shouldContainExactly listOf("a.kt", "b.kt")
        }

        @Test
        fun `rowsInTreeOrder - should put directory files before root files`() {
            // GIVEN
            val rows = listOf(rowFor("ARCHITECTURE.md"), rowFor("src/x/Y.kt"))

            // WHEN
            val ordered = rowsInTreeOrder(rows = rows)

            // THEN
            ordered.map { row -> row.relativePath } shouldContainExactly listOf("src/x/Y.kt", "ARCHITECTURE.md")
        }

        @Test
        fun `rowsInTreeOrder - should walk sub-directories before the files of the same level`() {
            // GIVEN
            val rows = listOf(
                rowFor("b/1.kt"),
                rowFor("a/3.kt"),
                rowFor("a/z/2.kt")
            )

            // WHEN
            val ordered = rowsInTreeOrder(rows = rows)

            // THEN
            ordered.map { row -> row.relativePath } shouldContainExactly listOf("a/z/2.kt", "a/3.kt", "b/1.kt")
        }

        @Test
        fun `rowsInTreeOrder - should keep the change id of each row`() {
            // GIVEN
            val rows = listOf(
                rowFor("b.kt").copy(changeId = 7),
                rowFor("a.kt").copy(changeId = 3)
            )

            // WHEN
            val ordered = rowsInTreeOrder(rows = rows)

            // THEN
            ordered.map { row -> row.changeId } shouldContainExactly listOf(3, 7)
        }

        @Test
        fun `rowsInTreeOrder - should append a row with an empty path and keep every row`() {
            // GIVEN
            val rootRow = rowFor("src/App.kt")
            val emptyPathRow = rowFor("").copy(changeId = 5)

            // WHEN
            val ordered = rowsInTreeOrder(rows = listOf(rootRow, emptyPathRow))

            // THEN
            assertSoftly {
                ordered shouldHaveSize 2
                ordered.last() shouldBe emptyPathRow
                ordered.first() shouldBe rootRow
            }
        }
    }
}