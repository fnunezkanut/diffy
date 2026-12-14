package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.git.view.GitStatusEntry
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotStartWith
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class GitViewStashCreateTest {
    private val repository = GitViewRepository(root = Path.of("/nonexistent/repo"))

    private fun state(entries: List<GitStatusEntry>, workingTreeSelected: Boolean): GitViewUiState {
        return GitViewUiState(
            repository = repository,
            statusEntries = entries,
            workingTreeSelected = workingTreeSelected
        )
    }

    @Test
    fun `stashAvailable - should require the Uncommitted changes row`() {
        // GIVEN
        val staged = listOf(testEntry("a", index = 'M', workTree = '.'))

        // WHEN
        val selected = stashAvailable(state = state(entries = staged, workingTreeSelected = true))
        val notSelected = stashAvailable(state = state(entries = staged, workingTreeSelected = false))

        // THEN
        assertSoftly {
            selected shouldBe true
            notSelected shouldBe false
        }
    }

    @Test
    fun `stashAvailable - should require at least one staged file`() {
        // GIVEN
        val unstaged = listOf(testEntry("a"), testEntry("b", untracked = true))
        val partiallyStaged = listOf(testEntry("a", index = 'M', workTree = 'M'))

        // WHEN
        val none = stashAvailable(state = state(entries = unstaged, workingTreeSelected = true))
        val partial = stashAvailable(state = state(entries = partiallyStaged, workingTreeSelected = true))
        val empty = stashAvailable(state = state(entries = emptyList(), workingTreeSelected = true))

        // THEN
        assertSoftly {
            none shouldBe false
            partial shouldBe true
            empty shouldBe false
        }
    }

    @Test
    fun `stashAvailable - should be false when only conflicted files are staged`() {
        // GIVEN
        val conflicted = listOf(testEntry("a", index = 'M', workTree = '.', conflicted = true))

        // WHEN
        val available = stashAvailable(state = state(entries = conflicted, workingTreeSelected = true))

        // THEN
        available shouldBe false
    }

    @Test
    fun `stash dialog - should have its bundle strings`() {
        // GIVEN
        val keys = listOf(
            "gitView.files.stashSelected",
            "gitView.files.stashSelected.disabled",
            "gitView.stash.dialog.title",
            "gitView.stash.dialog.description.one",
            "gitView.stash.dialog.description.many",
            "gitView.stash.dialog.message",
            "gitView.stash.dialog.message.placeholder",
            "gitView.stash.dialog.stash",
            "gitView.stash.create.done",
            "gitView.stash.create.doneNoBranch",
            "gitView.stash.create.selectionChanged"
        )

        // WHEN
        val texts = keys.map { key -> DiffyBundle.message(key) }

        // THEN
        texts.forEach { text -> text.shouldNotBeNull().shouldNotStartWith("!") }
    }

    @Test
    fun `stashDialogDescription - should use the singular and plural texts`() {
        // WHEN
        val one = stashDialogDescription(fileCount = 1)
        val many = stashDialogDescription(fileCount = 3)

        // THEN
        assertSoftly {
            one shouldBe DiffyBundle.message("gitView.stash.dialog.description.one")
            many shouldContain "3"
        }
    }
}