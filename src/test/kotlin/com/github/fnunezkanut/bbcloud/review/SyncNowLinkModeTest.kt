package com.github.fnunezkanut.bbcloud.review

import com.github.fnunezkanut.bbcloud.git.LocalBranchState
import com.github.fnunezkanut.bbcloud.git.MergeConflictCheckResult
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class SyncNowLinkModeTest {
    private fun localState(
        sourceBranch: String = "feature/foo",
        headRevision: String = "head",
        remoteSourceRevision: String = "head",
        commitsAheadOfRemote: Int = 0,
        uncommittedPaths: Set<String> = emptySet()
    ): LocalBranchState {
        return LocalBranchState(
            remoteName = "origin",
            sourceBranch = sourceBranch,
            headRevision = headRevision,
            localSourceRevision = headRevision,
            remoteSourceRevision = remoteSourceRevision,
            headDescendsFromLocalSource = true,
            commitsAheadOfRemote = commitsAheadOfRemote,
            unpushedPaths = emptySet(),
            uncommittedPaths = uncommittedPaths
        )
    }

    private fun linkMode(
        phase: SyncNowPhase = SyncNowPhase.Idle,
        mergeability: MergeConflictCheckResult = MergeConflictCheckResult.Clean,
        rebaseProgress: RebaseProgress = RebaseProgress.None,
        isRedBarVisible: Boolean = false,
        localBranchState: LocalBranchState? = localState(),
        sourceBranch: String = "feature/foo"
    ): SyncNowLinkMode {
        return syncNowLinkModeOf(
            phase = phase,
            mergeability = mergeability,
            rebaseProgress = rebaseProgress,
            isRedBarVisible = isRedBarVisible,
            localBranchState = localBranchState,
            sourceBranch = sourceBranch
        )
    }

    @Nested
    inner class LinkVisibility {
        @Test
        fun `syncNowLinkModeOf - should offer the link for a proven clean and up-to-date work tree`() {
            // GIVEN
            val state = localState()

            // WHEN
            val result = linkMode(localBranchState = state)

            // THEN
            result shouldBe SyncNowLinkMode.Link
        }

        @Test
        fun `syncNowLinkModeOf - should hide the link for conflicts`() {
            // GIVEN
            val mergeability = MergeConflictCheckResult.Conflicts

            // WHEN
            val result = linkMode(mergeability = mergeability)

            // THEN
            result shouldBe SyncNowLinkMode.Hidden
        }

        @Test
        fun `syncNowLinkModeOf - should hide the link while the merge is unknown`() {
            // GIVEN
            val mergeability = MergeConflictCheckResult.Unknown

            // WHEN
            val result = linkMode(mergeability = mergeability)

            // THEN
            result shouldBe SyncNowLinkMode.Hidden
        }

        @Test
        fun `syncNowLinkModeOf - should hide the link with uncommitted paths`() {
            // GIVEN
            val state = localState(uncommittedPaths = setOf("file.txt"))

            // WHEN
            val result = linkMode(localBranchState = state)

            // THEN
            result shouldBe SyncNowLinkMode.Hidden
        }

        @Test
        fun `syncNowLinkModeOf - should hide the link with unpushed commits`() {
            // GIVEN
            val state = localState(commitsAheadOfRemote = 1)

            // WHEN
            val result = linkMode(localBranchState = state)

            // THEN
            result shouldBe SyncNowLinkMode.Hidden
        }

        @Test
        fun `syncNowLinkModeOf - should hide the link when head differs from the remote source`() {
            // GIVEN
            val state = localState(headRevision = "local", remoteSourceRevision = "remote")

            // WHEN
            val result = linkMode(localBranchState = state)

            // THEN
            result shouldBe SyncNowLinkMode.Hidden
        }

        @Test
        fun `syncNowLinkModeOf - should hide the link when the local state belongs to another branch`() {
            // GIVEN
            val state = localState(sourceBranch = "feature/bar")

            // WHEN
            val result = linkMode(localBranchState = state)

            // THEN
            result shouldBe SyncNowLinkMode.Hidden
        }

        @Test
        fun `syncNowLinkModeOf - should hide the link without local branch state`() {
            // GIVEN
            val state: LocalBranchState? = null

            // WHEN
            val result = linkMode(localBranchState = state)

            // THEN
            result shouldBe SyncNowLinkMode.Hidden
        }

        @Test
        fun `syncNowLinkModeOf - should hide the link while the red bar is visible`() {
            // GIVEN
            val isRedBarVisible = true

            // WHEN
            val result = linkMode(isRedBarVisible = isRedBarVisible)

            // THEN
            result shouldBe SyncNowLinkMode.Hidden
        }

        @Test
        fun `syncNowLinkModeOf - should hide the link while any rebase progress is known`() {
            // GIVEN
            val progresses = RebaseProgress.entries.filter { progress -> progress != RebaseProgress.None }

            // WHEN
            val results = progresses.map { progress -> linkMode(rebaseProgress = progress) }

            // THEN
            results shouldBe List(progresses.size) { SyncNowLinkMode.Hidden }
        }
    }

    @Nested
    inner class SyncProgress {
        @Test
        fun `syncNowLinkModeOf - should show in progress while the sync runs`() {
            // GIVEN
            val state = localState(uncommittedPaths = setOf("file.txt"))

            // WHEN
            val result = linkMode(
                phase = SyncNowPhase.Running,
                mergeability = MergeConflictCheckResult.Conflicts,
                rebaseProgress = RebaseProgress.Rebasing,
                isRedBarVisible = true,
                localBranchState = state
            )

            // THEN
            result shouldBe SyncNowLinkMode.InProgress
        }

        @Test
        fun `syncNowLinkModeOf - should await Bitbucket after the push even when rebase progress is known`() {
            // GIVEN
            val rebaseProgress = RebaseProgress.AwaitingBitbucket

            // WHEN
            val result = linkMode(
                phase = SyncNowPhase.Synced,
                rebaseProgress = rebaseProgress,
                isRedBarVisible = true
            )

            // THEN
            result shouldBe SyncNowLinkMode.AwaitingBitbucket
        }
    }

    @Test
    fun `rebaseLinkModeOf - should hide while a sync is active even when the work tree awaits push`() {
        // GIVEN
        val rebaseProgress = RebaseProgress.AwaitingPush
        val isSyncActive = true

        // WHEN
        val result = rebaseLinkModeOf(
            isAirAvailable = true,
            isRedBarVisible = false,
            rebaseProgress = rebaseProgress,
            isSyncActive = isSyncActive
        )

        // THEN
        assertSoftly {
            result shouldBe RebaseLinkMode.Hidden
            rebaseLinkModeOf(
                isAirAvailable = true,
                isRedBarVisible = false,
                rebaseProgress = rebaseProgress,
                isSyncActive = false
            ) shouldBe RebaseLinkMode.AwaitingPush
        }
    }
}