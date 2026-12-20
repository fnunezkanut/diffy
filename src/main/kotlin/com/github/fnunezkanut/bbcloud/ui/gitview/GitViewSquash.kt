package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.git.MainBranchChooser
import com.github.fnunezkanut.bbcloud.git.view.GitLogCommit
import com.github.fnunezkanut.bbcloud.git.view.GitRefKind

/** Why the Squash button or menu item is unavailable. */
enum class SquashBlocker {
    BUSY,
    OPERATION_IN_PROGRESS,
    DETACHED_HEAD,
    NOT_ON_CURRENT_BRANCH,
    NOT_CONTIGUOUS,
    MERGE_COMMIT,
    ROOT_COMMIT,
    HISTORY_NOT_LOADED,
    TOO_MANY_DESCENDANTS
}

/** The validated selection: [commits] newest first, [descendants] between it and [tipHash], newest first. */
data class SquashPlan(val branch: String, val tipHash: String, val baseHash: String, val commits: List<GitLogCommit>, val descendants: List<GitLogCommit>) {
    val newest: GitLogCommit
        get() = commits.first()

    val oldest: GitLogCommit
        get() = commits.last()
}

/** Whether Squash is shown for the current selection, and when it is, why it is dimmed or its plan. */
sealed interface SquashAvailability {
    data object Hidden : SquashAvailability

    data class Blocked(val blocker: SquashBlocker) : SquashAvailability

    data class Ready(val plan: SquashPlan) : SquashAvailability
}

/** One ref that contains the oldest selected commit. [targetHash] is the peeled commit of an annotated tag. */
data class SquashContainingRef(val fullName: String, val targetHash: String, val annotatedTag: Boolean)

/**
 * What else contains the selected commits. [upstream] is null without a usable upstream or for a pull request alias;
 * [blockingRefs] are the trunk or protected branches that already contain them.
 */
data class SquashRefImpact(
    val upstream: PushTarget?,
    val upstreamContainsCommits: Boolean,
    val blockingRefs: List<String>,
    val otherRemoteBranches: List<String>,
    val otherLocalBranches: List<String>,
    val movableTags: List<String>,
    val keptTags: List<String>,
    val otherTags: List<String>
) {
    val blocked: Boolean
        get() = blockingRefs.isNotEmpty()
}

/** The confirmed squash. [forcePush] is null for a local-only squash; [moveTags] are lightweight tag names. */
data class SquashRequest(val plan: SquashPlan, val message: String, val forcePush: PushTarget?, val moveTags: List<String>)

/** What the Squash dialog shows below the message: loaded asynchronously when it opens. */
sealed interface SquashPreparation {
    data class Loaded(val message: String, val impact: SquashRefImpact) : SquashPreparation

    data class Failed(val message: String) : SquashPreparation
}

/** One ref the squash moved, so Undo can move it back with a compare-and-swap on [newHash]. */
data class SquashMovedRef(val fullName: String, val oldHash: String, val newHash: String)

/**
 * Everything Undo squash needs. [pushedTo] and the pushed hashes are set only when the force push was accepted;
 * [bannerText] is the message this undo belongs to.
 */
data class SquashUndo(
    val branch: String,
    val previousTipHash: String,
    val newTipHash: String,
    val movedTags: List<SquashMovedRef>,
    val pushedTo: PushTarget?,
    val pushedHash: String?,
    val previousRemoteHash: String?,
    val bannerText: String
)

const val SQUASH_MAX_DESCENDANTS = 200

/**
 * Whether the current selection can be squashed, and when it can, the validated [SquashPlan]. The selection must be
 * one contiguous run of the current branch's first-parent history.
 */
fun squashAvailability(state: GitViewUiState): SquashAvailability {
    val selected = selectedCommits(state = state)
    if (selected.size < 2) {
        return SquashAvailability.Hidden
    }
    if (visualGitWriteInProgress(state = state)) {
        return SquashAvailability.Blocked(blocker = SquashBlocker.BUSY)
    }
    if (state.operationState != GitOperationState.NONE) {
        return SquashAvailability.Blocked(blocker = SquashBlocker.OPERATION_IN_PROGRESS)
    }
    val branchInfo = state.branchInfo
    val head = branchInfo?.head
    val headHash = branchInfo?.headHash
    if (branchInfo == null || branchInfo.isDetached || head == null || headHash == null || branchInfo.isInitial) {
        return SquashAvailability.Blocked(blocker = SquashBlocker.DETACHED_HEAD)
    }
    val selectedHashes = selected.map { commit -> commit.hash }.toSet()
    val byHash = state.commits.associateBy { commit -> commit.hash }
    val path = mutableListOf<GitLogCommit>()
    var currentHash: String? = headHash
    while (currentHash != null) {
        val commit = byHash[currentHash] ?: break
        path += commit
        if (selectedHashes.all { hash -> path.any { entry -> entry.hash == hash } }) {
            break
        }
        currentHash = commit.parents.firstOrNull()
    }
    if (!selectedHashes.all { hash -> path.any { entry -> entry.hash == hash } }) {
        val blocker = if (currentHash == null) {
            SquashBlocker.NOT_ON_CURRENT_BRANCH
        } else {
            SquashBlocker.HISTORY_NOT_LOADED
        }
        return SquashAvailability.Blocked(blocker = blocker)
    }
    val selectedIndexes = path.mapIndexedNotNull { index, commit -> index.takeIf { commit.hash in selectedHashes } }
    if (selectedIndexes.size != selected.size || selectedIndexes.last() - selectedIndexes.first() != selectedIndexes.size - 1) {
        return SquashAvailability.Blocked(blocker = SquashBlocker.NOT_CONTIGUOUS)
    }
    val selectedStart = selectedIndexes.first()
    val selectedEnd = selectedIndexes.last()
    val oldest = path[selectedEnd]
    if (oldest.parents.isEmpty()) {
        return SquashAvailability.Blocked(blocker = SquashBlocker.ROOT_COMMIT)
    }
    for (index in 0..selectedEnd) {
        if (path[index].parents.size > 1) {
            return SquashAvailability.Blocked(blocker = SquashBlocker.MERGE_COMMIT)
        }
    }
    val descendants = path.subList(fromIndex = 0, toIndex = selectedStart)
    if (descendants.size > SQUASH_MAX_DESCENDANTS) {
        return SquashAvailability.Blocked(blocker = SquashBlocker.TOO_MANY_DESCENDANTS)
    }
    return SquashAvailability.Ready(
        plan = SquashPlan(
            branch = head,
            tipHash = headHash,
            baseHash = oldest.parents.first(),
            commits = path.subList(fromIndex = selectedStart, toIndex = selectedEnd + 1),
            descendants = descendants
        )
    )
}

/** The tooltip for a dimmed Squash control. */
fun squashBlockerTooltip(blocker: SquashBlocker): String {
    return when (blocker) {
        SquashBlocker.BUSY -> {
            DiffyBundle.message("gitView.toolbar.squash.tooltip.busy")
        }
        SquashBlocker.OPERATION_IN_PROGRESS -> {
            DiffyBundle.message("gitView.toolbar.squash.tooltip.operationInProgress")
        }
        SquashBlocker.DETACHED_HEAD -> {
            DiffyBundle.message("gitView.toolbar.squash.tooltip.detached")
        }
        SquashBlocker.NOT_ON_CURRENT_BRANCH -> {
            DiffyBundle.message("gitView.toolbar.squash.tooltip.notOnCurrentBranch")
        }
        SquashBlocker.NOT_CONTIGUOUS -> {
            DiffyBundle.message("gitView.toolbar.squash.tooltip.notContiguous")
        }
        SquashBlocker.MERGE_COMMIT -> {
            DiffyBundle.message("gitView.toolbar.squash.tooltip.merge")
        }
        SquashBlocker.ROOT_COMMIT -> {
            DiffyBundle.message("gitView.toolbar.squash.tooltip.root")
        }
        SquashBlocker.HISTORY_NOT_LOADED -> {
            DiffyBundle.message("gitView.toolbar.squash.tooltip.notLoaded")
        }
        SquashBlocker.TOO_MANY_DESCENDANTS -> {
            DiffyBundle.message("gitView.toolbar.squash.tooltip.tooManyDescendants", SQUASH_MAX_DESCENDANTS)
        }
    }
}

/**
 * The default message of a squash: the selected messages oldest first, blanks and exact duplicates removed, and
 * autosquash-looking messages folded into their target when it is part of the selection.
 */
fun combinedSquashMessage(messagesOldestFirst: List<String>): String {
    val messages = messagesOldestFirst.map { message -> message.trimEnd() }.filter { message -> message.isNotBlank() }
    val subjects = messages.map { message -> message.lineSequence().first() }.toSet()
    val kept = LinkedHashSet<String>()
    for (message in messages) {
        val subject = message.lineSequence().first()
        val autosquashTarget = AUTOSQUASH_SUBJECT.find(subject)?.groupValues?.getOrNull(1)
        if (autosquashTarget != null && autosquashTarget in subjects) {
            if (subject.startsWith("fixup! ")) {
                continue
            }
            val body = message.substringAfter(delimiter = "\n", missingDelimiterValue = "").trim()
            if (body.isNotEmpty()) {
                kept += body
            }
            continue
        }
        kept += message
    }
    return kept.joinToString(separator = "\n\n")
}

/**
 * Classifies the refs that contain the oldest selected commit. Blocking is decided on the branch name: local and
 * remote main/master branches, and any branch protected by the IDE, block except for local-only commits on the
 * current branch.
 */
fun squashRefImpact(
    containingRefs: List<SquashContainingRef>,
    state: GitViewUiState,
    plan: SquashPlan,
    isBranchProtected: (String) -> Boolean
): SquashRefImpact {
    val rewritten = (plan.commits + plan.descendants).map { commit -> commit.hash }.toSet()
    val currentRef = state.refs.firstOrNull { ref -> ref.kind == GitRefKind.LOCAL && ref.isHead }
    val hasUpstream = currentRef?.upstreamRemote != null && currentRef.upstreamBranch != null && !currentRef.upstreamGone
    val upstream = if (hasUpstream) pushTarget(state = state) else null
    val upstreamRef = upstream?.let { target -> "refs/remotes/${target.remote}/${target.branch}" }
    val upstreamContainsCommits = upstreamRef != null && containingRefs.any { ref -> ref.fullName == upstreamRef }
    val blockingRefs = mutableListOf<String>()
    val otherRemoteBranches = mutableListOf<String>()
    val otherLocalBranches = mutableListOf<String>()
    val movableTags = mutableListOf<String>()
    val keptTags = mutableListOf<String>()
    val otherTags = mutableListOf<String>()
    for (ref in containingRefs) {
        when {
            ref.fullName.startsWith("refs/remotes/") -> {
                val remote = state.remoteNames.sortedByDescending { name -> name.length }
                    .firstOrNull { name -> ref.fullName.startsWith("refs/remotes/$name/") }
                    ?: continue
                val branch = ref.fullName.removePrefix("refs/remotes/$remote/")
                if (branch == "HEAD") {
                    continue
                }
                if (ref.fullName == upstreamRef) {
                    if ((MainBranchChooser.isMainBranchName(branchName = branch) || isBranchProtected(branch)) &&
                        upstreamContainsCommits
                    ) {
                        blockingRefs += "$remote/$branch"
                    }
                } else if (MainBranchChooser.isMainBranchName(branchName = branch) || isBranchProtected(branch)) {
                    blockingRefs += "$remote/$branch"
                } else {
                    otherRemoteBranches += "$remote/$branch"
                }
            }
            ref.fullName.startsWith("refs/heads/") -> {
                val branch = ref.fullName.removePrefix("refs/heads/")
                if (branch == plan.branch) {
                    continue
                }
                if (MainBranchChooser.isMainBranchName(branchName = branch) || isBranchProtected(branch)) {
                    blockingRefs += branch
                } else {
                    otherLocalBranches += branch
                }
            }
            ref.fullName.startsWith("refs/tags/") -> {
                val tag = ref.fullName.removePrefix("refs/tags/")
                if (ref.targetHash in rewritten) {
                    if (ref.annotatedTag) keptTags += tag else movableTags += tag
                } else {
                    otherTags += tag
                }
            }
        }
    }
    return SquashRefImpact(
        upstream = upstream,
        upstreamContainsCommits = upstreamContainsCommits,
        blockingRefs = blockingRefs.distinct(),
        otherRemoteBranches = otherRemoteBranches,
        otherLocalBranches = otherLocalBranches,
        movableTags = movableTags,
        keptTags = keptTags,
        otherTags = otherTags
    )
}

/**
 * True when the banner's message is the one Undo belongs to, no squash runs, and the repository is idle. The view
 * model additionally checks that the branch tip is still the squash result.
 */
fun squashUndoAvailable(state: GitViewUiState): Boolean {
    val undo = state.squashUndo ?: return false
    if (state.squashUndoInProgress || state.squashInProgress || state.operationState != GitOperationState.NONE) {
        return false
    }
    return state.infoMessage == undo.bannerText || state.errorMessage == undo.bannerText
}

private val AUTOSQUASH_SUBJECT = Regex("^(?:fixup|squash|amend)! (.+)$")