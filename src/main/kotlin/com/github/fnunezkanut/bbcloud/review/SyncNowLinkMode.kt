package com.github.fnunezkanut.bbcloud.review

import com.github.fnunezkanut.bbcloud.git.LocalBranchState
import com.github.fnunezkanut.bbcloud.git.MergeConflictCheckResult

/** What the "Sync now" slot after the message of the yellow bar shows. */
enum class SyncNowLinkMode {
    /** Nothing: the merge is not proven clean or the work tree is not ready. */
    Hidden,

    /** The clickable "Sync now" link with the sync icon. */
    Link,

    /** The plain text "Sync in progress" while the merge and push run. */
    InProgress,

    /** The plain text "Sync in progress" after the push, while Bitbucket counts the commits again. */
    AwaitingBitbucket
}

/**
 * Decides the "Sync now" slot.
 *
 * A running sync keeps its text even while the red bar is visible or a rebase progress is known. Outside a sync, the
 * link needs a clean work tree at the remote source tip, no known rebase, no red bar and a proven conflict-free merge.
 */
internal fun syncNowLinkModeOf(
    phase: SyncNowPhase,
    mergeability: MergeConflictCheckResult,
    rebaseProgress: RebaseProgress,
    isRedBarVisible: Boolean,
    localBranchState: LocalBranchState?,
    sourceBranch: String
): SyncNowLinkMode {
    return when {
        phase == SyncNowPhase.Running -> SyncNowLinkMode.InProgress
        phase == SyncNowPhase.Synced -> SyncNowLinkMode.AwaitingBitbucket
        rebaseProgress != RebaseProgress.None -> SyncNowLinkMode.Hidden
        isRedBarVisible -> SyncNowLinkMode.Hidden
        localBranchState == null -> SyncNowLinkMode.Hidden
        localBranchState.sourceBranch != sourceBranch -> SyncNowLinkMode.Hidden
        localBranchState.uncommittedPaths.isNotEmpty() -> SyncNowLinkMode.Hidden
        localBranchState.commitsAheadOfRemote != 0 -> SyncNowLinkMode.Hidden
        !localBranchState.headRevision.equals(localBranchState.remoteSourceRevision, ignoreCase = true) -> SyncNowLinkMode.Hidden
        mergeability != MergeConflictCheckResult.Clean -> SyncNowLinkMode.Hidden
        else -> SyncNowLinkMode.Link
    }
}