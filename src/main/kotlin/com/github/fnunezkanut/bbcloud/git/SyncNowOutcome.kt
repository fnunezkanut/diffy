package com.github.fnunezkanut.bbcloud.git

/** The result of "Sync now": merge the remote destination branch into the work tree branch and push it. */
sealed interface SyncNowOutcome {
    /** The merge commit (or fast-forward) was created and pushed to the remote source branch. */
    data class Pushed(val headRevision: String) : SyncNowOutcome

    /** HEAD already contains the remote destination tip; nothing was merged or pushed. */
    data object AlreadyUpToDate : SyncNowOutcome

    /** Nothing was changed because the work tree is not in a state that allows the sync. */
    data class NotReady(val reason: SyncNowBlockReason) : SyncNowOutcome

    /** The fetch of the source and destination branches failed; nothing was changed. */
    data object FetchFailed : SyncNowOutcome

    /** After the fetch, the latest destination conflicts with the branch; nothing was changed. */
    data object Conflicts : SyncNowOutcome

    /** `git merge-tree` could not decide (for example git older than 2.38); nothing was changed. */
    data object CheckFailed : SyncNowOutcome

    /** `git merge` failed; [aborted] says whether `git merge --abort` restored the work tree. */
    data class MergeFailed(val gitMessage: String?, val aborted: Boolean) : SyncNowOutcome

    /** The merge commit exists locally but the push failed; the local branch keeps the merge. */
    data class PushFailed(val gitMessage: String?) : SyncNowOutcome
}