package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.WorktreeEntry
import com.github.fnunezkanut.bbcloud.git.view.BranchMergeState
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefKind
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class GitViewBranchDeletionTest {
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

    private fun tag(name: String): GitRefEntry {
        return local(name = name).copy(kind = GitRefKind.TAG, fullName = "refs/tags/$name")
    }

    private fun worktree(branch: String?, prunable: Boolean = false, bare: Boolean = false): WorktreeEntry {
        return WorktreeEntry(
            path = Path.of("/nonexistent/wt-${branch ?: "none"}"),
            head = "c0",
            branchName = branch,
            isBare = bare,
            isDetached = false,
            isLocked = false,
            lockReason = null,
            isPrunable = prunable
        )
    }

    @Nested
    inner class Deletable {
        @Test
        fun `branchDeletable - should allow a branch no worktree has checked out`() {
            // GIVEN
            val worktrees = listOf(worktree(branch = "main"))

            // WHEN
            val result = branchDeletable(ref = local(name = "feature-x"), worktrees = worktrees)

            // THEN
            result shouldBe true
        }

        @Test
        fun `branchDeletable - should refuse the HEAD branch`() {
            // WHEN
            val result = branchDeletable(ref = local(name = "feature-x", head = true), worktrees = emptyList())

            // THEN
            result shouldBe false
        }

        @Test
        fun `branchDeletable - should refuse a branch checked out in another existing worktree`() {
            // GIVEN
            val worktrees = listOf(worktree(branch = "main"), worktree(branch = "feature-x"))

            // WHEN
            val result = branchDeletable(ref = local(name = "feature-x"), worktrees = worktrees)

            // THEN
            result shouldBe false
        }

        @Test
        fun `branchDeletable - should allow a branch held only by a missing worktree`() {
            // GIVEN
            val worktrees = listOf(worktree(branch = "main"), worktree(branch = "feature-x", prunable = true))

            // WHEN
            val result = branchDeletable(ref = local(name = "feature-x"), worktrees = worktrees)

            // THEN
            result shouldBe true
        }

        @Test
        fun `branchDeletable - should ignore a bare worktree entry`() {
            // GIVEN
            val worktrees = listOf(worktree(branch = "feature-x", bare = true))

            // WHEN
            val result = branchDeletable(ref = local(name = "feature-x"), worktrees = worktrees)

            // THEN
            result shouldBe true
        }

        @Test
        fun `branchDeletable - should refuse remote refs and tags`() {
            // WHEN
            val remoteResult = branchDeletable(ref = remote(remote = "origin", branch = "feature-x"), worktrees = emptyList())
            val tagResult = branchDeletable(ref = tag(name = "v1"), worktrees = emptyList())

            // THEN
            assertSoftly {
                remoteResult shouldBe false
                tagResult shouldBe false
            }
        }

        @Test
        fun `needsWorktreePrune - should be true only for a branch held by a missing worktree`() {
            // GIVEN
            val worktrees = listOf(worktree(branch = "main"), worktree(branch = "feature-x", prunable = true))

            // WHEN
            val missing = needsWorktreePrune(ref = local(name = "feature-x"), worktrees = worktrees)
            val existing = needsWorktreePrune(ref = local(name = "main"), worktrees = worktrees)
            val unheld = needsWorktreePrune(ref = local(name = "feature-y"), worktrees = worktrees)

            // THEN
            assertSoftly {
                missing shouldBe true
                existing shouldBe false
                unheld shouldBe false
            }
        }
    }

    @Nested
    inner class RemoteBranch {
        @Test
        fun `remoteBranchToDelete - should use the upstream`() {
            // GIVEN
            val refs = listOf(remote(remote = "origin", branch = "feature-x"))

            // WHEN
            val target = remoteBranchToDelete(ref = local(name = "feature-x", upstream = "origin/feature-x"), refs = refs)

            // THEN
            target shouldBe RemoteBranchTarget(remote = "origin", branch = "feature-x")
        }

        @Test
        fun `remoteBranchToDelete - should keep slashes in the remote branch name`() {
            // GIVEN
            val refs = listOf(remote(remote = "origin", branch = "team/feature-x"))

            // WHEN
            val target = remoteBranchToDelete(ref = local(name = "feature-x", upstream = "origin/team/feature-x"), refs = refs)

            // THEN
            target shouldBe RemoteBranchTarget(remote = "origin", branch = "team/feature-x")
        }

        @Test
        fun `remoteBranchToDelete - should handle an upstream with a different name than the local branch`() {
            // GIVEN
            val refs = listOf(remote(remote = "origin", branch = "release-2"))

            // WHEN
            val target = remoteBranchToDelete(ref = local(name = "feature-x", upstream = "origin/release-2"), refs = refs)

            // THEN
            target shouldBe RemoteBranchTarget(remote = "origin", branch = "release-2")
        }

        @Test
        fun `remoteBranchToDelete - should use the remote of the upstream when it is not origin`() {
            // GIVEN
            val refs = listOf(remote(remote = "upstream", branch = "feature-x"), remote(remote = "origin", branch = "feature-x"))

            // WHEN
            val target = remoteBranchToDelete(ref = local(name = "feature-x", upstream = "upstream/feature-x"), refs = refs)

            // THEN
            target shouldBe RemoteBranchTarget(remote = "upstream", branch = "feature-x")
        }

        @Test
        fun `remoteBranchToDelete - should return null when the upstream is gone`() {
            // GIVEN
            val refs = listOf(remote(remote = "origin", branch = "feature-x"))

            // WHEN
            val target = remoteBranchToDelete(ref = local(name = "feature-x", upstream = "origin/feature-x", upstreamGone = true), refs = refs)

            // THEN
            target.shouldBeNull()
        }

        @Test
        fun `remoteBranchToDelete - should return null when the upstream ref is not listed`() {
            // WHEN
            val target = remoteBranchToDelete(ref = local(name = "feature-x", upstream = "origin/feature-x"), refs = emptyList())

            // THEN
            target.shouldBeNull()
        }

        @Test
        fun `remoteBranchToDelete - should return null without an upstream even when a same-name remote branch exists`() {
            // GIVEN
            val refs = listOf(remote(remote = "origin", branch = "feature-x"))

            // WHEN
            val target = remoteBranchToDelete(ref = local(name = "feature-x"), refs = refs)

            // THEN
            target.shouldBeNull()
        }

        @Test
        fun `RemoteBranchTarget label - should join remote and branch`() {
            // WHEN
            val label = RemoteBranchTarget(remote = "origin", branch = "team/feature-x").label

            // THEN
            label shouldBe "origin/team/feature-x"
        }
    }

    @Nested
    inner class MergeCheck {
        @Test
        fun `mergeCheckTarget - should use the upstream when it is listed`() {
            // GIVEN
            val refs = listOf(remote(remote = "origin", branch = "feature-x"))

            // WHEN
            val target = mergeCheckTarget(ref = local(name = "feature-x", upstream = "origin/feature-x"), refs = refs)

            // THEN
            target shouldBe "origin/feature-x"
        }

        @Test
        fun `mergeCheckTarget - should use HEAD without an upstream, with a gone upstream, or with an upstream that is not listed`() {
            // GIVEN
            val refs = listOf(remote(remote = "origin", branch = "feature-x"))

            // WHEN
            val none = mergeCheckTarget(ref = local(name = "feature-x"), refs = refs)
            val gone = mergeCheckTarget(ref = local(name = "feature-x", upstream = "origin/feature-x", upstreamGone = true), refs = refs)
            val unlisted = mergeCheckTarget(ref = local(name = "feature-x", upstream = "origin/other"), refs = refs)

            // THEN
            assertSoftly {
                none shouldBe "HEAD"
                gone shouldBe "HEAD"
                unlisted shouldBe "HEAD"
            }
        }

        @Test
        fun `mergeCheckTarget - should use a local upstream branch`() {
            // GIVEN
            val refs = listOf(local(name = "develop"))

            // WHEN
            val target = mergeCheckTarget(ref = local(name = "feature-x", upstream = "develop"), refs = refs)

            // THEN
            target shouldBe "develop"
        }

        @Test
        fun `forceDeleteEnabled - should be false only for a merged branch`() {
            // WHEN
            val states = BranchMergeState.entries.associateWith { state -> forceDeleteEnabled(mergeState = state) }

            // THEN
            states shouldBe mapOf(
                BranchMergeState.MERGED to false,
                BranchMergeState.UNMERGED to true,
                BranchMergeState.UNKNOWN to true
            )
        }

        @Test
        fun `deleteConfirmEnabled - should need force only for an unmerged branch`() {
            // WHEN
            val results = BranchMergeState.entries.associateWith { state ->
                listOf(false, true).map { force -> deleteConfirmEnabled(mergeState = state, force = force) }
            }

            // THEN
            results shouldBe mapOf(
                BranchMergeState.MERGED to listOf(true, true),
                BranchMergeState.UNMERGED to listOf(false, true),
                BranchMergeState.UNKNOWN to listOf(true, true)
            )
        }

        @Test
        fun `effectiveForce - should never force a merged branch`() {
            // WHEN
            val merged = effectiveForce(mergeState = BranchMergeState.MERGED, force = true)
            val unmerged = effectiveForce(mergeState = BranchMergeState.UNMERGED, force = true)
            val unticked = effectiveForce(mergeState = BranchMergeState.UNMERGED, force = false)

            // THEN
            assertSoftly {
                merged shouldBe false
                unmerged shouldBe true
                unticked shouldBe false
            }
        }
    }
}