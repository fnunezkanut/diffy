package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.WorktreeEntry
import com.github.fnunezkanut.bbcloud.git.view.BranchWorktreeState
import com.github.fnunezkanut.bbcloud.git.view.GitStageState
import com.github.fnunezkanut.bbcloud.git.view.GitStatusSnapshot
import com.github.fnunezkanut.bbcloud.git.view.GitViewResult
import com.github.fnunezkanut.bbcloud.git.view.HistoryOrder
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class GitViewViewModelTest {
    private val repository = BitbucketGitViewRepository(root = Path.of("/nonexistent/repo"), workspace = "acme", repoSlug = "repo", remoteName = "origin")

    private fun viewModel(dataSource: FakeGitViewDataSource, pageSize: Int = 3, debounceDelay: suspend (kotlin.time.Duration) -> Unit = {}): GitViewViewModel {
        return GitViewViewModel(
            repository = repository,
            dataSource = dataSource,
            coroutineScope = CoroutineScope(Dispatchers.Unconfined),
            runOnEdt = { block -> block() },
            operationState = { GitOperationState.NONE },
            jumpTargetNotLoadedMessage = { "not loaded" },
            pageSize = pageSize,
            debounceDelay = debounceDelay
        )
    }

    private fun worktree(path: String, branch: String): WorktreeEntry {
        return WorktreeEntry(
            path = Path.of(path),
            head = "c0",
            branchName = branch,
            isBare = false,
            isDetached = false,
            isLocked = false,
            lockReason = null,
            isPrunable = false
        )
    }

    private fun chain(count: Int): List<com.github.fnunezkanut.bbcloud.git.view.GitLogCommit> {
        return (0 until count).map { index ->
            if (index == count - 1) testCommit("c$index") else testCommit("c$index", "c${index + 1}")
        }
    }

    @Test
    fun `refresh - should load commits, graph, status and worktree states`() {
        // GIVEN
        val dataSource = FakeGitViewDataSource(
            allCommits = chain(count = 5),
            statusEntries = listOf(testEntry(path = "a.txt"), testEntry(path = "b.txt", index = 'M', workTree = '.')),
            worktrees = listOf(
                worktree(path = "/nonexistent/repo", branch = "main"),
                worktree(path = "/nonexistent/wt", branch = "feature")
            )
        )
        val model = viewModel(dataSource = dataSource)

        // WHEN
        model.refresh()

        // THEN
        assertSoftly(model.state.value) {
            loading shouldBe false
            commits.map { commit -> commit.hash } shouldContainExactly listOf("c0", "c1", "c2")
            graphRows shouldHaveSize 3
            canLoadMore shouldBe true
            selectedStatusPath shouldBe "a.txt"
            branchWorktreeStates["main"] shouldBe BranchWorktreeState.CheckedOutHereOnly
            branchWorktreeStates["feature"].shouldBeInstanceOf<BranchWorktreeState.LockedByOtherWorktree>()
            errorMessage.shouldBeNull()
        }
    }

    @Test
    fun `refresh - should keep the selected file and the commit list instance when nothing changed`() {
        // GIVEN
        val dataSource = FakeGitViewDataSource(allCommits = chain(count = 2), statusEntries = listOf(testEntry("a"), testEntry("b")))
        val model = viewModel(dataSource = dataSource)
        model.refresh()
        model.selectStatusFile(path = "b")
        val commitsBefore = model.state.value.commits

        // WHEN
        model.refresh()

        // THEN
        assertSoftly {
            model.state.value.selectedStatusPath shouldBe "b"
            (model.state.value.commits === commitsBefore) shouldBe true
        }
    }

    @Test
    fun `refresh - should drop a result that a newer refresh replaced`() {
        // GIVEN: the edt hand-off is deferred so the first result arrives after the second refresh started
        val dataSource = FakeGitViewDataSource(allCommits = chain(count = 2))
        val pending = mutableListOf<() -> Unit>()
        val model = GitViewViewModel(
            repository = repository,
            dataSource = dataSource,
            coroutineScope = CoroutineScope(Dispatchers.Unconfined),
            runOnEdt = { block -> pending += block },
            operationState = { GitOperationState.NONE },
            jumpTargetNotLoadedMessage = { "not loaded" },
            pageSize = 3
        )
        model.refresh()
        dataSource.allCommits = chain(count = 1)
        model.refresh()

        // WHEN: the newer result is applied first, then the stale one
        pending[1]()
        pending[0]()

        // THEN
        model.state.value.commits.map { commit -> commit.hash } shouldContainExactly listOf("c0")
    }

    @Test
    fun `refresh - should not report an error for a repository without commits`() {
        // GIVEN
        val dataSource = FakeGitViewDataSource(branchInfo = testBranchInfo(headHash = null, initial = true))
        val model = viewModel(dataSource = dataSource)

        // WHEN
        model.refresh()

        // THEN
        assertSoftly(model.state.value) {
            errorMessage.shouldBeNull()
            commits.shouldBeEmpty()
        }
    }

    @Test
    fun `refresh - should keep the previous status and show the message when status fails`() {
        // GIVEN
        val dataSource = FakeGitViewDataSource(statusEntries = listOf(testEntry("a")))
        val model = viewModel(dataSource = dataSource)
        model.refresh()
        dataSource.statusResult = GitViewResult.Failure(message = "fatal: index locked")

        // WHEN
        model.refresh()

        // THEN
        assertSoftly(model.state.value) {
            errorMessage shouldBe "fatal: index locked"
            statusEntries.map { entry -> entry.path } shouldContainExactly listOf("a")
        }
    }

    @Test
    fun `loadMore - should append the next page and extend the graph`() {
        // GIVEN
        val dataSource = FakeGitViewDataSource(allCommits = chain(count = 5))
        val model = viewModel(dataSource = dataSource)
        model.refresh()

        // WHEN
        model.loadMore()

        // THEN
        assertSoftly(model.state.value) {
            commits.map { commit -> commit.hash } shouldContainExactly listOf("c0", "c1", "c2", "c3", "c4")
            graphRows shouldHaveSize 5
            graphRows.map { row -> row.nodeLane }.toSet() shouldBe setOf(0)
            canLoadMore shouldBe false
        }
    }

    @Test
    fun `jumpToCommit - should load pages until the commit is found`() {
        // GIVEN
        val dataSource = FakeGitViewDataSource(allCommits = chain(count = 10))
        val model = viewModel(dataSource = dataSource)
        model.refresh()

        // WHEN
        model.jumpToCommit(hash = "c7")

        // THEN
        assertSoftly(model.state.value) {
            highlightedCommitHash shouldBe "c7"
            commits shouldHaveSize 9
            infoMessage.shouldBeNull()
        }
    }

    @Test
    fun `jumpToCommit - should show a message when the commit is not in the history`() {
        // GIVEN
        val dataSource = FakeGitViewDataSource(allCommits = chain(count = 4))
        val model = viewModel(dataSource = dataSource)
        model.refresh()

        // WHEN
        model.jumpToCommit(hash = "unknown")

        // THEN
        assertSoftly(model.state.value) {
            infoMessage shouldBe "not loaded"
            highlightedCommitHash.shouldBeNull()
        }
    }

    @Nested
    inner class Staging {
        @Test
        fun `toggleStaged - should stage an unstaged file and reload the status`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(statusEntries = listOf(testEntry("a")))
            val model = viewModel(dataSource = dataSource)
            model.refresh()
            val loadsBefore = dataSource.statusLoads

            // WHEN
            model.toggleStaged(path = "a")

            // THEN
            assertSoftly {
                dataSource.stageCalls shouldContainExactly listOf(listOf("a"))
                dataSource.statusLoads shouldBe loadsBefore + 1
                model.state.value.stagingInProgress shouldBe false
            }
        }

        @Test
        fun `toggleStaged - should unstage a staged file with the initial repository flag`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(
                statusEntries = listOf(testEntry("a", index = 'A', workTree = '.')),
                branchInfo = testBranchInfo(headHash = null, initial = true)
            )
            val model = viewModel(dataSource = dataSource)
            model.refresh()

            // WHEN
            model.toggleStaged(path = "a")

            // THEN
            dataSource.unstageCalls shouldContainExactly listOf(listOf("a") to true)
        }

        @Test
        fun `toggleStaged - should restore the entries and show the error when git fails`() {
            // GIVEN: the reload after the failure must not hide the rollback, so status keeps the original entry
            val original = testEntry("a")
            val dataSource = FakeGitViewDataSource(statusEntries = listOf(original))
            dataSource.stageResult = GitViewResult.Failure(message = "fatal: boom")
            val model = viewModel(dataSource = dataSource)
            model.refresh()
            dataSource.statusResult = GitViewResult.Failure(message = "fatal: boom")

            // WHEN
            model.toggleStaged(path = "a")

            // THEN
            assertSoftly(model.state.value) {
                statusEntries shouldContainExactly listOf(original)
                errorMessage shouldBe "fatal: boom"
            }
        }

        @Test
        fun `toggleStaged - should ignore conflicted files`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(statusEntries = listOf(testEntry("a", conflicted = true)))
            val model = viewModel(dataSource = dataSource)
            model.refresh()

            // WHEN
            model.toggleStaged(path = "a")

            // THEN
            dataSource.stageCalls.shouldBeEmpty()
        }

        @Test
        fun `toggleAllStaged - should stage every file that is not fully staged`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(
                statusEntries = listOf(
                    testEntry("a"),
                    testEntry("b", index = 'M', workTree = '.'),
                    testEntry("c", untracked = true),
                    testEntry("d", conflicted = true)
                )
            )
            val model = viewModel(dataSource = dataSource)
            model.refresh()

            // WHEN
            model.toggleAllStaged()

            // THEN
            dataSource.stageCalls shouldContainExactly listOf(listOf("a", "c"))
        }

        @Test
        fun `toggleAllStaged - should unstage everything when all files are staged`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(
                statusEntries = listOf(testEntry("a", index = 'M', workTree = '.'), testEntry("b", index = 'A', workTree = '.'))
            )
            val model = viewModel(dataSource = dataSource)
            model.refresh()

            // WHEN
            model.toggleAllStaged()

            // THEN
            dataSource.unstageCalls shouldContainExactly listOf(listOf("a", "b") to false)
        }

        @Test
        fun `toggleStaged - should show the file as staged at once`() {
            // GIVEN: the write never finishes, so only the optimistic state is visible
            val dataSource = FakeGitViewDataSource(statusEntries = listOf(testEntry("a")))
            val pending = mutableListOf<() -> Unit>()
            var deferEdt = false
            val model = GitViewViewModel(
                repository = repository,
                dataSource = dataSource,
                coroutineScope = CoroutineScope(Dispatchers.Unconfined),
                runOnEdt = { block -> if (deferEdt) pending += block else block() },
                operationState = { GitOperationState.NONE },
                jumpTargetNotLoadedMessage = { "not loaded" }
            )
            model.refresh()
            deferEdt = true

            // WHEN
            model.toggleStaged(path = "a")

            // THEN
            assertSoftly(model.state.value) {
                statusEntries.single().stageState shouldBe GitStageState.STAGED
                stagingInProgress shouldBe true
            }
        }
    }

    @Nested
    inner class RefreshRequests {
        @Test
        fun `requestRefresh - should collapse several requests into one load`() {
            // GIVEN
            val gate = CompletableDeferred<Unit>()
            val dataSource = FakeGitViewDataSource()
            val model = viewModel(dataSource = dataSource, debounceDelay = { gate.await() })

            // WHEN
            repeat(5) { index -> model.requestRefresh(reason = "event $index") }
            gate.complete(Unit)

            // THEN
            dataSource.statusLoads shouldBe 1
        }

        @Test
        fun `requestRefresh - should only mark the state stale while the tab is hidden`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val model = viewModel(dataSource = dataSource)
            model.setTabSelected(selected = false)

            // WHEN
            model.requestRefresh(reason = "repository changed")

            // THEN
            assertSoftly {
                dataSource.statusLoads shouldBe 0
                model.state.value.isStale shouldBe true
            }
        }

        @Test
        fun `setTabSelected - should refresh a stale view when the tab is selected again`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val model = viewModel(dataSource = dataSource)
            model.setTabSelected(selected = false)
            model.requestRefresh(reason = "repository changed")

            // WHEN
            model.setTabSelected(selected = true)

            // THEN
            assertSoftly {
                dataSource.statusLoads shouldBe 1
                model.state.value.isStale shouldBe false
            }
        }
    }

    @Nested
    inner class Prune {
        @Test
        fun `pruneMissingWorktrees - should prune once and refresh after success`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val model = viewModel(dataSource = dataSource)

            // WHEN
            model.pruneMissingWorktrees()

            // THEN
            assertSoftly {
                dataSource.pruneCalls shouldBe 1
                dataSource.statusLoads shouldBe 1
                model.state.value.pruneInProgress shouldBe false
            }
        }

        @Test
        fun `pruneMissingWorktrees - should ignore a second click while a prune runs`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val pending = mutableListOf<() -> Unit>()
            val model = GitViewViewModel(
                repository = repository,
                dataSource = dataSource,
                coroutineScope = CoroutineScope(Dispatchers.Unconfined),
                runOnEdt = { block -> pending += block },
                operationState = { GitOperationState.NONE },
                jumpTargetNotLoadedMessage = { "not loaded" }
            )

            // WHEN
            model.pruneMissingWorktrees()
            model.pruneMissingWorktrees()

            // THEN
            dataSource.pruneCalls shouldBe 1
        }

        @Test
        fun `pruneMissingWorktrees - should show the error when git fails`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            dataSource.pruneResult = GitViewResult.Failure(message = "fatal: prune")
            val model = viewModel(dataSource = dataSource)

            // WHEN
            model.pruneMissingWorktrees()

            // THEN
            assertSoftly(model.state.value) {
                errorMessage shouldBe "fatal: prune"
                pruneInProgress shouldBe false
            }
        }
    }

    @Test
    fun `setHistoryOrder - should reload the first page in the new order`() {
        // GIVEN
        val dataSource = FakeGitViewDataSource(allCommits = chain(count = 5))
        val model = viewModel(dataSource = dataSource)
        model.refresh()
        model.loadMore()

        // WHEN
        model.setHistoryOrder(order = HistoryOrder.ANCESTOR)

        // THEN
        assertSoftly {
            dataSource.commitRequests.last() shouldBe (3 to 0)
            model.state.value.historyOrder shouldBe HistoryOrder.ANCESTOR
        }
    }

    @Test
    fun `refresh - should parse status snapshot with no entries into an empty list`() {
        // GIVEN
        val dataSource = FakeGitViewDataSource()
        dataSource.statusResult = GitViewResult.Success(value = GitStatusSnapshot(branch = testBranchInfo(), entries = emptyList()))
        val model = viewModel(dataSource = dataSource)

        // WHEN
        model.refresh()

        // THEN
        assertSoftly(model.state.value) {
            statusEntries.shouldBeEmpty()
            selectedStatusPath.shouldBeNull()
        }
    }
}