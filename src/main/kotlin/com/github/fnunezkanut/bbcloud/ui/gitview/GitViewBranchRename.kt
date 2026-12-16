package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestState
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestSummary
import com.github.fnunezkanut.bbcloud.git.MainBranchChooser
import com.github.fnunezkanut.bbcloud.git.view.BranchWorktreeState
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefKind
import com.github.fnunezkanut.bbcloud.git.view.isValidBranchName

/** The remote part of a rename: [oldBranch] on [remote] becomes [newBranch]. */
data class RemoteBranchRename(val remote: String, val oldBranch: String, val newBranch: String) {
    val oldLabel: String
        get() {
            return "$remote/$oldBranch"
        }

    val newLabel: String
        get() {
            return "$remote/$newBranch"
        }
}

/**
 * One confirmed rename. [remoteRename] is null when only the local branch is renamed. [wasHead] is `ref.isHead` when
 * the dialog opened.
 */
data class BranchRenameRequest(val oldName: String, val newName: String, val remoteRename: RemoteBranchRename?, val wasHead: Boolean)

/** Why the new branch name cannot be used. */
enum class BranchRenameProblem {
    BLANK,
    UNCHANGED,
    INVALID,

    /** The new name is `main` or `master` (clarification round 3, answer 1a). */
    MAIN_BRANCH_NAME,
    ALREADY_EXISTS,

    /** The target remote already has a branch with the new name and the remote rename is selected. */
    REMOTE_EXISTS
}

/**
 * The problem with renaming [oldName] to [newName], or null when it can be renamed. [existingLocalNames] are local
 * short names. A case-insensitive file system also refuses a case-only change of the old name, because git cannot
 * represent it there (clarification 5a). [remoteBranchesOnTarget] is non-null only while the remote rename is selected.
 */
fun branchRenameProblem(
    oldName: String,
    newName: String,
    existingLocalNames: Set<String>,
    caseSensitiveFileSystem: Boolean,
    remoteBranchesOnTarget: Set<String>?
): BranchRenameProblem? {
    if (newName.isBlank()) {
        return BranchRenameProblem.BLANK
    }
    if (newName == oldName) {
        return BranchRenameProblem.UNCHANGED
    }
    if (!isValidBranchName(name = newName)) {
        return BranchRenameProblem.INVALID
    }
    if (MainBranchChooser.isMainBranchName(branchName = newName)) {
        return BranchRenameProblem.MAIN_BRANCH_NAME
    }
    val otherLocalNames = existingLocalNames - oldName
    val localCollision = if (caseSensitiveFileSystem) {
        newName in otherLocalNames
    } else {
        newName.equals(other = oldName, ignoreCase = true) ||
            otherLocalNames.any { existing -> existing.equals(other = newName, ignoreCase = true) }
    }
    if (localCollision) {
        return BranchRenameProblem.ALREADY_EXISTS
    }
    if (remoteBranchesOnTarget != null && newName in remoteBranchesOnTarget) {
        return BranchRenameProblem.REMOTE_EXISTS
    }
    return null
}

/**
 * The branch parts of the remote-tracking refs on [remote], for example `feature-x` for
 * `refs/remotes/origin/feature-x`. The remote name may itself contain `/`.
 */
fun remoteBranchNamesOn(remote: String, refs: List<GitRefEntry>): Set<String> {
    return refs.asSequence()
        .filter { ref -> ref.kind == GitRefKind.REMOTE && ref.remote == remote }
        .mapNotNull { ref ->
            ref.shortName.removePrefix("$remote/").takeIf { branch -> branch != ref.shortName }
        }
        .toSet()
}

/**
 * The remote branch the Rename Branch dialog offers to rename: the live, listed upstream of [ref], unless that
 * upstream is `main` or `master` (clarification round 2, answer 8).
 */
fun renameRemoteSource(ref: GitRefEntry, refs: List<GitRefEntry>): RemoteBranchTarget? {
    val target = remoteBranchToDelete(ref = ref, refs = refs) ?: return null
    if (MainBranchChooser.isMainBranchName(branchName = target.branch)) {
        return null
    }
    return target
}

/**
 * True when the sidebar offers Rename Branch for [ref]: a local branch other than `main` or `master`. The main
 * branches never show the item (clarification round 2, answer 8; round 3, answer 2b).
 */
fun renameOffered(ref: GitRefEntry): Boolean {
    return ref.kind == GitRefKind.LOCAL && !MainBranchChooser.isMainBranchName(branchName = ref.shortName)
}

/**
 * True when the Rename Branch action can run for [ref]: it is offered, no git operation or conflicting branch write
 * runs, and the branch is not checked out by a Diffy pull request work tree.
 */
fun localBranchRenameEnabled(ref: GitRefEntry, state: GitViewUiState): Boolean {
    if (!renameOffered(ref = ref)) {
        return false
    }
    if (state.operationState != GitOperationState.NONE) {
        return false
    }
    if (state.branchRenameInProgress ||
        state.branchDeletionInProgress ||
        state.remoteBranchDeletionInProgress ||
        state.branchCreationInProgress ||
        state.branchCheckoutInProgress ||
        state.worktreeAttachInProgress ||
        state.worktreeDetachInProgress ||
        state.pushInProgress
    ) {
        return false
    }
    return !branchHeldByPullRequestWorktree(ref = ref, state = state)
}

/**
 * True when [ref] is checked out by a Diffy pull request work tree, either elsewhere or as this window's HEAD.
 * [com.github.fnunezkanut.bbcloud.review.WorktreePullRequestHeadMembership.isBranchMatching] explains why pull request
 * work tree branches must not be renamed under the work tree.
 */
internal fun branchHeldByPullRequestWorktree(ref: GitRefEntry, state: GitViewUiState): Boolean {
    if (ref.isHead && state.currentWorktree?.pullRequestId != null) {
        return true
    }
    return when (val branchState = state.branchWorktreeStates[ref.shortName]) {
        is BranchWorktreeState.LockedByOtherWorktree -> {
            branchState.worktrees.any { location -> location.pullRequestId != null }
        }
        is BranchWorktreeState.CheckedOutHereAndElsewhere -> {
            branchState.others.any { location -> location.pullRequestId != null }
        }
        BranchWorktreeState.CheckedOutHereOnly, BranchWorktreeState.NotCheckedOut, null -> {
            false
        }
    }
}

/** What the Rename Branch dialog knows about open pull requests whose source is the old remote branch. */
sealed interface RenamePullRequestCheck {
    data object Checking : RenamePullRequestCheck

    /** The remote is not the repository's Bitbucket remote, so nothing can be checked. */
    data object NotApplicable : RenamePullRequestCheck

    data object NoneOpen : RenamePullRequestCheck

    data class Open(val pullRequests: List<SidebarPullRequest>) : RenamePullRequestCheck

    /** The plugin is not configured, or Bitbucket could not be asked. */
    data object Unavailable : RenamePullRequestCheck
}

/** The default of the remote rename checkbox after [check] has finished. */
fun remoteRenameDefault(check: RenamePullRequestCheck): Boolean {
    return check is RenamePullRequestCheck.NotApplicable || check is RenamePullRequestCheck.NoneOpen
}

/** False only while the pull request check runs; the user can change the choice after every finished check. */
fun remoteRenameSelectable(check: RenamePullRequestCheck): Boolean {
    return check !is RenamePullRequestCheck.Checking
}

/**
 * The open pull requests in [summaries] whose source is exactly [sourceBranch], newest updated first, using the same
 * mapping and ordering as the Pull Requests sidebar section.
 */
fun openPullRequestsFromBranch(summaries: List<PullRequestSummary>, sourceBranch: String): List<SidebarPullRequest> {
    val matching = summaries.filter { summary ->
        summary.state == PullRequestState.Open && summary.sourceBranch == sourceBranch
    }
    return openSidebarPullRequests(summaries = matching)
}

/** The first [limit] warning labels; the dialog adds an "and N more" line itself. */
fun renamePullRequestWarningLabels(pullRequests: List<SidebarPullRequest>, limit: Int = 3): List<String> {
    return pullRequests.take(limit).map { pullRequest -> sidebarPullRequestLabel(pullRequest = pullRequest) }
}