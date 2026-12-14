package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.view.GitLogCommit
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefKind
import com.github.fnunezkanut.bbcloud.git.view.isValidTagName

/** Which Visual Git row a tag is created from. */
enum class GitTagTargetKind {
    COMMIT,
    LOCAL_BRANCH
}

/**
 * The immutable commit captured when the user opens Create Tag. [label] is the short hash for a commit row and the
 * branch name for a local branch row; [subject] is looked up from the loaded history when available.
 */
data class GitTagTarget(val kind: GitTagTargetKind, val commitHash: String, val label: String, val shortHash: String, val subject: String?)

/** One confirmed tag creation. [remote] is null only when [pushAllTags] is false. */
data class TagCreationRequest(val name: String, val target: GitTagTarget, val remote: String?, val pushAllTags: Boolean)

/** Why the typed tag name cannot be used. */
enum class TagNameProblem {
    BLANK,
    INVALID,
    ALREADY_EXISTS
}

/** The problem with [name], or null when it can be created as a new local tag. */
fun tagNameProblem(name: String, existingTagNames: Set<String>): TagNameProblem? {
    if (name.isBlank()) {
        return TagNameProblem.BLANK
    }
    if (!isValidTagName(name = name)) {
        return TagNameProblem.INVALID
    }
    if (name in existingTagNames) {
        return TagNameProblem.ALREADY_EXISTS
    }
    return null
}

/** A commit-row target. The full hash is captured so later history changes cannot move the tag. */
fun commitTagTarget(commit: GitLogCommit): GitTagTarget {
    return GitTagTarget(
        kind = GitTagTargetKind.COMMIT,
        commitHash = commit.hash,
        label = commit.shortHash,
        shortHash = commit.shortHash,
        subject = commit.subject
    )
}

/**
 * A local-branch target. The full hash is captured now rather than resolving the branch again after the dialog closes,
 * so a concurrent fetch cannot tag a different commit from the one the user selected.
 */
fun branchTagTarget(ref: GitRefEntry, commits: List<GitLogCommit>): GitTagTarget {
    return GitTagTarget(
        kind = GitTagTargetKind.LOCAL_BRANCH,
        commitHash = ref.targetHash,
        label = ref.shortName,
        shortHash = ref.targetHash.take(GitLogCommit.SHORT_HASH_LENGTH),
        subject = commits.firstOrNull { commit -> commit.hash == ref.targetHash }?.subject
    )
}

/**
 * True when Create Tag may run: the repository is idle and no other tag operation is in progress. Both menus, the
 * dialog opener and the view model use this rule so a stale callback cannot bypass it.
 */
fun tagCreationAvailable(state: GitViewUiState): Boolean {
    if (state.tagCreationInProgress) {
        return false
    }
    return state.operationState == GitOperationState.NONE
}

/** The existing local tag names, used for immediate duplicate feedback in the dialog. */
fun localTagNames(refs: List<GitRefEntry>): Set<String> {
    return refs.asSequence()
        .filter { ref -> ref.kind == GitRefKind.TAG }
        .map { ref -> ref.shortName }
        .toSet()
}