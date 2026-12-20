package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefKind
import com.github.fnunezkanut.bbcloud.git.view.isValidBranchName

/** One confirmed branch creation. [startPoint] is a commit-ish: `HEAD`, a full ref name or a user-typed expression. */
data class BranchCreationRequest(val name: String, val startPoint: String, val checkout: Boolean)

/** Why the typed branch name cannot be used. */
enum class BranchNameProblem {
    BLANK,
    INVALID,
    ALREADY_EXISTS,
    REMOTE_EXISTS
}

/**
 * The branch part of every remote-tracking ref, for example `feature-x` for `refs/remotes/origin/feature-x`. A local
 * branch may not reuse one of these names (clarification 7c).
 */
fun remoteBranchNames(refs: List<GitRefEntry>): Set<String> {
    return refs.asSequence()
        .filter { ref -> ref.kind == GitRefKind.REMOTE }
        .mapNotNull { ref ->
            val remote = ref.remote ?: return@mapNotNull null
            ref.shortName.removePrefix("$remote/").takeIf { branch -> branch != ref.shortName }
        }
        .toSet()
}

/**
 * The problem with [name], or null when it can be created. [existingLocalNames] are local short names and
 * [existingRemoteBranchNames] are branch parts from [remoteBranchNames]; local collisions win over remote ones.
 */
fun branchNameProblem(name: String, existingLocalNames: Set<String>, existingRemoteBranchNames: Set<String>): BranchNameProblem? {
    if (name.isBlank()) {
        return BranchNameProblem.BLANK
    }
    if (!isValidBranchName(name = name)) {
        return BranchNameProblem.INVALID
    }
    if (name in existingLocalNames) {
        return BranchNameProblem.ALREADY_EXISTS
    }
    if (name in existingRemoteBranchNames) {
        return BranchNameProblem.REMOTE_EXISTS
    }
    return null
}

/** The start point of a branch created from the local branch [ref]: its full ref, so git uses the branch's current tip. */
fun localBranchStartPoint(ref: GitRefEntry): String {
    return ref.fullName
}

/**
 * True when the New Branch action can run: no merge/rebase/cherry-pick/revert is in progress and the repository has a
 * commit to branch from (an initial repository has none). Clarification 4b disables the whole action during an
 * operation, not just the checkout option.
 */
fun branchCreationAvailable(state: GitViewUiState): Boolean {
    if (state.operationState != GitOperationState.NONE) {
        return false
    }
    if (state.squashInProgress || state.squashUndoInProgress) {
        return false
    }
    if (state.branchInfo?.isInitial == true) {
        return false
    }
    return state.branchInfo?.headHash != null || state.refs.any { ref -> ref.kind == GitRefKind.LOCAL }
}

/** Why the Branch button is disabled, or null when it is enabled. */
fun branchDisabledTooltip(state: GitViewUiState): String? {
    if (branchCreationAvailable(state = state)) {
        return null
    }
    if (state.operationState != GitOperationState.NONE) {
        return DiffyBundle.message("gitView.toolbar.branch.tooltip.operationInProgress")
    }
    return DiffyBundle.message("gitView.toolbar.branch.tooltip.unavailable")
}