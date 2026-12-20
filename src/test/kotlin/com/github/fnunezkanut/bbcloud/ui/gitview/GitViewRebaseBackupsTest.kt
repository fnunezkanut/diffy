package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.PrWorktreeBranchNaming
import com.github.fnunezkanut.bbcloud.git.RebaseBackupEntry
import com.github.fnunezkanut.bbcloud.git.view.CurrentWorktreeInfo
import com.github.fnunezkanut.bbcloud.git.view.GitStatusBranchInfo
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.time.Instant

@Tag("unit")
class GitViewRebaseBackupsTest {
    private val backup = RebaseBackupEntry(
        pullRequestId = 7,
        createdAt = Instant.fromEpochMilliseconds(100),
        headRef = "refs/diffy/backups/pr-7/100",
        headHash = "a".repeat(40),
        wipRef = null,
        wipHash = null
    )

    private fun state(
        branch: GitStatusBranchInfo? = testBranchInfo(head = "feature/x"),
        currentWorktree: CurrentWorktreeInfo? = null,
        statusEntries: List<com.github.fnunezkanut.bbcloud.git.view.GitStatusEntry> = emptyList(),
        sourceBranches: Map<Long, String> = emptyMap(),
        operation: GitOperationState = GitOperationState.NONE,
        rollbackInProgress: Boolean = false
    ): GitViewUiState {
        return GitViewUiState(
            repository = GitViewRepository(root = Path.of("/nonexistent/repo"), workspace = "acme", repoSlug = "repo"),
            branchInfo = branch,
            currentWorktree = currentWorktree,
            statusEntries = statusEntries,
            rebaseBackupSourceBranches = sourceBranches,
            operationState = operation,
            rebaseBackupRollbackInProgress = rollbackInProgress
        )
    }

    private fun pullRequestWorktree(id: Long = 7): CurrentWorktreeInfo {
        return CurrentWorktreeInfo(isLinkedWorktree = true, mainWorktreePath = null, pullRequestId = id)
    }

    @Nested
    inner class Availability {
        @Test
        fun `should be available in the pull request work tree with a clean tree`() {
            // GIVEN
            val state = state(branch = null, currentWorktree = pullRequestWorktree())

            // WHEN
            val availability = rebaseBackupRollbackAvailability(state = state, entry = backup)

            // THEN
            availability shouldBe RebaseBackupRollbackAvailability.AVAILABLE
        }

        @Test
        fun `should be available on the pull request alias branch`() {
            // GIVEN
            val alias = requireNotNull(PrWorktreeBranchNaming.aliasFor(prNumber = 7, sourceBranch = "feature/x"))
            val state = state(branch = testBranchInfo(head = alias))

            // WHEN
            val availability = rebaseBackupRollbackAvailability(state = state, entry = backup)

            // THEN
            availability shouldBe RebaseBackupRollbackAvailability.AVAILABLE
        }

        @Test
        fun `should be available on the cached source branch`() {
            // GIVEN
            val state = state(sourceBranches = mapOf(7L to "feature/x"))

            // WHEN
            val availability = rebaseBackupRollbackAvailability(state = state, entry = backup)

            // THEN
            availability shouldBe RebaseBackupRollbackAvailability.AVAILABLE
        }

        @Test
        fun `should be wrong checkout on an unrelated branch`() {
            // GIVEN
            val state = state(branch = testBranchInfo(head = "other"), sourceBranches = mapOf(7L to "feature/x"))

            // WHEN
            val availability = rebaseBackupRollbackAvailability(state = state, entry = backup)

            // THEN
            availability shouldBe RebaseBackupRollbackAvailability.WRONG_CHECKOUT
        }

        @Test
        fun `should be wrong checkout when detached outside the pull request work tree`() {
            // GIVEN
            val branch = GitStatusBranchInfo(
                head = null,
                headHash = "c0",
                isDetached = true,
                isInitial = false,
                upstream = null,
                ahead = 0,
                behind = 0
            )
            val state = state(branch = branch)

            // WHEN
            val availability = rebaseBackupRollbackAvailability(state = state, entry = backup)

            // THEN
            availability shouldBe RebaseBackupRollbackAvailability.WRONG_CHECKOUT
        }

        @Test
        fun `should be unavailable while an operation runs`() {
            // GIVEN
            val state = state(currentWorktree = pullRequestWorktree(), operation = GitOperationState.REBASING)

            // WHEN
            val availability = rebaseBackupRollbackAvailability(state = state, entry = backup)

            // THEN
            availability shouldBe RebaseBackupRollbackAvailability.OPERATION_IN_PROGRESS
        }

        @Test
        fun `should be unavailable with tracked changes and ignore untracked files`() {
            // GIVEN
            val untracked = state(
                currentWorktree = pullRequestWorktree(),
                statusEntries = listOf(testEntry(path = "new.txt", untracked = true))
            )
            val modified = state(
                currentWorktree = pullRequestWorktree(),
                statusEntries = listOf(testEntry(path = "a.txt"))
            )

            // THEN
            assertSoftly {
                rebaseBackupRollbackAvailability(state = untracked, entry = backup) shouldBe
                    RebaseBackupRollbackAvailability.AVAILABLE
                rebaseBackupRollbackAvailability(state = modified, entry = backup) shouldBe
                    RebaseBackupRollbackAvailability.UNCOMMITTED_CHANGES
            }
        }

        @Test
        fun `should be busy before other blockers`() {
            // GIVEN
            val state = state(
                currentWorktree = null,
                operation = GitOperationState.MERGING,
                rollbackInProgress = true
            )

            // WHEN
            val availability = rebaseBackupRollbackAvailability(state = state, entry = backup)

            // THEN
            availability shouldBe RebaseBackupRollbackAvailability.BUSY
            visualGitWriteInProgress(state = state) shouldBe true
        }
    }

    @Test
    fun `filteredSidebar - should keep backups matching the pull request filter`() {
        // GIVEN
        val other = backup.copy(pullRequestId = 8, headRef = "refs/diffy/backups/pr-8/100")
        val state = state().copy(rebaseBackups = listOf(backup, other), sidebarFilter = "pr #8")

        // WHEN
        val content = filteredSidebar(state = state)

        // THEN
        content.rebaseBackups shouldContainExactly listOf(other)
    }

    @Test
    fun `rebaseBackupLabel - should mark a snapshot with uncommitted changes`() {
        // GIVEN
        val withWip = backup.copy(wipRef = "${backup.headRef}-wip", wipHash = "b".repeat(40))

        // WHEN
        val plain = rebaseBackupLabel(
            entry = backup,
            formattedDate = "Today at 10:00",
            label = { id, date -> "$id $date" },
            labelWithWip = { id, date -> "$id $date wip" }
        )
        val marked = rebaseBackupLabel(
            entry = withWip,
            formattedDate = "Today at 10:00",
            label = { id, date -> "$id $date" },
            labelWithWip = { id, date -> "$id $date wip" }
        )

        // THEN
        assertSoftly {
            plain shouldBe "7 Today at 10:00"
            marked shouldBe "7 Today at 10:00 wip"
            rebaseBackupFilterText(entry = backup) shouldBe "PR #7"
        }
    }

    @Test
    fun `squashAvailability - should be busy while a rollback runs`() {
        // GIVEN
        val state = state(rollbackInProgress = true)

        // THEN
        visualGitWriteInProgress(state = state) shouldBe true
    }
}