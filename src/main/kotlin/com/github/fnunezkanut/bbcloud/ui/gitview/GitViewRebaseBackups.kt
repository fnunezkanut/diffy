package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.git.PrWorktreeBranchNaming
import com.github.fnunezkanut.bbcloud.git.RebaseBackupEntry
import com.github.fnunezkanut.bbcloud.git.view.GitStatusEntry

/** Why a rollback to a rebase backup is unavailable. [AVAILABLE] means it can run now. */
enum class RebaseBackupRollbackAvailability {
    AVAILABLE,
    BUSY,
    OPERATION_IN_PROGRESS,
    WRONG_CHECKOUT,
    UNCOMMITTED_CHANGES
}

/**
 * True while a Visual Git write that must not overlap another write runs. Squash, stash and rebase backup rollback use
 * it, so adding a new write only changes one place.
 */
fun visualGitWriteInProgress(state: GitViewUiState): Boolean {
    return state.squashInProgress || state.squashUndoInProgress || state.commitInProgress || state.pushInProgress ||
        state.pullInProgress || state.pruneInProgress || state.branchRenameInProgress ||
        state.branchCheckoutInProgress || state.branchCreationInProgress || state.branchDeletionInProgress ||
        state.remoteBranchDeletionInProgress || state.tagCreationInProgress || state.tagDeletionInProgress ||
        state.stashApplyInProgress || state.stashDeletionInProgress || state.stashInProgress ||
        state.stagingInProgress || state.worktreeAttachInProgress || state.worktreeDetachInProgress ||
        state.rebaseBackupRollbackInProgress
}

/**
 * Whether the work tree of [state] is the one a rollback of pull request [pullRequestId] may reset: its pull request
 * work tree, a checkout of the pull request alias, or a checkout of the pull request's source branch.
 */
fun rebaseBackupCheckoutMatches(state: GitViewUiState, pullRequestId: Long): Boolean {
    if (state.currentWorktree?.pullRequestId == pullRequestId) {
        return true
    }
    val branch = state.branchInfo
    if (branch == null || branch.isDetached || branch.head == null) {
        return false
    }
    if (PrWorktreeBranchNaming.isAliasFor(prNumber = pullRequestId, branchName = branch.head)) {
        return true
    }
    return state.rebaseBackupSourceBranches[pullRequestId] == branch.head
}

/** True when [entries] hold staged, unstaged, conflicted or submodule changes. Untracked files alone do not count. */
fun hasUncommittedTrackedChanges(entries: List<GitStatusEntry>): Boolean {
    return entries.any { entry -> !entry.isUntracked }
}

/**
 * The availability of "Rollback to this backup" for [entry], most specific blocker last. [operationState] comes from
 * the git repository in the pane, or from [GitViewUiState.operationState] in tests.
 */
fun rebaseBackupRollbackAvailability(
    state: GitViewUiState,
    entry: RebaseBackupEntry,
    operationState: GitOperationState = state.operationState
): RebaseBackupRollbackAvailability {
    return when {
        visualGitWriteInProgress(state = state) -> RebaseBackupRollbackAvailability.BUSY
        operationState != GitOperationState.NONE -> RebaseBackupRollbackAvailability.OPERATION_IN_PROGRESS
        !rebaseBackupCheckoutMatches(state = state, pullRequestId = entry.pullRequestId) -> RebaseBackupRollbackAvailability.WRONG_CHECKOUT
        hasUncommittedTrackedChanges(entries = state.statusEntries) -> RebaseBackupRollbackAvailability.UNCOMMITTED_CHANGES
        else -> RebaseBackupRollbackAvailability.AVAILABLE
    }
}

/** One confirmed rollback. [label] is the row text shown in progress and messages. */
data class RebaseBackupRollbackRequest(
    val pullRequestId: Long,
    val headRef: String,
    val headHash: String,
    val wipRef: String?,
    val wipHash: String?,
    val label: String
)

/** How far [GitViewViewModel.rollbackToRebaseBackup] got. */
sealed interface RebaseBackupRollbackOutcome {
    /** The backup ref no longer points at the commit the user selected. Nothing ran. */
    data object Changed : RebaseBackupRollbackOutcome

    /** The work tree gained tracked changes after the dialog. Nothing ran. */
    data object UncommittedChanges : RebaseBackupRollbackOutcome

    /** The current commit could not be saved, so the work tree was not touched. */
    data class SafetyBackupFailed(val message: String) : RebaseBackupRollbackOutcome

    /** `git reset --hard` failed. [safetyRef] keeps the previous commit. */
    data class ResetFailed(val message: String, val safetyRef: String) : RebaseBackupRollbackOutcome

    /** The branch was reset, but the backup's uncommitted changes did not apply. [wipRef] keeps them. */
    data class RolledBackWipFailed(val message: String, val safetyRef: String, val wipRef: String) : RebaseBackupRollbackOutcome

    /** The rollback finished. [safetyRef] keeps the commit the branch had before. */
    data class RolledBack(val safetyRef: String) : RebaseBackupRollbackOutcome
}

/**
 * The row text of [entry]: `PR #<id> · <date>`, plus a marker when it holds uncommitted tracked changes. [label] and
 * [labelWithWip] are injectable so tests need no bundle.
 */
fun rebaseBackupLabel(
    entry: RebaseBackupEntry,
    formattedDate: String,
    label: (Long, String) -> String = { id, date -> DiffyBundle.message("gitView.sidebar.rebaseBackup.label", id, date) },
    labelWithWip: (Long, String) -> String = { id, date ->
        DiffyBundle.message("gitView.sidebar.rebaseBackup.labelWithWip", id, date)
    }
): String {
    return if (entry.wipRef == null) {
        label(entry.pullRequestId, formattedDate)
    } else {
        labelWithWip(entry.pullRequestId, formattedDate)
    }
}

/** The text `gitView.sidebar.rebaseBackup.*` show for [entry], for tests and previews. */
fun rebaseBackupFilterText(entry: RebaseBackupEntry): String {
    return "PR #${entry.pullRequestId}"
}