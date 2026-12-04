package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.WorktreeEntry
import com.github.fnunezkanut.bbcloud.git.view.BranchWorktreeState
import com.github.fnunezkanut.bbcloud.git.view.GitRefDecoration
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefKind
import com.github.fnunezkanut.bbcloud.git.view.GraphLayoutState
import com.github.fnunezkanut.bbcloud.git.view.WorktreeLocation
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class GitViewUiStateTest {
    private val repository = BitbucketGitViewRepository(root = Path.of("/nonexistent/repo"), workspace = "acme", repoSlug = "repo", remoteName = "origin")

    private fun ref(kind: GitRefKind, shortName: String): GitRefEntry {
        return GitRefEntry(
            kind = kind,
            fullName = "refs/x/$shortName",
            shortName = shortName,
            remote = if (kind == GitRefKind.REMOTE) shortName.substringBefore('/') else null,
            targetHash = "h",
            isHead = false,
            upstream = null,
            ahead = 0,
            behind = 0,
            upstreamGone = false
        )
    }

    @Nested
    inner class MasterCheckbox {
        @Test
        fun `masterCheckboxState - should be off for no entries or only unstaged entries`() {
            // THEN
            assertSoftly {
                masterCheckboxState(entries = emptyList()) shouldBe MasterCheckboxState.OFF
                masterCheckboxState(entries = listOf(testEntry("a"), testEntry("b", untracked = true))) shouldBe MasterCheckboxState.OFF
            }
        }

        @Test
        fun `masterCheckboxState - should be on when every file is staged and ignore conflicts`() {
            // GIVEN
            val entries = listOf(testEntry("a", index = 'M', workTree = '.'), testEntry("b", conflicted = true))

            // THEN
            masterCheckboxState(entries = entries) shouldBe MasterCheckboxState.ON
        }

        @Test
        fun `masterCheckboxState - should be indeterminate for a mix or a partially staged file`() {
            // THEN
            assertSoftly {
                masterCheckboxState(entries = listOf(testEntry("a", index = 'M', workTree = '.'), testEntry("b"))) shouldBe MasterCheckboxState.INDETERMINATE
                masterCheckboxState(entries = listOf(testEntry("a", index = 'M', workTree = 'M'))) shouldBe MasterCheckboxState.INDETERMINATE
            }
        }
    }

    @Test
    fun `refChipsFor - should order the HEAD branch first and mark branches locked by another worktree`() {
        // GIVEN
        val commit = testCommit("c0").copy(
            decorations = listOf(
                GitRefDecoration.RemoteHead(remote = "origin"),
                GitRefDecoration.RemoteBranch(remote = "origin", name = "main"),
                GitRefDecoration.Tag(name = "1.18.0"),
                GitRefDecoration.LocalBranch(name = "main", isHead = false),
                GitRefDecoration.LocalBranch(name = "1.19.0", isHead = true),
                GitRefDecoration.Stash
            )
        )
        val locked = BranchWorktreeState.LockedByOtherWorktree(
            worktrees = listOf(WorktreeLocation(path = Path.of("/wt"), isMainWorktree = true, pullRequestId = null, isMissing = false, isGitLocked = false))
        )

        // WHEN
        val chips = refChipsFor(commit = commit, branchWorktreeStates = mapOf("main" to locked))

        // THEN
        assertSoftly {
            chips.map { chip -> chip.label } shouldContainExactly listOf("1.19.0", "main", "1.18.0", "origin/main", "origin/HEAD")
            chips[0].isHead shouldBe true
            chips[1].isLockedByOtherWorktree shouldBe true
            chips[0].isLockedByOtherWorktree shouldBe false
        }
    }

    @Nested
    inner class TableRows {
        @Test
        fun `tableRows - should add a linked uncommitted changes row when HEAD is the first commit`() {
            // GIVEN
            val commits = listOf(testCommit("c0", "c1"), testCommit("c1"))
            val state = GitViewUiState(
                repository = repository,
                commits = commits,
                graphRows = GraphLayoutState().append(commits = commits),
                statusEntries = listOf(testEntry("a")),
                branchInfo = testBranchInfo(headHash = "c0")
            )

            // WHEN
            val rows = tableRows(state = state)

            // THEN
            rows shouldHaveSize 3
            val workingTree = rows.first().shouldBeInstanceOf<CommitTableRow.WorkingTree>()
            assertSoftly {
                workingTree.graph.isWorkingTree shouldBe true
                workingTree.graph.edgesBottom.single().dashed shouldBe true
                workingTree.pendingCount shouldBe 1
                rows[1].graph.edgesTop.single().dashed shouldBe true
            }
        }

        @Test
        fun `tableRows - should not link the row when HEAD is not the first commit`() {
            // GIVEN
            val commits = listOf(testCommit("other", "c0"), testCommit("c0"))
            val state = GitViewUiState(
                repository = repository,
                commits = commits,
                graphRows = GraphLayoutState().append(commits = commits),
                statusEntries = listOf(testEntry("a")),
                branchInfo = testBranchInfo(headHash = "c0")
            )

            // WHEN
            val rows = tableRows(state = state)

            // THEN
            assertSoftly {
                rows.first().graph.edgesBottom.shouldBeEmpty()
                rows[1].graph.edgesTop.shouldBeEmpty()
            }
        }

        @Test
        fun `tableRows - should list only commits when nothing is pending`() {
            // GIVEN
            val commits = listOf(testCommit("c0"))
            val state = GitViewUiState(repository = repository, commits = commits, graphRows = GraphLayoutState().append(commits = commits))

            // THEN
            tableRows(state = state).single().shouldBeInstanceOf<CommitTableRow.Commit>()
        }
    }

    @Test
    fun `filteredSidebar - should filter every section by name`() {
        // GIVEN
        val state = GitViewUiState(
            repository = repository,
            refs = listOf(
                ref(GitRefKind.LOCAL, "main"),
                ref(GitRefKind.LOCAL, "feature/main-fix"),
                ref(GitRefKind.LOCAL, "other"),
                ref(GitRefKind.TAG, "1.18.0"),
                ref(GitRefKind.REMOTE, "origin/main")
            ),
            sidebarFilter = "MAIN"
        )

        // WHEN
        val sidebar = filteredSidebar(state = state)

        // THEN
        assertSoftly {
            sidebar.localBranches.map { branch -> branch.shortName } shouldContainExactly listOf("feature/main-fix", "main")
            sidebar.tags.shouldBeEmpty()
            sidebar.remoteTree shouldHaveSize 1
        }
    }

    @Test
    fun `selectedDiffTarget - should describe the selected pending file`() {
        // GIVEN
        val state = GitViewUiState(
            repository = repository,
            statusEntries = listOf(testEntry("new.txt", untracked = true)),
            selectedStatusPath = "new.txt"
        )

        // WHEN
        val target = selectedDiffTarget(state = state)

        // THEN
        assertSoftly {
            target?.path shouldBe "new.txt"
            target?.isUntracked shouldBe true
            target?.isAdded shouldBe true
            selectedDiffTarget(state = state.copy(selectedStatusPath = null)).shouldBeNull()
        }
    }

    @Test
    fun `diffSyncKey - should be null target when no pending file is selected`() {
        // GIVEN
        val state = GitViewUiState(repository = repository, statusEntries = listOf(testEntry("a.txt")), branchInfo = testBranchInfo(headHash = "c1"))

        // WHEN
        val key = diffSyncKey(state = state)

        // THEN
        assertSoftly {
            key.first.shouldBeNull()
            key.second shouldBe "c1"
        }
    }

    @Test
    fun `diffSyncKey - should change when HEAD moves and the selection stays the same`() {
        // GIVEN
        val before = GitViewUiState(
            repository = repository,
            statusEntries = listOf(testEntry("a.txt")),
            selectedStatusPath = "a.txt",
            branchInfo = testBranchInfo(headHash = "c1")
        )
        val after = before.copy(branchInfo = testBranchInfo(headHash = "c2"))

        // THEN
        diffSyncKey(state = after) shouldNotBe diffSyncKey(state = before)
    }

    @Test
    fun `diffSyncKey - should change when the selected pending file changes`() {
        // GIVEN
        val before = GitViewUiState(
            repository = repository,
            statusEntries = listOf(testEntry("a.txt"), testEntry("b.txt")),
            selectedStatusPath = "a.txt",
            branchInfo = testBranchInfo(headHash = "c1")
        )
        val after = before.copy(selectedStatusPath = "b.txt")

        // THEN
        diffSyncKey(state = after) shouldNotBe diffSyncKey(state = before)
    }

    @Test
    fun `currentBranchWorktreeLabel - should report not locked, also checked out, and none`() {
        // GIVEN
        val elsewhere = WorktreeLocation(path = Path.of("/copy"), isMainWorktree = false, pullRequestId = null, isMissing = false, isGitLocked = false)
        val base = GitViewUiState(repository = repository, branchInfo = testBranchInfo(head = "main"))

        // THEN
        assertSoftly {
            currentBranchWorktreeLabel(state = base.copy(branchWorktreeStates = mapOf("main" to BranchWorktreeState.CheckedOutHereOnly))) shouldBe
                CurrentBranchWorktreeLabel.NotLocked
            currentBranchWorktreeLabel(
                state = base.copy(branchWorktreeStates = mapOf("main" to BranchWorktreeState.CheckedOutHereAndElsewhere(others = listOf(elsewhere))))
            ) shouldBe CurrentBranchWorktreeLabel.AlsoCheckedOut(others = listOf(elsewhere))
            currentBranchWorktreeLabel(state = base.copy(branchInfo = testBranchInfo(initial = true))) shouldBe CurrentBranchWorktreeLabel.None
        }
    }

    @Test
    fun `otherWorktrees - should list every worktree except the current one`() {
        // GIVEN
        val state = GitViewUiState(
            repository = repository,
            worktrees = listOf(
                WorktreeEntry(
                    path = Path.of("/nonexistent/repo"),
                    head = "a",
                    branchName = "main",
                    isBare = false,
                    isDetached = false,
                    isLocked = false,
                    lockReason = null,
                    isPrunable = false
                ),
                WorktreeEntry(
                    path = Path.of("/nonexistent/gone"),
                    head = "b",
                    branchName = "old",
                    isBare = false,
                    isDetached = false,
                    isLocked = false,
                    lockReason = null,
                    isPrunable = true
                )
            )
        )

        // WHEN
        val others = otherWorktrees(state = state)

        // THEN
        assertSoftly {
            others.single().path shouldBe Path.of("/nonexistent/gone")
            others.single().isMissing shouldBe true
            hasPrunableWorktrees(state = state) shouldBe true
        }
    }

    @Test
    fun `middleEllipsis - should shorten long names in the middle and keep short names`() {
        // THEN
        assertSoftly {
            middleEllipsis(name = "origin/dependabot/gradle/org.jetbrains.compose.runtime-runtime-1.12.2", maxChars = 40).length shouldBe 40
            middleEllipsis(name = "origin/dependabot/gradle/org.jetbrains.compose.runtime-runtime-1.12.2", maxChars = 40) shouldBe
                "origin/dependabot/g…ntime-runtime-1.12.2"
            middleEllipsis(name = "main", maxChars = 40) shouldBe "main"
        }
    }
}