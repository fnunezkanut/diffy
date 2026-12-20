package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.git.view.GitFetchRemoteSelector
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefKind

/**
 * The remote branch the Visual Git Pull button pulls into the current local branch. [tracked] is false when the
 * upstream is not configured but a same-named branch exists on the remote.
 */
data class GitViewPullTarget(val remote: String, val remoteBranch: String, val localBranch: String, val tracked: Boolean)

/** Why the Visual Git Pull button opens the IntelliJ Pull dialog instead of pulling directly. */
enum class GitViewPullAskReason {
    OPERATION_IN_PROGRESS,
    NO_CURRENT_BRANCH,
    NO_REMOTE,
    UPSTREAM_GONE,
    UPSTREAM_UNKNOWN,
    AMBIGUOUS_REMOTE,
    NO_REMOTE_BRANCH
}

/** What the Visual Git Pull button does for the current repository state. */
sealed interface GitViewPullDecision {
    data class Pull(val target: GitViewPullTarget) : GitViewPullDecision

    data class AskUser(val reason: GitViewPullAskReason) : GitViewPullDecision

    data object Busy : GitViewPullDecision
}

/**
 * Decides whether a pull has one clear target. It is pure so it can be unit-tested without the platform; the button
 * falls back to the IntelliJ Pull dialog for every [GitViewPullDecision.AskUser] case.
 */
fun pullDecision(state: GitViewUiState): GitViewPullDecision {
    if (state.pullInProgress || state.pushInProgress) {
        return GitViewPullDecision.Busy
    }
    if (state.operationState != GitOperationState.NONE) {
        return GitViewPullDecision.AskUser(reason = GitViewPullAskReason.OPERATION_IN_PROGRESS)
    }
    val current = state.refs.firstOrNull { ref -> ref.kind == GitRefKind.LOCAL && ref.isHead }
    if (current == null || state.branchInfo?.isDetached == true) {
        return GitViewPullDecision.AskUser(reason = GitViewPullAskReason.NO_CURRENT_BRANCH)
    }
    if (state.remoteNames.isEmpty()) {
        return GitViewPullDecision.AskUser(reason = GitViewPullAskReason.NO_REMOTE)
    }
    val tracked = trackedTarget(current = current, remoteNames = state.remoteNames)
    if (tracked != null) {
        return GitViewPullDecision.Pull(target = tracked)
    }
    if (current.upstreamGone) {
        return GitViewPullDecision.AskUser(reason = GitViewPullAskReason.UPSTREAM_GONE)
    }
    if (current.upstream != null) {
        return GitViewPullDecision.AskUser(reason = GitViewPullAskReason.UPSTREAM_UNKNOWN)
    }
    return sameNameDecision(current = current, state = state)
}

private fun trackedTarget(current: GitRefEntry, remoteNames: List<String>): GitViewPullTarget? {
    val remote = current.upstreamRemote
    val remoteBranch = current.upstreamBranch
    if (remote == null || remoteBranch == null || current.upstreamGone || remote !in remoteNames) {
        return null
    }
    return GitViewPullTarget(
        remote = remote,
        remoteBranch = remoteBranch,
        localBranch = current.shortName,
        tracked = true
    )
}

private fun sameNameDecision(current: GitRefEntry, state: GitViewUiState): GitViewPullDecision {
    if (state.remoteNames.size > 1 && "origin" !in state.remoteNames) {
        return GitViewPullDecision.AskUser(reason = GitViewPullAskReason.AMBIGUOUS_REMOTE)
    }
    val remote = GitFetchRemoteSelector.select(remoteNames = state.remoteNames) ?: return GitViewPullDecision.AskUser(
        reason = GitViewPullAskReason.NO_REMOTE
    )
    val remoteRef = "$remote/${current.shortName}"
    val exists = state.refs.any { ref -> ref.kind == GitRefKind.REMOTE && ref.remote == remote && ref.shortName == remoteRef }
    if (!exists) {
        return GitViewPullDecision.AskUser(reason = GitViewPullAskReason.NO_REMOTE_BRANCH)
    }
    return GitViewPullDecision.Pull(
        target = GitViewPullTarget(
            remote = remote,
            remoteBranch = current.shortName,
            localBranch = current.shortName,
            tracked = false
        )
    )
}

/** The toolbar tooltip for the current decision; the pull itself stays a pure data-source call. */
fun pullTooltip(state: GitViewUiState): String? {
    return when (val decision = pullDecision(state = state)) {
        is GitViewPullDecision.Pull -> {
            DiffyBundle.message(
                "gitView.toolbar.pull.tooltip.target",
                "${decision.target.remote}/${decision.target.remoteBranch}",
                decision.target.localBranch
            )
        }
        is GitViewPullDecision.AskUser -> {
            DiffyBundle.message("gitView.toolbar.pull.tooltip.choose")
        }
        GitViewPullDecision.Busy -> {
            DiffyBundle.message("gitView.toolbar.pull.tooltip.busy")
        }
    }
}