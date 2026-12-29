package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.view.GitCommitFile
import com.github.fnunezkanut.bbcloud.git.view.GitCommitFileStatus
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class GitViewCommitDetailStateTest {
    private val repository = GitViewRepository(root = Path.of("/nonexistent/repo"), workspace = "acme", repoSlug = "repo", remoteName = "origin")

    private fun state(highlighted: String? = null, workingTree: Boolean = false): GitViewUiState {
        return GitViewUiState(
            repository = repository,
            commits = listOf(testCommit("c0", "c1"), testCommit("c1")),
            highlightedCommitHash = highlighted,
            workingTreeSelected = workingTree
        )
    }

    private fun file(status: GitCommitFileStatus, path: String = "a.kt"): GitCommitFile {
        return GitCommitFile(path = path, originalPath = null, status = status)
    }

    @Test
    fun `commitDetailVisible - should be true only while a commit is selected`() {
        assertSoftly {
            commitDetailVisible(state = state(highlighted = "c1")) shouldBe true
            commitDetailVisible(state = state(highlighted = null)) shouldBe false
            commitDetailVisible(state = state(highlighted = null, workingTree = true)) shouldBe false
            commitDetailVisible(state = state(highlighted = "c1", workingTree = true)) shouldBe false
        }
    }

    @Test
    fun `selectedCommit - should return the highlighted commit row`() {
        assertSoftly {
            selectedCommit(state = state(highlighted = "c1")).shouldNotBeNull().hash shouldBe "c1"
            selectedCommit(state = state(highlighted = "missing")).shouldBeNull()
            selectedCommit(state = state(highlighted = null)).shouldBeNull()
        }
    }

    @Test
    fun `committedFileIconKind - should map every status to an icon kind`() {
        assertSoftly {
            committedFileIconKind(file = file(GitCommitFileStatus.ADDED)) shouldBe PendingFileIconKind.ADDED
            committedFileIconKind(file = file(GitCommitFileStatus.DELETED)) shouldBe PendingFileIconKind.DELETED
            committedFileIconKind(file = file(GitCommitFileStatus.MODIFIED)) shouldBe PendingFileIconKind.MODIFIED
            committedFileIconKind(file = file(GitCommitFileStatus.RENAMED)) shouldBe PendingFileIconKind.RENAMED
            committedFileIconKind(file = file(GitCommitFileStatus.COPIED)) shouldBe PendingFileIconKind.RENAMED
            committedFileIconKind(file = file(GitCommitFileStatus.TYPE_CHANGED)) shouldBe PendingFileIconKind.MODIFIED
        }
    }

    @Test
    fun `diffChain - should keep list order and point at the selected committed file`() {
        // GIVEN
        val files = listOf(file(GitCommitFileStatus.ADDED, "a.kt"), file(GitCommitFileStatus.MODIFIED, "b.kt"), file(GitCommitFileStatus.DELETED, "c.kt"))

        // WHEN
        val chain = diffChain(entries = files, selectedPath = "b.kt", pathOf = { entry -> entry.path }, itemFor = { entry -> entry.path })

        // THEN
        assertSoftly(chain.shouldNotBeNull()) {
            items shouldBe listOf("a.kt", "b.kt", "c.kt")
            selectedIndex shouldBe 1
        }
    }

    @Test
    fun `diffChain - should skip files without an item and return null when the selected file has none`() {
        // GIVEN
        val files = listOf(file(GitCommitFileStatus.ADDED, "a.kt"), file(GitCommitFileStatus.MODIFIED, "b.kt"), file(GitCommitFileStatus.DELETED, "c.kt"))
        val itemFor = { entry: GitCommitFile -> entry.path.takeIf { path -> path != "b.kt" } }

        // WHEN
        val chain = diffChain(entries = files, selectedPath = "c.kt", pathOf = { entry -> entry.path }, itemFor = itemFor)
        val missing = diffChain(entries = files, selectedPath = "b.kt", pathOf = { entry -> entry.path }, itemFor = itemFor)

        // THEN
        assertSoftly {
            chain.shouldNotBeNull().items shouldBe listOf("a.kt", "c.kt")
            chain.shouldNotBeNull().selectedIndex shouldBe 1
            missing.shouldBeNull()
        }
    }

    @Test
    fun `commitFileCounts - should count each status into its bucket`() {
        // GIVEN
        val files = listOf(
            file(GitCommitFileStatus.ADDED),
            file(GitCommitFileStatus.ADDED),
            file(GitCommitFileStatus.DELETED),
            file(GitCommitFileStatus.MODIFIED)
        )

        // WHEN
        val counts = commitFileCounts(files = files)

        // THEN
        assertSoftly {
            counts.added shouldBe 2
            counts.removed shouldBe 1
            counts.edited shouldBe 1
        }
    }

    @Test
    fun `commitFileCounts - should count renamed, copied and type changed files as edited`() {
        // GIVEN
        val files = listOf(
            file(GitCommitFileStatus.RENAMED),
            file(GitCommitFileStatus.COPIED),
            file(GitCommitFileStatus.TYPE_CHANGED)
        )

        // WHEN
        val counts = commitFileCounts(files = files)

        // THEN
        counts shouldBe CommitFileCounts(added = 0, removed = 0, edited = 3)
    }

    @Test
    fun `commitFileCounts - should give zeros for no files`() {
        // GIVEN
        val files = emptyList<GitCommitFile>()

        // WHEN
        val counts = commitFileCounts(files = files)

        // THEN
        counts shouldBe CommitFileCounts(added = 0, removed = 0, edited = 0)
    }
}