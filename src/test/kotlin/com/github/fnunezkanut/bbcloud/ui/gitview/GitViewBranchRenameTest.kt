package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestState
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestSummary
import com.github.fnunezkanut.bbcloud.git.view.BranchWorktreeState
import com.github.fnunezkanut.bbcloud.git.view.CurrentWorktreeInfo
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefKind
import com.github.fnunezkanut.bbcloud.git.view.WorktreeLocation
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.time.Instant

@Tag("unit")
class GitViewBranchRenameTest {
    private fun local(name: String, head: Boolean = false, upstream: String? = null, upstreamGone: Boolean = false): GitRefEntry {
        return GitRefEntry(
            kind = GitRefKind.LOCAL,
            fullName = "refs/heads/$name",
            shortName = name,
            remote = null,
            targetHash = "c0",
            isHead = head,
            upstream = upstream,
            ahead = 0,
            behind = 0,
            upstreamGone = upstreamGone
        )
    }

    private fun remote(remote: String, branch: String): GitRefEntry {
        return GitRefEntry(
            kind = GitRefKind.REMOTE,
            fullName = "refs/remotes/$remote/$branch",
            shortName = "$remote/$branch",
            remote = remote,
            targetHash = "c0",
            isHead = false,
            upstream = null,
            ahead = 0,
            behind = 0,
            upstreamGone = false
        )
    }

    private fun state(
        operationState: GitOperationState = GitOperationState.NONE,
        branchWorktreeStates: Map<String, BranchWorktreeState> = emptyMap(),
        currentWorktree: CurrentWorktreeInfo? = null
    ): GitViewUiState {
        return GitViewUiState(
            repository = GitViewRepository(root = Path.of("/repo")),
            operationState = operationState,
            branchWorktreeStates = branchWorktreeStates,
            currentWorktree = currentWorktree
        )
    }

    private fun worktreeLocation(pullRequestId: Long?, path: String = "/worktree"): WorktreeLocation {
        return WorktreeLocation(
            path = Path.of(path),
            isMainWorktree = false,
            pullRequestId = pullRequestId,
            isMissing = false,
            isGitLocked = false
        )
    }

    private fun pullRequest(
        id: Long,
        sourceBranch: String,
        state: PullRequestState = PullRequestState.Open,
        updatedOn: Long = id,
        title: String = "Pull request $id"
    ): PullRequestSummary {
        return PullRequestSummary(
            id = id,
            title = title,
            authorDisplayName = "Author",
            authorAvatarUrl = null,
            createdOn = Instant.fromEpochSeconds(0),
            updatedOn = Instant.fromEpochSeconds(updatedOn),
            sourceBranch = sourceBranch,
            destinationBranch = "main",
            commentCount = 0,
            webUrl = "https://example.test/pull-requests/$id",
            state = state,
            isDraft = false
        )
    }

    private fun sidebarPullRequest(id: Long): SidebarPullRequest {
        return SidebarPullRequest(
            id = id,
            title = "Pull request $id",
            updatedOn = Instant.fromEpochSeconds(id),
            isDraft = false,
            webUrl = "https://example.test/pull-requests/$id"
        )
    }

    @Nested
    inner class NameProblem {
        @Test
        fun `branchRenameProblem - should report blank unchanged and invalid names`() {
            // GIVEN
            val existing = setOf("feature-x")

            // WHEN
            val blank = branchRenameProblem(
                oldName = "feature-x",
                newName = " ",
                existingLocalNames = existing,
                caseSensitiveFileSystem = true,
                remoteBranchesOnTarget = null
            )
            val unchanged = branchRenameProblem(
                oldName = "feature-x",
                newName = "feature-x",
                existingLocalNames = existing,
                caseSensitiveFileSystem = true,
                remoteBranchesOnTarget = null
            )
            val optionLike = branchRenameProblem(
                oldName = "feature-x",
                newName = "-x",
                existingLocalNames = existing,
                caseSensitiveFileSystem = true,
                remoteBranchesOnTarget = null
            )
            val dotDot = branchRenameProblem(
                oldName = "feature-x",
                newName = "a..b",
                existingLocalNames = existing,
                caseSensitiveFileSystem = true,
                remoteBranchesOnTarget = null
            )
            val lock = branchRenameProblem(
                oldName = "feature-x",
                newName = "x.lock",
                existingLocalNames = existing,
                caseSensitiveFileSystem = true,
                remoteBranchesOnTarget = null
            )

            // THEN
            assertSoftly {
                blank shouldBe BranchRenameProblem.BLANK
                unchanged shouldBe BranchRenameProblem.UNCHANGED
                optionLike shouldBe BranchRenameProblem.INVALID
                dotDot shouldBe BranchRenameProblem.INVALID
                lock shouldBe BranchRenameProblem.INVALID
            }
        }

        @Test
        fun `branchRenameProblem - should detect a local collision but not the old name itself`() {
            // GIVEN
            val existing = setOf("feature-x", "feature-y")

            // WHEN
            val collision = branchRenameProblem(
                oldName = "feature-x",
                newName = "feature-y",
                existingLocalNames = existing,
                caseSensitiveFileSystem = true,
                remoteBranchesOnTarget = null
            )
            val free = branchRenameProblem(
                oldName = "feature-x",
                newName = "feature-z",
                existingLocalNames = existing,
                caseSensitiveFileSystem = true,
                remoteBranchesOnTarget = null
            )
            val oldNameOnly = branchRenameProblem(
                oldName = "feature-x",
                newName = "feature-y",
                existingLocalNames = setOf("feature-x"),
                caseSensitiveFileSystem = true,
                remoteBranchesOnTarget = null
            )

            // THEN
            assertSoftly {
                collision shouldBe BranchRenameProblem.ALREADY_EXISTS
                free.shouldBeNull()
                oldNameOnly.shouldBeNull()
            }
        }

        @Test
        fun `branchRenameProblem - should refuse case-only changes on a case-insensitive file system`() {
            // WHEN
            val selfCaseOnlyInsensitive = branchRenameProblem(
                oldName = "Feature",
                newName = "feature",
                existingLocalNames = setOf("Feature"),
                caseSensitiveFileSystem = false,
                remoteBranchesOnTarget = null
            )
            val otherCaseOnlyInsensitive = branchRenameProblem(
                oldName = "feature-x",
                newName = "Feature-X",
                existingLocalNames = setOf("feature-x", "feature-y"),
                caseSensitiveFileSystem = false,
                remoteBranchesOnTarget = null
            )
            val otherCollisionInsensitive = branchRenameProblem(
                oldName = "feature-x",
                newName = "FEATURE-Y",
                existingLocalNames = setOf("feature-x", "feature-y"),
                caseSensitiveFileSystem = false,
                remoteBranchesOnTarget = null
            )
            val selfCaseOnlySensitive = branchRenameProblem(
                oldName = "Feature",
                newName = "feature",
                existingLocalNames = setOf("Feature"),
                caseSensitiveFileSystem = true,
                remoteBranchesOnTarget = null
            )

            // THEN
            assertSoftly {
                selfCaseOnlyInsensitive shouldBe BranchRenameProblem.ALREADY_EXISTS
                otherCaseOnlyInsensitive shouldBe BranchRenameProblem.ALREADY_EXISTS
                otherCollisionInsensitive shouldBe BranchRenameProblem.ALREADY_EXISTS
                selfCaseOnlySensitive.shouldBeNull()
            }
        }

        @Test
        fun `branchRenameProblem - should refuse exact main and master but not other names`() {
            // WHEN
            val main = branchRenameProblem(
                oldName = "feature-x",
                newName = "main",
                existingLocalNames = emptySet(),
                caseSensitiveFileSystem = true,
                remoteBranchesOnTarget = null
            )
            val master = branchRenameProblem(
                oldName = "feature-x",
                newName = "master",
                existingLocalNames = emptySet(),
                caseSensitiveFileSystem = true,
                remoteBranchesOnTarget = null
            )
            val capitalized = branchRenameProblem(
                oldName = "feature-x",
                newName = "Main",
                existingLocalNames = emptySet(),
                caseSensitiveFileSystem = true,
                remoteBranchesOnTarget = null
            )
            val prefixed = branchRenameProblem(
                oldName = "feature-x",
                newName = "main-v2",
                existingLocalNames = emptySet(),
                caseSensitiveFileSystem = true,
                remoteBranchesOnTarget = null
            )
            val nested = branchRenameProblem(
                oldName = "feature-x",
                newName = "feature/main",
                existingLocalNames = emptySet(),
                caseSensitiveFileSystem = true,
                remoteBranchesOnTarget = null
            )
            val invalidMain = branchRenameProblem(
                oldName = "feature-x",
                newName = "main ",
                existingLocalNames = emptySet(),
                caseSensitiveFileSystem = true,
                remoteBranchesOnTarget = null
            )

            // THEN
            assertSoftly {
                main shouldBe BranchRenameProblem.MAIN_BRANCH_NAME
                master shouldBe BranchRenameProblem.MAIN_BRANCH_NAME
                capitalized.shouldBeNull()
                prefixed.shouldBeNull()
                nested.shouldBeNull()
                invalidMain shouldBe BranchRenameProblem.INVALID
            }
        }

        @Test
        fun `branchRenameProblem - should report the target remote only while remote rename is selected`() {
            // GIVEN
            val remoteBranches = setOf("feature-x", "feature-y")

            // WHEN
            val remoteCollision = branchRenameProblem(
                oldName = "feature-x",
                newName = "feature-y",
                existingLocalNames = emptySet(),
                caseSensitiveFileSystem = true,
                remoteBranchesOnTarget = remoteBranches
            )
            val notSelected = branchRenameProblem(
                oldName = "feature-x",
                newName = "feature-y",
                existingLocalNames = emptySet(),
                caseSensitiveFileSystem = true,
                remoteBranchesOnTarget = null
            )
            val free = branchRenameProblem(
                oldName = "feature-x",
                newName = "feature-z",
                existingLocalNames = emptySet(),
                caseSensitiveFileSystem = true,
                remoteBranchesOnTarget = remoteBranches
            )

            // THEN
            assertSoftly {
                remoteCollision shouldBe BranchRenameProblem.REMOTE_EXISTS
                notSelected.shouldBeNull()
                free.shouldBeNull()
            }
        }
    }

    @Nested
    inner class RemoteSource {
        @Test
        fun `remoteBranchNamesOn - should only use the selected remote including one with a slash`() {
            // GIVEN
            val refs = listOf(
                remote(remote = "origin", branch = "feature-x"),
                remote(remote = "upstream/team", branch = "feature-y"),
                remote(remote = "upstream/team", branch = "feature-x"),
                local(name = "local-only")
            )

            // WHEN
            val names = remoteBranchNamesOn(remote = "upstream/team", refs = refs)

            // THEN
            names shouldContainExactly setOf("feature-y", "feature-x")
        }

        @Test
        fun `renameRemoteSource - should use a live non-main upstream`() {
            // GIVEN
            val refs = listOf(remote(remote = "origin", branch = "feature-x"))

            // WHEN
            val target = renameRemoteSource(
                ref = local(name = "feature-x", upstream = "origin/feature-x"),
                refs = refs
            )

            // THEN
            target shouldBe RemoteBranchTarget(remote = "origin", branch = "feature-x")
        }

        @Test
        fun `renameRemoteSource - should be null without a live listed upstream`() {
            // GIVEN
            val noUpstream = local(name = "feature-x")
            val gone = local(name = "feature-x", upstream = "origin/feature-x", upstreamGone = true)
            val unlisted = local(name = "feature-x", upstream = "origin/other")
            val refs = listOf(remote(remote = "origin", branch = "feature-x"))

            // WHEN
            val noUpstreamTarget = renameRemoteSource(ref = noUpstream, refs = refs)
            val goneTarget = renameRemoteSource(ref = gone, refs = refs)
            val unlistedTarget = renameRemoteSource(ref = unlisted, refs = refs)

            // THEN
            assertSoftly {
                noUpstreamTarget.shouldBeNull()
                goneTarget.shouldBeNull()
                unlistedTarget.shouldBeNull()
            }
        }

        @Test
        fun `renameRemoteSource - should never offer a main upstream`() {
            // GIVEN
            val mainRefs = listOf(remote(remote = "origin", branch = "main"))
            val masterRefs = listOf(remote(remote = "origin", branch = "master"))

            // WHEN
            val main = renameRemoteSource(
                ref = local(name = "feature-x", upstream = "origin/main"),
                refs = mainRefs
            )
            val master = renameRemoteSource(
                ref = local(name = "feature-x", upstream = "origin/master"),
                refs = masterRefs
            )

            // THEN
            assertSoftly {
                main.shouldBeNull()
                master.shouldBeNull()
            }
        }
    }

    @Nested
    inner class OfferAndAvailability {
        @Test
        fun `renameOffered - should hide main master remote refs and tags`() {
            // WHEN
            val main = renameOffered(ref = local(name = "main"))
            val masterHead = renameOffered(ref = local(name = "master", head = true))
            val remoteRef = renameOffered(ref = remote(remote = "origin", branch = "main"))
            val tag = local(name = "main").copy(kind = GitRefKind.TAG, fullName = "refs/tags/main")

            // THEN
            assertSoftly {
                main shouldBe false
                masterHead shouldBe false
                remoteRef shouldBe false
                renameOffered(ref = tag) shouldBe false
            }
        }

        @Test
        fun `renameOffered - should show other local names exactly`() {
            // WHEN
            val capitalized = renameOffered(ref = local(name = "Main"))
            val prefixed = renameOffered(ref = local(name = "main-old"))
            val nested = renameOffered(ref = local(name = "feature/main"))

            // THEN
            assertSoftly {
                capitalized shouldBe true
                prefixed shouldBe true
                nested shouldBe true
            }
        }

        @Test
        fun `localBranchRenameEnabled - should allow a free local branch`() {
            // WHEN
            val enabled = localBranchRenameEnabled(ref = local(name = "feature-x"), state = state())

            // THEN
            enabled shouldBe true
        }

        @Test
        fun `localBranchRenameEnabled - should refuse unoffered refs`() {
            // WHEN
            val main = localBranchRenameEnabled(ref = local(name = "main"), state = state())
            val remoteRef = localBranchRenameEnabled(
                ref = remote(remote = "origin", branch = "feature-x"),
                state = state()
            )

            // THEN
            assertSoftly {
                main shouldBe false
                remoteRef shouldBe false
            }
        }

        @Test
        fun `localBranchRenameEnabled - should be disabled for every git operation`() {
            // GIVEN
            val operations = GitOperationState.entries.filter { operation -> operation != GitOperationState.NONE }

            // WHEN
            val results = operations.map { operation ->
                localBranchRenameEnabled(
                    ref = local(name = "feature-x"),
                    state = state(operationState = operation)
                )
            }

            // THEN
            results shouldContainExactly List(operations.size) { false }
        }

        @Test
        fun `localBranchRenameEnabled - should be disabled for every conflicting write`() {
            // GIVEN
            val base = state()
            val states = listOf(
                base.copy(branchRenameInProgress = true),
                base.copy(branchDeletionInProgress = true),
                base.copy(remoteBranchDeletionInProgress = true),
                base.copy(branchCreationInProgress = true),
                base.copy(branchCheckoutInProgress = true),
                base.copy(worktreeAttachInProgress = true),
                base.copy(worktreeDetachInProgress = true),
                base.copy(pushInProgress = true)
            )

            // WHEN
            val results = states.map { current ->
                localBranchRenameEnabled(ref = local(name = "feature-x"), state = current)
            }

            // THEN
            results shouldContainExactly List(states.size) { false }
        }

        @Test
        fun `localBranchRenameEnabled - should be disabled for a pull request work tree branch elsewhere`() {
            // GIVEN
            val locked = BranchWorktreeState.LockedByOtherWorktree(
                worktrees = listOf(worktreeLocation(pullRequestId = 12L))
            )
            val hereAndElsewhere = BranchWorktreeState.CheckedOutHereAndElsewhere(
                others = listOf(worktreeLocation(pullRequestId = 12L))
            )
            val plainElsewhere = BranchWorktreeState.LockedByOtherWorktree(
                worktrees = listOf(worktreeLocation(pullRequestId = null))
            )

            // WHEN
            val lockedResult = localBranchRenameEnabled(
                ref = local(name = "feature-x"),
                state = state(branchWorktreeStates = mapOf("feature-x" to locked))
            )
            val hereResult = localBranchRenameEnabled(
                ref = local(name = "feature-x", head = true),
                state = state(branchWorktreeStates = mapOf("feature-x" to hereAndElsewhere))
            )
            val plainResult = localBranchRenameEnabled(
                ref = local(name = "feature-x"),
                state = state(branchWorktreeStates = mapOf("feature-x" to plainElsewhere))
            )

            // THEN
            assertSoftly {
                lockedResult shouldBe false
                hereResult shouldBe false
                plainResult shouldBe true
            }
        }

        @Test
        fun `localBranchRenameEnabled - should be disabled for the head of a pull request work tree`() {
            // GIVEN
            val window = CurrentWorktreeInfo(
                isLinkedWorktree = true,
                mainWorktreePath = Path.of("/repo"),
                pullRequestId = 12L
            )

            // WHEN
            val enabled = localBranchRenameEnabled(
                ref = local(name = "feature-x", head = true),
                state = state(currentWorktree = window)
            )

            // THEN
            enabled shouldBe false
        }
    }

    @Nested
    inner class PullRequestCheck {
        @Test
        fun `remoteRenameDefault and selectable - should cover every check state`() {
            // GIVEN
            val open = RenamePullRequestCheck.Open(pullRequests = listOf(sidebarPullRequest(id = 1L)))
            val checks = listOf(
                RenamePullRequestCheck.Checking,
                RenamePullRequestCheck.NotApplicable,
                RenamePullRequestCheck.NoneOpen,
                open,
                RenamePullRequestCheck.Unavailable
            )

            // WHEN
            val defaults = checks.map { check -> remoteRenameDefault(check = check) }
            val selectable = checks.map { check -> remoteRenameSelectable(check = check) }

            // THEN
            assertSoftly {
                defaults shouldContainExactly listOf(false, true, true, false, false)
                selectable shouldContainExactly listOf(false, true, true, true, true)
            }
        }

        @Test
        fun `openPullRequestsFromBranch - should keep only open exact source matches newest first`() {
            // GIVEN
            val summaries = listOf(
                pullRequest(id = 1L, sourceBranch = "feature-x", updatedOn = 10L),
                pullRequest(
                    id = 2L,
                    sourceBranch = "feature-x",
                    state = PullRequestState.Merged,
                    updatedOn = 40L
                ),
                pullRequest(id = 3L, sourceBranch = "other", updatedOn = 30L),
                pullRequest(id = 4L, sourceBranch = "feature-x", updatedOn = 20L),
                pullRequest(id = 5L, sourceBranch = "feature-x", updatedOn = 20L)
            )

            // WHEN
            val result = openPullRequestsFromBranch(summaries = summaries, sourceBranch = "feature-x")

            // THEN
            result.map { pullRequest -> pullRequest.id } shouldContainExactly listOf(5L, 4L, 1L)
        }

        @Test
        fun `renamePullRequestWarningLabels - should cap at the limit`() {
            // GIVEN
            val pullRequests = (1L..5L).map { id -> sidebarPullRequest(id = id) }

            // WHEN
            val defaultLimit = renamePullRequestWarningLabels(pullRequests = pullRequests)
            val explicitLimit = renamePullRequestWarningLabels(pullRequests = pullRequests, limit = 2)

            // THEN
            assertSoftly {
                defaultLimit shouldContainExactly listOf("#1 Pull request 1", "#2 Pull request 2", "#3 Pull request 3")
                explicitLimit shouldContainExactly listOf("#1 Pull request 1", "#2 Pull request 2")
            }
        }
    }
}