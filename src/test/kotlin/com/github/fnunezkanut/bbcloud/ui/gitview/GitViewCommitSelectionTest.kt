package com.github.fnunezkanut.bbcloud.ui.gitview

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class GitViewCommitSelectionTest {
    private val repository = GitViewRepository(
        root = Path.of("/nonexistent/repo"),
        workspace = "workspace",
        repoSlug = "repo",
        remoteName = "origin"
    )

    @Test
    fun `selectedCommits - should select only the highlighted commit without an anchor`() {
        // GIVEN
        val state = state(highlighted = "c", anchor = null)

        // WHEN
        val selected = selectedCommits(state = state)

        // THEN
        selected.map { commit -> commit.hash } shouldContainExactly listOf("c")
    }

    @Test
    fun `selectedCommits - should select the range from an anchor below the lead`() {
        // GIVEN
        val state = state(highlighted = "d", anchor = "a")

        // WHEN
        val selected = selectedCommits(state = state)

        // THEN
        selected.map { commit -> commit.hash } shouldContainExactly listOf("d", "c", "b", "a")
        isMultiCommitSelection(state = state) shouldBe true
    }

    @Test
    fun `selectedCommits - should select the range from an anchor above the lead`() {
        // GIVEN
        val state = state(highlighted = "a", anchor = "d")

        // WHEN
        val selected = selectedCommits(state = state)

        // THEN
        selected.map { commit -> commit.hash } shouldContainExactly listOf("d", "c", "b", "a")
    }

    @Test
    fun `selectedCommits - should fall back to the lead when the anchor is not loaded`() {
        // GIVEN
        val state = state(highlighted = "c", anchor = "missing")

        // WHEN
        val selected = selectedCommits(state = state)

        // THEN
        selected.map { commit -> commit.hash } shouldContainExactly listOf("c")
    }

    @Test
    fun `selectedCommits - should be empty while the working tree row is selected`() {
        // GIVEN
        val state = state(highlighted = "c", anchor = "a").copy(workingTreeSelected = true)

        // WHEN
        val selected = selectedCommits(state = state)

        // THEN
        selected.shouldBeEmpty()
    }

    @Test
    fun `multiCommitSelectionVisible - should show a summary instead of commit details`() {
        // GIVEN
        val state = state(highlighted = "d", anchor = "c")

        // THEN
        multiCommitSelectionVisible(state = state) shouldBe true
        commitDetailVisible(state = state) shouldBe false
        bottomAreaVisible(state = state) shouldBe true
    }

    private fun state(highlighted: String, anchor: String?): GitViewUiState {
        return GitViewUiState(
            repository = repository,
            commits = listOf(
                testCommit("d", "c"),
                testCommit("c", "b"),
                testCommit("b", "a"),
                testCommit("a")
            ),
            highlightedCommitHash = highlighted,
            commitSelectionAnchorHash = anchor
        )
    }
}