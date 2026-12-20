package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.RebaseBackupEntry
import com.github.fnunezkanut.bbcloud.git.RebaseBackupPruneOutcome
import com.github.fnunezkanut.bbcloud.git.WorktreeEntry
import com.github.fnunezkanut.bbcloud.git.view.GitViewResult
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.time.Instant

@Tag("unit")
class GitViewViewModelRebaseBackupTest {
    private val headHash = "a".repeat(40)
    private val wipHash = "b".repeat(40)
    private val backup = RebaseBackupEntry(
        pullRequestId = 7,
        createdAt = Instant.fromEpochMilliseconds(100),
        headRef = "refs/diffy/backups/pr-7/100",
        headHash = headHash,
        wipRef = "refs/diffy/backups/pr-7/100-wip",
        wipHash = wipHash
    )

    private class RecordingReconciler(var outcome: RebaseBackupPruneOutcome = RebaseBackupPruneOutcome.EMPTY) : GitViewRebaseBackupReconciler {
        val calls = mutableListOf<List<RebaseBackupEntry>>()

        override suspend fun reconcile(backups: List<RebaseBackupEntry>): RebaseBackupPruneOutcome {
            calls += backups
            return outcome
        }
    }

    private fun viewModel(
        dataSource: FakeGitViewDataSource,
        root: Path = Path.of("/nonexistent/example-repo--pr-7"),
        operationState: () -> GitOperationState = { GitOperationState.NONE },
        reconciler: GitViewRebaseBackupReconciler = NoGitViewRebaseBackupReconciler,
        onWorkingTreeChanged: () -> Unit = {}
    ): GitViewViewModel {
        return GitViewViewModel(
            repository = GitViewRepository(
                root = root,
                workspace = "acme",
                repoSlug = "repo",
                remoteName = "origin"
            ),
            dataSource = dataSource,
            coroutineScope = CoroutineScope(Dispatchers.Unconfined),
            runOnEdt = { block -> block() },
            operationState = operationState,
            jumpTargetNotLoadedMessage = { "not loaded" },
            onWorkingTreeChanged = onWorkingTreeChanged,
            rebaseBackupReconciler = reconciler
        )
    }

    private fun workTree(root: Path, branch: String = "feature/x"): WorktreeEntry {
        return WorktreeEntry(
            path = root,
            head = "c0",
            branchName = branch,
            isBare = false,
            isDetached = false,
            isLocked = false,
            lockReason = null,
            isPrunable = false
        )
    }

    private fun request(label: String = "PR #7") =
        RebaseBackupRollbackRequest(
            pullRequestId = backup.pullRequestId,
            headRef = backup.headRef,
            headHash = backup.headHash,
            wipRef = backup.wipRef,
            wipHash = backup.wipHash,
            label = label
        )

    @Test
    fun `refresh - should list rebase backups`() {
        // GIVEN
        val dataSource = FakeGitViewDataSource(worktrees = listOf(workTree(Path.of("/nonexistent/example-repo--pr-7"))))
        dataSource.rebaseBackups = GitViewResult.Success(value = listOf(backup))
        val model = viewModel(dataSource = dataSource)

        // WHEN
        model.refresh()

        // THEN
        model.state.value.rebaseBackups shouldContainExactly listOf(backup)
    }

    @Test
    fun `refresh - should keep the previous backups when the read fails`() {
        // GIVEN
        val dataSource = FakeGitViewDataSource(worktrees = listOf(workTree(Path.of("/nonexistent/example-repo--pr-7"))))
        dataSource.rebaseBackups = GitViewResult.Success(value = listOf(backup))
        val model = viewModel(dataSource = dataSource)
        model.refresh()
        dataSource.rebaseBackups = GitViewResult.Failure(message = "git failed")

        // WHEN
        model.refresh()

        // THEN
        model.state.value.rebaseBackups shouldContainExactly listOf(backup)
    }

    @Test
    fun `rollback - should save the current state, reset and apply the wip`() {
        // GIVEN
        val root = Path.of("/nonexistent/example-repo--pr-7")
        val dataSource = FakeGitViewDataSource(worktrees = listOf(workTree(root)), branchInfo = testBranchInfo(head = "feature/x"))
        dataSource.rebaseBackups = GitViewResult.Success(value = listOf(backup))
        dataSource.resolvedRebaseBackupRefs[backup.headRef] = GitViewResult.Success(value = headHash)
        dataSource.resolvedRebaseBackupRefs.put(backup.wipRef!!, GitViewResult.Success(value = wipHash))
        var workingTreeRefreshes = 0
        val model = viewModel(dataSource = dataSource, onWorkingTreeChanged = { workingTreeRefreshes++ })
        model.refresh()

        // WHEN
        model.rollbackToRebaseBackup(request = request())

        // THEN
        assertSoftly {
            dataSource.rebaseBackupCalls shouldContainExactly listOf(
                "resolve:${backup.headRef}",
                "resolve:${backup.wipRef}",
                "create:7",
                "reset:$headHash",
                "apply:$wipHash"
            )
            workingTreeRefreshes shouldBe 1
            model.state.value.rebaseBackupRollbackInProgress shouldBe false
            model.state.value.infoMessage shouldBe
                GitViewRebaseBackupMessages.DEFAULT.rolledBack("PR #7", "refs/diffy/backups/pr-7/9999")
        }
    }

    @Test
    fun `rollback - should refuse when the work tree has tracked changes`() {
        // GIVEN
        val root = Path.of("/nonexistent/example-repo--pr-7")
        val dataSource = FakeGitViewDataSource(worktrees = listOf(workTree(root)), branchInfo = testBranchInfo(head = "feature/x"))
        dataSource.rebaseBackups = GitViewResult.Success(value = listOf(backup))
        dataSource.resolvedRebaseBackupRefs[backup.headRef] = GitViewResult.Success(value = headHash)
        val model = viewModel(dataSource = dataSource)
        model.refresh()
        dataSource.statusEntries = listOf(testEntry(path = "a.txt"))

        // WHEN
        model.rollbackToRebaseBackup(request = request())

        // THEN
        assertSoftly {
            dataSource.rebaseBackupCalls shouldContainExactly emptyList()
            model.state.value.errorMessage shouldBe GitViewRebaseBackupMessages.DEFAULT.uncommittedChanges()
            model.state.value.rebaseBackupRollbackInProgress shouldBe false
        }
    }

    @Test
    fun `rollback - should stop when the backup ref moved`() {
        // GIVEN
        val root = Path.of("/nonexistent/example-repo--pr-7")
        val dataSource = FakeGitViewDataSource(worktrees = listOf(workTree(root)), branchInfo = testBranchInfo(head = "feature/x"))
        dataSource.rebaseBackups = GitViewResult.Success(value = listOf(backup))
        dataSource.resolvedRebaseBackupRefs[backup.headRef] = GitViewResult.Success(value = "c".repeat(40))
        val model = viewModel(dataSource = dataSource)
        model.refresh()

        // WHEN
        model.rollbackToRebaseBackup(request = request())

        // THEN
        assertSoftly {
            dataSource.rebaseBackupCalls shouldContainExactly listOf("resolve:${backup.headRef}")
            model.state.value.errorMessage shouldBe GitViewRebaseBackupMessages.DEFAULT.backupChanged()
        }
    }

    @Test
    fun `rollback - should not touch the work tree when the safety backup fails`() {
        // GIVEN
        val root = Path.of("/nonexistent/example-repo--pr-7")
        val dataSource = FakeGitViewDataSource(worktrees = listOf(workTree(root)), branchInfo = testBranchInfo(head = "feature/x"))
        dataSource.rebaseBackups = GitViewResult.Success(value = listOf(backup))
        dataSource.resolvedRebaseBackupRefs[backup.headRef] = GitViewResult.Success(value = headHash)
        dataSource.resolvedRebaseBackupRefs.put(backup.wipRef!!, GitViewResult.Success(value = wipHash))
        dataSource.createRebaseBackupResult = GitViewResult.Failure(message = "disk full")
        var workingTreeRefreshes = 0
        val model = viewModel(dataSource = dataSource, onWorkingTreeChanged = { workingTreeRefreshes++ })
        model.refresh()

        // WHEN
        model.rollbackToRebaseBackup(request = request())

        // THEN
        assertSoftly {
            dataSource.rebaseBackupCalls shouldContainExactly listOf(
                "resolve:${backup.headRef}",
                "resolve:${backup.wipRef}",
                "create:7"
            )
            workingTreeRefreshes shouldBe 0
            model.state.value.errorMessage shouldBe GitViewRebaseBackupMessages.DEFAULT.safetyBackupFailed("disk full")
        }
    }

    @Test
    fun `rollback - should report a wip apply failure after the reset`() {
        // GIVEN
        val root = Path.of("/nonexistent/example-repo--pr-7")
        val dataSource = FakeGitViewDataSource(worktrees = listOf(workTree(root)), branchInfo = testBranchInfo(head = "feature/x"))
        dataSource.rebaseBackups = GitViewResult.Success(value = listOf(backup))
        dataSource.resolvedRebaseBackupRefs[backup.headRef] = GitViewResult.Success(value = headHash)
        dataSource.resolvedRebaseBackupRefs.put(backup.wipRef!!, GitViewResult.Success(value = wipHash))
        dataSource.applyStashCommitResult = GitViewResult.Failure(message = "conflict")
        var workingTreeRefreshes = 0
        val model = viewModel(dataSource = dataSource, onWorkingTreeChanged = { workingTreeRefreshes++ })
        model.refresh()

        // WHEN
        model.rollbackToRebaseBackup(request = request())

        // THEN
        assertSoftly {
            workingTreeRefreshes shouldBe 1
            model.state.value.errorMessage shouldBe GitViewRebaseBackupMessages.DEFAULT.rolledBackWipFailed(
                "PR #7",
                backup.wipRef,
                "conflict",
                "refs/diffy/backups/pr-7/9999"
            )
        }
    }

    @Test
    fun `rollback - should explain the wrong checkout`() {
        // GIVEN
        val root = Path.of("/nonexistent/repo")
        val dataSource = FakeGitViewDataSource(worktrees = listOf(workTree(root)), branchInfo = testBranchInfo(head = "other"))
        dataSource.rebaseBackups = GitViewResult.Success(value = listOf(backup))
        val model = viewModel(dataSource = dataSource, root = root)
        model.refresh()

        // WHEN
        model.rollbackToRebaseBackup(request = request())

        // THEN
        assertSoftly {
            dataSource.rebaseBackupCalls shouldContainExactly emptyList()
            model.state.value.infoMessage shouldBe GitViewRebaseBackupMessages.DEFAULT.wrongCheckout(7)
        }
    }

    @Test
    fun `rollback - should allow the cached source branch in the main checkout`() {
        // GIVEN
        val root = Path.of("/nonexistent/repo")
        val dataSource = FakeGitViewDataSource(worktrees = listOf(workTree(root)), branchInfo = testBranchInfo(head = "feature/x"))
        dataSource.rebaseBackups = GitViewResult.Success(value = listOf(backup))
        dataSource.resolvedRebaseBackupRefs[backup.headRef] = GitViewResult.Success(value = headHash)
        dataSource.resolvedRebaseBackupRefs.put(backup.wipRef!!, GitViewResult.Success(value = wipHash))
        val model = viewModel(dataSource = dataSource, root = root)
        model.refresh()
        model.state.value = model.state.value.copy(rebaseBackupSourceBranches = mapOf(7L to "feature/x"))

        // WHEN
        model.rollbackToRebaseBackup(request = request())

        // THEN
        dataSource.rebaseBackupCalls shouldContainExactly listOf(
            "resolve:${backup.headRef}",
            "resolve:${backup.wipRef}",
            "create:7",
            "reset:$headHash",
            "apply:$wipHash"
        )
    }

    @Test
    fun `rollback - should refuse while a git operation runs`() {
        // GIVEN
        val root = Path.of("/nonexistent/example-repo--pr-7")
        val dataSource = FakeGitViewDataSource(worktrees = listOf(workTree(root)), branchInfo = testBranchInfo(head = "feature/x"))
        dataSource.rebaseBackups = GitViewResult.Success(value = listOf(backup))
        val model = viewModel(dataSource = dataSource, operationState = { GitOperationState.REBASING })
        model.refresh()

        // WHEN
        model.rollbackToRebaseBackup(request = request())

        // THEN
        assertSoftly {
            dataSource.rebaseBackupCalls shouldContainExactly emptyList()
            model.state.value.infoMessage shouldBe GitViewRebaseBackupMessages.DEFAULT.operationInProgress()
        }
    }

    @Test
    fun `selection - should clear when the backup disappears`() {
        // GIVEN
        val dataSource = FakeGitViewDataSource(worktrees = listOf(workTree(Path.of("/nonexistent/example-repo--pr-7"))))
        dataSource.rebaseBackups = GitViewResult.Success(value = listOf(backup))
        val model = viewModel(dataSource = dataSource)
        model.refresh()
        model.selectRebaseBackup(entry = backup)
        dataSource.rebaseBackups = GitViewResult.Success(value = emptyList())

        // WHEN
        model.refresh()

        // THEN
        model.state.value.selectedRebaseBackupRef shouldBe null
    }

    @Test
    fun `reconcile - should pass backups and apply the returned source branches`() {
        // GIVEN
        val reconciler = RecordingReconciler(
            outcome = RebaseBackupPruneOutcome(
                deletedPullRequestIds = emptyList(),
                openSourceBranches = mapOf(7L to "feature/x")
            )
        )
        val dataSource = FakeGitViewDataSource(worktrees = listOf(workTree(Path.of("/nonexistent/example-repo--pr-7"))))
        dataSource.rebaseBackups = GitViewResult.Success(value = listOf(backup))
        val model = viewModel(dataSource = dataSource, reconciler = reconciler)

        // WHEN
        model.refresh()

        // THEN
        assertSoftly {
            reconciler.calls shouldContainExactly listOf(listOf(backup))
            model.state.value.rebaseBackupSourceBranches shouldBe mapOf(7L to "feature/x")
        }
    }

    @Test
    fun `reconcile - should not run without backups`() {
        // GIVEN
        val reconciler = RecordingReconciler()
        val dataSource = FakeGitViewDataSource(worktrees = listOf(workTree(Path.of("/nonexistent/example-repo--pr-7"))))
        val model = viewModel(dataSource = dataSource, reconciler = reconciler)

        // WHEN
        model.refresh()

        // THEN
        reconciler.calls shouldContainExactly emptyList()
    }

    @Test
    fun `reconcile - should refresh after deleting backups`() {
        // GIVEN
        val dataSource = FakeGitViewDataSource(worktrees = listOf(workTree(Path.of("/nonexistent/example-repo--pr-7"))))
        dataSource.rebaseBackups = GitViewResult.Success(value = listOf(backup))
        val reconciler = GitViewRebaseBackupReconciler { backups ->
            dataSource.rebaseBackups = GitViewResult.Success(value = emptyList())
            RebaseBackupPruneOutcome(deletedPullRequestIds = listOf(7), openSourceBranches = emptyMap())
        }
        val model = viewModel(dataSource = dataSource, reconciler = reconciler)

        // WHEN
        model.refresh()

        // THEN
        assertSoftly {
            dataSource.commitRequests.size shouldBe 2
            model.state.value.rebaseBackups shouldContainExactly emptyList()
        }
    }
}