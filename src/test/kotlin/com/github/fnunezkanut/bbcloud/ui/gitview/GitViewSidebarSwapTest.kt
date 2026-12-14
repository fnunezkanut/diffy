package com.github.fnunezkanut.bbcloud.ui.gitview

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class GitViewSidebarSwapTest {
    @Nested
    inner class IdsToRemember {
        @Test
        fun `idsToRemember - should remember a visible non-split Project window`() {
            // GIVEN
            val windows = listOf(window(id = "Project"))

            // WHEN
            val result = GitViewSidebarSwap.idsToRemember(
                sidebarId = SIDEBAR_ID,
                sidebarAnchor = "left",
                sidebarSplit = false,
                windows = windows
            )

            // THEN
            result shouldContainExactly listOf("Project")
        }

        @Test
        fun `idsToRemember - should keep Project and skip a visible window in the other split`() {
            // GIVEN
            val windows = listOf(
                window(id = "Project"),
                window(id = "Commit", split = true)
            )

            // WHEN
            val result = GitViewSidebarSwap.idsToRemember(
                sidebarId = SIDEBAR_ID,
                sidebarAnchor = "left",
                sidebarSplit = false,
                windows = windows
            )

            // THEN
            result shouldContainExactly listOf("Project")
        }

        @Test
        fun `idsToRemember - should skip floating and windowed tool windows`() {
            // GIVEN
            val windows = listOf(
                window(id = "Project", docked = false),
                window(id = "Commit", docked = false)
            )

            // WHEN
            val result = GitViewSidebarSwap.idsToRemember(
                sidebarId = SIDEBAR_ID,
                sidebarAnchor = "left",
                sidebarSplit = false,
                windows = windows
            )

            // THEN
            result.shouldBeEmpty()
        }

        @Test
        fun `idsToRemember - should skip hidden windows and windows on other anchors`() {
            // GIVEN
            val windows = listOf(
                window(id = "Project", visible = false),
                window(id = "Structure", anchor = "right"),
                window(id = "Terminal", anchor = "bottom")
            )

            // WHEN
            val result = GitViewSidebarSwap.idsToRemember(
                sidebarId = SIDEBAR_ID,
                sidebarAnchor = "left",
                sidebarSplit = false,
                windows = windows
            )

            // THEN
            result.shouldBeEmpty()
        }

        @Test
        fun `idsToRemember - should never remember the sidebar tool window itself`() {
            // GIVEN
            val windows = listOf(window(id = SIDEBAR_ID))

            // WHEN
            val result = GitViewSidebarSwap.idsToRemember(
                sidebarId = SIDEBAR_ID,
                sidebarAnchor = "left",
                sidebarSplit = false,
                windows = windows
            )

            // THEN
            result.shouldBeEmpty()
        }

        @Test
        fun `idsToRemember - should use the sidebar anchor when it moved to the right`() {
            // GIVEN
            val windows = listOf(
                window(id = "Project"),
                window(id = "Structure", anchor = "right")
            )

            // WHEN
            val result = GitViewSidebarSwap.idsToRemember(
                sidebarId = SIDEBAR_ID,
                sidebarAnchor = "right",
                sidebarSplit = false,
                windows = windows
            )

            // THEN
            result shouldContainExactly listOf("Structure")
        }

        @Test
        fun `idsToRemember - should return empty when nothing is visible on the side`() {
            // GIVEN
            val windows = listOf(
                window(id = "Project", visible = false),
                window(id = "Commit", visible = false)
            )

            // WHEN
            val result = GitViewSidebarSwap.idsToRemember(
                sidebarId = SIDEBAR_ID,
                sidebarAnchor = "left",
                sidebarSplit = false,
                windows = windows
            )

            // THEN
            result.shouldBeEmpty()
        }
    }

    @Nested
    inner class IdsToRestore {
        @Test
        fun `idsToRestore - should restore a remembered window that is hidden`() {
            // GIVEN
            val remembered = listOf("Project")
            val windows = listOf(window(id = "Project", visible = false))

            // WHEN
            val result = GitViewSidebarSwap.idsToRestore(remembered = remembered, windows = windows)

            // THEN
            result shouldContainExactly listOf("Project")
        }

        @Test
        fun `idsToRestore - should skip a remembered window that is already visible`() {
            // GIVEN
            val remembered = listOf("Project")
            val windows = listOf(window(id = "Project", visible = true))

            // WHEN
            val result = GitViewSidebarSwap.idsToRestore(remembered = remembered, windows = windows)

            // THEN
            result.shouldBeEmpty()
        }

        @Test
        fun `idsToRestore - should skip a remembered window that no longer exists`() {
            // GIVEN
            val remembered = listOf("Project")
            val windows = listOf(window(id = "Commit", visible = false))

            // WHEN
            val result = GitViewSidebarSwap.idsToRestore(remembered = remembered, windows = windows)

            // THEN
            result.shouldBeEmpty()
        }
    }

    @Nested
    inner class EncodeDecode {
        @Test
        fun `encode and decode - should round trip the ids`() {
            // GIVEN
            val ids = listOf("Project", "Commit")

            // WHEN
            val encoded = GitViewSidebarSwap.encode(ids = ids)
            val decoded = GitViewSidebarSwap.decode(value = encoded)

            // THEN
            encoded shouldBe "Project\nCommit"
            decoded shouldContainExactly ids
        }

        @Test
        fun `decode - should return empty for null`() {
            // GIVEN
            val value: String? = null

            // WHEN
            val result = GitViewSidebarSwap.decode(value = value)

            // THEN
            result.shouldBeEmpty()
        }

        @Test
        fun `decode - should return empty for an empty value`() {
            // GIVEN
            val value = ""

            // WHEN
            val result = GitViewSidebarSwap.decode(value = value)

            // THEN
            result.shouldBeEmpty()
        }

        @Test
        fun `decode - should drop blank lines`() {
            // GIVEN
            val value = "\nProject\n\nCommit\n"

            // WHEN
            val result = GitViewSidebarSwap.decode(value = value)

            // THEN
            result shouldContainExactly listOf("Project", "Commit")
        }
    }

    private fun window(id: String, anchor: String = "left", split: Boolean = false, visible: Boolean = true, docked: Boolean = true): ToolWindowSnapshot {
        return ToolWindowSnapshot(
            id = id,
            anchor = anchor,
            split = split,
            visible = visible,
            docked = docked
        )
    }

    companion object {
        private const val SIDEBAR_ID = "Diffy - Visual Git"
    }
}