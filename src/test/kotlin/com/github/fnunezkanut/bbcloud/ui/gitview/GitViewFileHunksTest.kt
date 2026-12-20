package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.view.GitDiffHunk
import com.github.fnunezkanut.bbcloud.git.view.GitFileDiff
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class GitViewFileHunksTest {
    private val modified = testEntry(path = "file.txt", index = 'M', workTree = '.')
    private val hunk = GitDiffHunk(oldStart = 2, oldCount = 1, newStart = 2, newCount = 2, heading = "", lines = emptyList())

    private fun diff(
        oldMode: String? = "100644",
        newMode: String? = "100644",
        isNewFile: Boolean = false,
        isDeletedFile: Boolean = false,
        isBinary: Boolean = false,
        tooLarge: Boolean = false,
        hunks: List<GitDiffHunk> = listOf(hunk)
    ): GitFileDiff {
        return GitFileDiff(
            oldMode = oldMode,
            newMode = newMode,
            isNewFile = isNewFile,
            isDeletedFile = isDeletedFile,
            isBinary = isBinary,
            tooLarge = tooLarge,
            hunks = hunks
        )
    }

    @Nested
    inner class ActionScope {
        @Test
        fun `regular modified file - should offer hunks`() {
            // WHEN / THEN
            hunkActionScope(entry = modified, diff = diff(), hasFilter = false) shouldBe HunkActionScope.HUNK
        }

        @Test
        fun `untracked file - should offer the file`() {
            // GIVEN
            val entry = testEntry(path = "new.txt", untracked = true)

            // WHEN / THEN
            hunkActionScope(entry = entry, diff = diff(isNewFile = true), hasFilter = false) shouldBe HunkActionScope.FILE
        }

        @Test
        fun `intent to add file - should offer the file`() {
            // GIVEN
            val entry = testEntry(path = "new.txt", index = '.', workTree = 'A')

            // WHEN / THEN
            hunkActionScope(entry = entry, diff = diff(), hasFilter = false) shouldBe HunkActionScope.FILE
        }

        @Test
        fun `index added file - should offer the file`() {
            // GIVEN
            val entry = testEntry(path = "new.txt", index = 'A', workTree = '.')

            // WHEN / THEN
            hunkActionScope(entry = entry, diff = diff(isNewFile = true), hasFilter = false) shouldBe HunkActionScope.FILE
        }

        @Test
        fun `deleted file - should offer the file`() {
            // GIVEN
            val entry = testEntry(path = "gone.txt", index = '.', workTree = 'D')

            // WHEN / THEN
            hunkActionScope(entry = entry, diff = diff(isDeletedFile = true), hasFilter = false) shouldBe HunkActionScope.FILE
        }

        @Test
        fun `symlink - should offer the file`() {
            // WHEN / THEN
            hunkActionScope(entry = modified, diff = diff(oldMode = "120000", newMode = "120000"), hasFilter = false) shouldBe
                HunkActionScope.FILE
        }

        @Test
        fun `filtered file - should offer the file`() {
            // WHEN / THEN
            hunkActionScope(entry = modified, diff = diff(), hasFilter = true) shouldBe HunkActionScope.FILE
        }

        @Test
        fun `mode only change - should offer the file`() {
            // WHEN / THEN
            hunkActionScope(entry = modified, diff = diff(oldMode = "100644", newMode = "100755", hunks = emptyList()), hasFilter = false) shouldBe
                HunkActionScope.FILE
        }

        @Test
        fun `binary file - should offer the file`() {
            // WHEN / THEN
            hunkActionScope(entry = modified, diff = diff(isBinary = true, hunks = emptyList()), hasFilter = false) shouldBe
                HunkActionScope.FILE
        }

        @Test
        fun `conflicted file - should offer nothing`() {
            // GIVEN
            val entry = testEntry(path = "conflict.txt", conflicted = true)

            // WHEN / THEN
            hunkActionScope(entry = entry, diff = diff(), hasFilter = false) shouldBe HunkActionScope.NONE
        }

        @Test
        fun `submodule - should offer nothing`() {
            // GIVEN
            val entry = modified.copy(isSubmodule = true)

            // WHEN / THEN
            hunkActionScope(entry = entry, diff = diff(), hasFilter = false) shouldBe HunkActionScope.NONE
        }
    }

    @Nested
    inner class Visibility {
        private val loaded = FileHunksState.Loaded(
            path = "file.txt",
            unstaged = GitFileDiff(hunks = listOf(hunk)),
            staged = null,
            hasFilter = false
        )
        private val state = GitViewUiState(
            repository = GitViewRepository(root = java.nio.file.Path.of("/repo")),
            statusEntries = listOf(modified),
            workingTreeSelected = true,
            fileHunks = loaded
        )

        @Test
        fun `changes view with files - should show the panel`() {
            // WHEN / THEN
            hunkPanelVisible(state = state) shouldBe true
        }

        @Test
        fun `clean working tree - should hide the panel`() {
            // WHEN / THEN
            hunkPanelVisible(state = state.copy(statusEntries = emptyList())) shouldBe false
        }

        @Test
        fun `commit selected - should hide the panel`() {
            // WHEN / THEN
            hunkPanelVisible(state = state.copy(workingTreeSelected = false)) shouldBe false
        }

        @Test
        fun `loaded and idle - should enable actions`() {
            // WHEN / THEN
            hunkActionsEnabled(state = state) shouldBe true
        }

        @Test
        fun `reloading - should disable actions`() {
            // WHEN / THEN
            hunkActionsEnabled(state = state.copy(fileHunks = loaded.copy(reloading = true))) shouldBe false
        }

        @Test
        fun `staging in progress - should disable actions`() {
            // WHEN / THEN
            hunkActionsEnabled(state = state.copy(stagingInProgress = true)) shouldBe false
        }

        @Test
        fun `no hunks loaded - should disable actions`() {
            // WHEN / THEN
            hunkActionsEnabled(state = state.copy(fileHunks = FileHunksState.None)) shouldBe false
        }
    }

    @Nested
    inner class TitleRange {
        @Test
        fun `new side range - should start at newStart`() {
            // WHEN / THEN
            hunkTitleRange(hunk = hunk) shouldBe 2..3
        }

        @Test
        fun `pure deletion - should use the old side`() {
            // GIVEN
            val deletion = GitDiffHunk(oldStart = 4, oldCount = 2, newStart = 3, newCount = 0, heading = "", lines = emptyList())

            // WHEN / THEN
            hunkTitleRange(hunk = deletion) shouldBe 4..5
        }
    }
}