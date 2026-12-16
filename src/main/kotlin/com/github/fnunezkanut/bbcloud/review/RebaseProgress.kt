package com.github.fnunezkanut.bbcloud.review

/**
 * How far the work tree is through a rebase, so the yellow bar can say that a rebase is underway without offering
 * to start another one. It is derived from git only, so it survives an IDE restart and also covers manual rebases.
 */
enum class RebaseProgress {
    /** No rebase is known: the work tree is not rebasing, its branch is not waiting to be pushed and no push is waiting to be counted. */
    None,

    /** Git reports `Repository.State.REBASING`: a rebase is running in the work tree right now. */
    Rebasing,

    /**
     * The work tree HEAD contains the remote destination tip but `origin/<source>` does not: the branch was rebased
     * (or the destination was merged) locally and has not been pushed yet.
     */
    AwaitingPush,

    /**
     * `origin/<source>` moved to a commit that contains the remote destination tip, and Bitbucket is expected to
     * count the commits behind again. Ends after a timeout, or when the bar hides.
     */
    AwaitingBitbucket
}

/**
 * What the tips of the work tree prove about a rebase.
 *
 * @param headHasDestination whether the work tree HEAD is the remote destination tip or descends from it.
 * @param remoteSourceHasDestination whether `origin/<source>` is the remote destination tip or descends from it.
 */
data class RebaseAncestry(val headHasDestination: Boolean, val remoteSourceHasDestination: Boolean) {
    /** The branch was rebased locally and the result is not on `origin/<source>` yet. */
    val isRebasedLocally: Boolean
        get() {
            return headHasDestination && !remoteSourceHasDestination
        }
}

/**
 * Resolves the progress of a rebase. [RebaseProgress.Rebasing] wins over [RebaseProgress.AwaitingPush], which wins
 * over [RebaseProgress.AwaitingBitbucket].
 */
internal fun rebaseProgressOf(isRebasing: Boolean, isRebasedLocally: Boolean, isAwaitingBitbucket: Boolean): RebaseProgress {
    if (isRebasing) {
        return RebaseProgress.Rebasing
    }
    if (isRebasedLocally) {
        return RebaseProgress.AwaitingPush
    }
    if (isAwaitingBitbucket) {
        return RebaseProgress.AwaitingBitbucket
    }
    return RebaseProgress.None
}

/**
 * Compares the work tree HEAD and `origin/<source>` with `origin/<destination>`. Returns null when any of the three
 * revisions is unknown, so a work tree that cannot prove a rebase reports nothing.
 *
 * [isAncestor] runs `git merge-base --is-ancestor <ancestorRevision> <descendantRevision>` and must not be called on
 * the EDT.
 */
internal fun rebaseAncestryOf(tips: ObservedBranchTips, isAncestor: (ancestorRevision: String, descendantRevision: String) -> Boolean): RebaseAncestry? {
    val head = tips.headRevision
    val remoteSource = tips.sourceRemote
    val destination = tips.destinationRemote
    if (head.isNullOrBlank() || remoteSource.isNullOrBlank() || destination.isNullOrBlank()) {
        return null
    }
    if (head.equals(remoteSource, ignoreCase = true)) {
        val hasDestination = hasCommit(ancestor = destination, descendant = head, isAncestor = isAncestor)
        return RebaseAncestry(headHasDestination = hasDestination, remoteSourceHasDestination = hasDestination)
    }
    return RebaseAncestry(
        headHasDestination = hasCommit(ancestor = destination, descendant = head, isAncestor = isAncestor),
        remoteSourceHasDestination = hasCommit(ancestor = destination, descendant = remoteSource, isAncestor = isAncestor)
    )
}

/** Whether [descendant] is [ancestor] or descends from it. */
private fun hasCommit(ancestor: String, descendant: String, isAncestor: (ancestorRevision: String, descendantRevision: String) -> Boolean): Boolean {
    if (ancestor.equals(descendant, ignoreCase = true)) {
        return true
    }
    return isAncestor(ancestor, descendant)
}