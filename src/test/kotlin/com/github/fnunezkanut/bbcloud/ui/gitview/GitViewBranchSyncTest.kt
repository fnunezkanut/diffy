package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefKind
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class GitViewBranchSyncTest {
    private fun local(
        name: String,
        isHead: Boolean = false,
        upstream: String? = null,
        ahead: Int = 0,
        behind: Int = 0,
        upstreamGone: Boolean = false,
        upstreamRemote: String? = null,
        upstreamBranch: String? = null
    ): GitRefEntry {
        return GitRefEntry(
            kind = GitRefKind.LOCAL,
            fullName = "refs/heads/$name",
            shortName = name,
            remote = null,
            targetHash = "h-$name",
            isHead = isHead,
            upstream = upstream,
            ahead = ahead,
            behind = behind,
            upstreamGone = upstreamGone,
            upstreamRemote = upstreamRemote,
            upstreamBranch = upstreamBranch
        )
    }

    private fun remote(remoteName: String, branchName: String): GitRefEntry {
        return GitRefEntry(
            kind = GitRefKind.REMOTE,
            fullName = "refs/remotes/$remoteName/$branchName",
            shortName = "$remoteName/$branchName",
            remote = remoteName,
            targetHash = "h-$remoteName-$branchName",
            isHead = false,
            upstream = null,
            ahead = 0,
            behind = 0,
            upstreamGone = false
        )
    }

    private fun badge(ref: GitRefEntry, refs: List<GitRefEntry> = listOf(ref), remoteNames: List<String> = listOf("origin")): BranchSyncBadge? {
        return branchSyncBadge(ref = ref, refs = refs, remoteNames = remoteNames)
    }

    @Nested
    inner class TrackedBranches {
        @Test
        fun `branchSyncBadge - should omit non-local and in-sync refs`() {
            // GIVEN
            val inSync = local(name = "main", upstream = "origin/main")
            val remote = remote(remoteName = "origin", branchName = "main")

            // WHEN / THEN
            assertSoftly {
                badge(ref = inSync, refs = listOf(inSync, remote)).shouldBeNull()
                badge(ref = remote, refs = listOf(inSync, remote)).shouldBeNull()
            }
        }

        @Test
        fun `branchSyncBadge - should show only the ahead count`() {
            // GIVEN
            val branch = local(name = "feature/demo", upstream = "origin/feature/demo", ahead = 3)
            val remote = remote(remoteName = "origin", branchName = "feature/demo")

            // WHEN
            val result = badge(ref = branch, refs = listOf(branch, remote))

            // THEN
            result.shouldNotBeNull()
            assertSoftly(result) {
                kind shouldBe BranchSyncBadgeKind.AHEAD
                ahead shouldBe 3
                behind shouldBe 0
                upstream shouldBe "origin/feature/demo"
            }
        }

        @Test
        fun `branchSyncBadge - should show only the behind count`() {
            // GIVEN
            val branch = local(name = "feature/demo", upstream = "origin/feature/demo", behind = 2)
            val remote = remote(remoteName = "origin", branchName = "feature/demo")

            // WHEN
            val result = badge(ref = branch, refs = listOf(branch, remote))

            // THEN
            result.shouldNotBeNull()
            assertSoftly(result) {
                kind shouldBe BranchSyncBadgeKind.BEHIND
                ahead shouldBe 0
                behind shouldBe 2
            }
        }

        @Test
        fun `branchSyncBadge - should keep both counts for a diverged branch`() {
            // GIVEN
            val branch = local(name = "feature/demo", upstream = "origin/feature/demo", ahead = 3, behind = 2)
            val remote = remote(remoteName = "origin", branchName = "feature/demo")

            // WHEN
            val result = badge(ref = branch, refs = listOf(branch, remote))

            // THEN
            result.shouldNotBeNull()
            assertSoftly(result) {
                kind shouldBe BranchSyncBadgeKind.DIVERGED
                ahead shouldBe 3
                behind shouldBe 2
            }
        }

        @Test
        fun `branchSyncBadge - should preserve structured upstream identity`() {
            // GIVEN
            val branch = local(
                name = "feature/demo",
                upstream = "a/b/feature/demo",
                ahead = 1,
                upstreamRemote = "a/b",
                upstreamBranch = "feature/demo"
            )
            val remote = remote(remoteName = "a/b", branchName = "feature/demo")

            // WHEN
            val result = badge(ref = branch, refs = listOf(branch, remote), remoteNames = listOf("a", "a/b"))

            // THEN
            result.shouldNotBeNull()
            assertSoftly(result) {
                kind shouldBe BranchSyncBadgeKind.AHEAD
                upstream shouldBe "a/b/feature/demo"
                upstreamRemote shouldBe "a/b"
                upstreamBranch shouldBe "feature/demo"
            }
        }
    }

    @Nested
    inner class MissingUpstream {
        @Test
        fun `branchSyncBadge - should show no remote when none is configured`() {
            // GIVEN
            val branch = local(name = "feature/demo")

            // WHEN
            val result = badge(ref = branch, remoteNames = emptyList())

            // THEN
            result.shouldNotBeNull()
            result.kind shouldBe BranchSyncBadgeKind.NO_REMOTE
        }

        @Test
        fun `branchSyncBadge - should show the unpublished marker only for the current branch`() {
            // GIVEN
            val current = local(name = "feature/demo", isHead = true)
            val other = local(name = "other/demo")

            // WHEN
            val currentBadge = badge(ref = current)
            val otherBadge = badge(ref = other)

            // THEN
            assertSoftly {
                currentBadge?.kind shouldBe BranchSyncBadgeKind.UNPUBLISHED
                otherBadge?.kind shouldBe BranchSyncBadgeKind.LOCAL_ONLY
            }
        }

        @Test
        fun `branchSyncBadge - should mark the current branch as not tracking when a matching remote exists`() {
            // GIVEN
            val current = local(name = "feature/demo", isHead = true)
            val origin = remote(remoteName = "origin", branchName = "feature/demo")
            val upstream = remote(remoteName = "upstream", branchName = "feature/demo")

            // WHEN
            val result = badge(ref = current, refs = listOf(current, upstream, origin), remoteNames = listOf("origin", "upstream"))

            // THEN
            result.shouldNotBeNull()
            assertSoftly(result) {
                kind shouldBe BranchSyncBadgeKind.NOT_TRACKING
                matchingRemotes shouldContainExactly listOf("origin/feature/demo", "upstream/feature/demo")
            }
        }

        @Test
        fun `branchSyncBadge - should mark a non-current branch as not tracking when a matching remote exists`() {
            // GIVEN
            val branch = local(name = "feature/demo")
            val origin = remote(remoteName = "origin", branchName = "feature/demo")

            // WHEN
            val result = badge(ref = branch, refs = listOf(branch, origin))

            // THEN
            result.shouldNotBeNull()
            assertSoftly(result) {
                kind shouldBe BranchSyncBadgeKind.NOT_TRACKING
                matchingRemotes shouldContainExactly listOf("origin/feature/demo")
            }
        }

        @Test
        fun `branchSyncBadge - should use local only for a non-current branch without a matching remote`() {
            // GIVEN
            val branch = local(name = "feature/demo")

            // WHEN
            val result = badge(ref = branch)

            // THEN
            result.shouldNotBeNull()
            result.kind shouldBe BranchSyncBadgeKind.LOCAL_ONLY
        }

        @Test
        fun `branchSyncBadge - should mark a gone upstream as no upstream`() {
            // GIVEN
            val branch = local(
                name = "feature/demo",
                upstream = "origin/feature/demo",
                upstreamGone = true,
                upstreamRemote = "origin",
                upstreamBranch = "feature/demo"
            )

            // WHEN
            val result = badge(ref = branch)

            // THEN
            result.shouldNotBeNull()
            assertSoftly(result) {
                kind shouldBe BranchSyncBadgeKind.NO_UPSTREAM
                ahead shouldBe 0
                behind shouldBe 0
                upstream shouldBe "origin/feature/demo"
            }
        }

        @Test
        fun `branchSyncBadge - should not confuse a same-name local branch with the remote branch`() {
            // GIVEN
            val branch = local(name = "origin/foo", isHead = true)
            val remote = remote(remoteName = "origin", branchName = "foo")

            // WHEN
            val result = badge(ref = branch, refs = listOf(branch, remote))

            // THEN
            result.shouldNotBeNull()
            result.kind shouldBe BranchSyncBadgeKind.UNPUBLISHED
        }
    }

    @Nested
    inner class TrackTargets {
        @Test
        fun `branchTrackTargets - should offer the single matching remote branch`() {
            // GIVEN
            val branch = local(name = "feature/demo")
            val origin = remote(remoteName = "origin", branchName = "feature/demo")
            val badge = badge(ref = branch, refs = listOf(branch, origin))

            // WHEN
            val result = branchTrackTargets(
                badge = badge,
                refs = listOf(branch, origin),
                remoteNames = listOf("origin")
            )

            // THEN
            result shouldContainExactly listOf(
                BranchTrackTarget(localBranch = "feature/demo", remote = "origin", remoteBranch = "feature/demo")
            )
        }

        @Test
        fun `branchTrackTargets - should put origin first and then sort the other remotes`() {
            // GIVEN
            val branch = local(name = "feature/demo")
            val upstream = remote(remoteName = "upstream", branchName = "feature/demo")
            val origin = remote(remoteName = "origin", branchName = "feature/demo")
            val refs = listOf(branch, upstream, origin)
            val badge = badge(ref = branch, refs = refs, remoteNames = listOf("upstream", "origin"))

            // WHEN
            val result = branchTrackTargets(
                badge = badge,
                refs = refs,
                remoteNames = listOf("upstream", "origin")
            )

            // THEN
            result.map { target -> target.remote } shouldContainExactly listOf("origin", "upstream")
        }

        @Test
        fun `branchTrackTargets - should sort matching remotes by name when origin is absent`() {
            // GIVEN
            val branch = local(name = "feature/demo")
            val upstream = remote(remoteName = "upstream", branchName = "feature/demo")
            val fork = remote(remoteName = "fork", branchName = "feature/demo")
            val refs = listOf(branch, upstream, fork)
            val badge = badge(ref = branch, refs = refs, remoteNames = listOf("upstream", "fork"))

            // WHEN
            val result = branchTrackTargets(
                badge = badge,
                refs = refs,
                remoteNames = listOf("upstream", "fork")
            )

            // THEN
            result.map { target -> target.remote } shouldContainExactly listOf("fork", "upstream")
        }

        @Test
        fun `branchTrackTargets - should ignore a remote ref whose remote is not configured`() {
            // GIVEN
            val branch = local(name = "feature/demo")
            val origin = remote(remoteName = "origin", branchName = "feature/demo")
            val stale = remote(remoteName = "removed", branchName = "feature/demo")
            val refs = listOf(branch, origin, stale)
            val badge = badge(ref = branch, refs = refs, remoteNames = listOf("origin"))

            // WHEN
            val result = branchTrackTargets(badge = badge, refs = refs, remoteNames = listOf("origin"))

            // THEN
            result shouldContainExactly listOf(
                BranchTrackTarget(localBranch = "feature/demo", remote = "origin", remoteBranch = "feature/demo")
            )
        }

        @Test
        fun `branchTrackTargets - should be empty for other badge kinds and a null badge`() {
            // GIVEN
            val localOnly = local(name = "feature/demo")
            val localOnlyBadge = badge(ref = localOnly)
            val tracked = local(name = "main", upstream = "origin/main")
            val origin = remote(remoteName = "origin", branchName = "main")
            val trackedBadge = badge(ref = tracked, refs = listOf(tracked, origin))

            // WHEN / THEN
            assertSoftly {
                branchTrackTargets(badge = localOnlyBadge, refs = listOf(localOnly), remoteNames = listOf("origin"))
                    .shouldBeEmpty()
                branchTrackTargets(badge = trackedBadge, refs = listOf(tracked, origin), remoteNames = listOf("origin"))
                    .shouldBeEmpty()
                branchTrackTargets(badge = null, refs = emptyList(), remoteNames = listOf("origin")).shouldBeEmpty()
            }
        }

        @Test
        fun `branchTrackTargets - should expose the remote and branch in the display name`() {
            // GIVEN
            val branch = local(name = "feature/demo")
            val upstream = remote(remoteName = "upstream", branchName = "feature/demo")
            val refs = listOf(branch, upstream)
            val badge = badge(ref = branch, refs = refs, remoteNames = listOf("upstream"))

            // WHEN
            val result = branchTrackTargets(badge = badge, refs = refs, remoteNames = listOf("upstream"))

            // THEN
            result.single().displayName shouldBe "upstream/feature/demo"
        }
    }

    @Nested
    inner class UnknownSync {
        @Test
        fun `branchSyncBadge - should be unknown when the upstream ref is absent without a gone track`() {
            // GIVEN
            val branch = local(name = "feature/demo", upstream = "origin/feature/demo")

            // WHEN
            val result = badge(ref = branch)

            // THEN
            result.shouldNotBeNull()
            result.kind shouldBe BranchSyncBadgeKind.SYNC_UNKNOWN
        }

        @Test
        fun `branchSyncBadge - should be unknown for negative counts`() {
            // GIVEN
            val branch = local(name = "feature/demo", upstream = "origin/feature/demo", ahead = -1, behind = 2)
            val remote = remote(remoteName = "origin", branchName = "feature/demo")

            // WHEN
            val result = badge(ref = branch, refs = listOf(branch, remote))

            // THEN
            result.shouldNotBeNull()
            result.kind shouldBe BranchSyncBadgeKind.SYNC_UNKNOWN
        }
    }

    @Nested
    inner class RemoteMatching {
        @Test
        fun `branchSyncBadge - should match a remote name containing a slash`() {
            // GIVEN
            val branch = local(name = "feature/demo", isHead = true)
            val remote = remote(remoteName = "a/b", branchName = "feature/demo")

            // WHEN
            val result = badge(ref = branch, refs = listOf(branch, remote), remoteNames = listOf("a", "a/b"))

            // THEN
            result.shouldNotBeNull()
            assertSoftly(result) {
                kind shouldBe BranchSyncBadgeKind.NOT_TRACKING
                matchingRemotes shouldContainExactly listOf("a/b/feature/demo")
            }
        }

        @Test
        fun `localBranchesMissingOnRemote - should ignore a malformed remote ref`() {
            // GIVEN
            val branch = local(name = "feature/demo")
            val malformed = remote(remoteName = "origin", branchName = "feature/demo").copy(remote = null)

            // WHEN
            val missing = localBranchesMissingOnRemote(refs = listOf(branch, malformed))

            // THEN
            missing shouldContainExactly setOf("feature/demo")
        }
    }

    @Nested
    inner class Messages {
        @Test
        fun `branch sync messages - should resolve every compact label and formatted tooltip`() {
            // WHEN / THEN
            assertSoftly {
                DiffyBundle.message("gitView.branch.sync.ahead", 3) shouldBe "↑3"
                DiffyBundle.message("gitView.branch.sync.behind", 2) shouldBe "↓2"
                DiffyBundle.message("gitView.branch.sync.diverged", 3, 2) shouldBe "↑3 ↓2"
                DiffyBundle.message("gitView.branch.sync.unpublished") shouldBe "↑*"
                DiffyBundle.message("gitView.branch.sync.localOnly") shouldBe "Local only"
                DiffyBundle.message("gitView.branch.sync.notTracking") shouldBe "Not tracking"
                DiffyBundle.message("gitView.branch.sync.noRemote") shouldBe "No remote"
                DiffyBundle.message("gitView.branch.sync.noUpstream") shouldBe "No upstream"
                DiffyBundle.message("gitView.branch.sync.unknown") shouldBe "Sync unknown"
                DiffyBundle.message("gitView.branch.sync.ahead.count", 1) shouldBe "1 commit ahead"
                DiffyBundle.message("gitView.branch.sync.ahead.count", 3) shouldBe "3 commits ahead"
                DiffyBundle.message("gitView.branch.sync.behind.count", 2) shouldBe "2 commits behind"
                DiffyBundle.message(
                    "gitView.branch.sync.diverged.tooltip",
                    "3 commits ahead",
                    "2 commits behind",
                    "origin/feature/demo"
                ) shouldBe "3 commits ahead, 2 commits behind origin/feature/demo"
                DiffyBundle.message(
                    "gitView.branch.sync.unpublished.tooltip",
                    "feature/demo"
                ) shouldBe "No upstream is configured for feature/demo, and no matching remote branch is known."
                DiffyBundle.message(
                    "gitView.branch.sync.notTracking.tooltip",
                    "feature/demo",
                    "origin/feature/demo"
                ) shouldBe "feature/demo has no upstream, but origin/feature/demo exists on the remote. " +
                    "Use Track in the branch menu to see ahead/behind."
                DiffyBundle.message("gitView.branch.sync.freshness") shouldBe
                    "Based on local remote-tracking refs; fetch to refresh."
            }
        }
    }
}