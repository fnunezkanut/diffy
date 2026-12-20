package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.MainBranchChooser
import com.github.fnunezkanut.bbcloud.git.view.GitLogCommit
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefKind
import com.github.fnunezkanut.bbcloud.git.view.isRemoteHead

/** Which kind of row "Compare with main" was chosen on. */
enum class CompareWithMainTargetKind {
    LOCAL_BRANCH,
    REMOTE_BRANCH,
    COMMIT
}

/**
 * What a comparison reads: [commitHash] is fixed when the menu item is chosen, [label] titles the dialog and the
 * diff side, and [branchName] is the plain branch name for branch targets and null for a commit.
 */
data class CompareWithMainTarget(val kind: CompareWithMainTargetKind, val commitHash: String, val label: String, val branchName: String?)

/**
 * The two comparisons of the context menus. [SINCE_BRANCHING] is "Compare with main": the merge-base against the
 * target. [WITH_MAIN_TIP] is "Compare with main tip": the main tip against the target.
 */
enum class CompareWithMainMode {
    SINCE_BRANCHING,
    WITH_MAIN_TIP
}

/** The titles of the left and right sides of the diff of a compare-with-main file. */
data class CompareSideTitles(val left: String, val right: String)

/**
 * The left and right side titles of a comparison: the merge base or the main tip against the target. [message]
 * resolves a bundle key with its parameters, so this stays testable without `DiffyBundle`.
 */
fun compareSideTitles(
    mainShortName: String,
    baseHash: String,
    mode: CompareWithMainMode,
    target: CompareWithMainTarget,
    message: (key: String, params: List<Any>) -> String
): CompareSideTitles {
    val shortBaseHash = baseHash.take(GitLogCommit.SHORT_HASH_LENGTH)
    val left = when (mode) {
        CompareWithMainMode.SINCE_BRANCHING -> {
            message("gitView.compareMain.side.mergeBase", listOf(mainShortName, shortBaseHash))
        }
        CompareWithMainMode.WITH_MAIN_TIP -> {
            message("gitView.compareMain.side.mainTip", listOf(mainShortName, shortBaseHash))
        }
    }
    val right = message(
        "gitView.compareMain.side.target",
        listOf(target.label, target.commitHash.take(GitLogCommit.SHORT_HASH_LENGTH))
    )
    return CompareSideTitles(left = left, right = right)
}

/** The bundle key of the tool window tab title of [mode]. */
fun compareTabTitleKey(mode: CompareWithMainMode): String {
    return when (mode) {
        CompareWithMainMode.SINCE_BRANCHING -> {
            "gitView.compareMain.toolWindow.tabTitle"
        }
        CompareWithMainMode.WITH_MAIN_TIP -> {
            "gitView.compareMainTip.toolWindow.tabTitle"
        }
    }
}

/** The bundle key of the header above the file tree of [mode]. */
fun compareHeaderKey(mode: CompareWithMainMode): String {
    return when (mode) {
        CompareWithMainMode.SINCE_BRANCHING -> {
            "gitView.compareMain.toolWindow.header"
        }
        CompareWithMainMode.WITH_MAIN_TIP -> {
            "gitView.compareMainTip.toolWindow.header"
        }
    }
}

/**
 * [target] with the current tip of its branch read from [refs], so a refresh compares the latest branch rather than
 * the hash captured when the menu item was chosen. A commit target is immutable and is returned unchanged. Null when
 * the branch no longer exists (deleted or renamed).
 */
fun refreshedCompareTarget(target: CompareWithMainTarget, refs: List<GitRefEntry>): CompareWithMainTarget? {
    val kind = when (target.kind) {
        CompareWithMainTargetKind.COMMIT -> {
            return target
        }
        CompareWithMainTargetKind.LOCAL_BRANCH -> {
            GitRefKind.LOCAL
        }
        CompareWithMainTargetKind.REMOTE_BRANCH -> {
            GitRefKind.REMOTE
        }
    }
    val ref = refs.firstOrNull { candidate -> candidate.kind == kind && candidate.shortName == target.label }
    return ref?.let { found -> target.copy(commitHash = found.targetHash) }
}

/** The main branch the comparison resolved to, where the name came from. */
enum class MainBranchSource {
    BITBUCKET,
    MERGE_HISTORY
}

/** The answer of [GitViewMainBranchResolver.resolve]. */
sealed interface MainBranchResolution {
    data class Found(val name: String, val ref: GitRefEntry, val source: MainBranchSource) : MainBranchResolution

    data object NotFound : MainBranchResolution

    data class Failed(val message: String) : MainBranchResolution
}

/** What the pane shows for a comparison. */
sealed interface CompareWithMainOutcome {
    /** Diff [baseHash] (left) against the target (right). [baseIsMergeBase] picks the left side title. */
    data class ShowChanges(val baseHash: String, val baseIsMergeBase: Boolean) : CompareWithMainOutcome

    /** The target is the main tip or an ancestor of it: there is nothing to compare. */
    data object AlreadyInMain : CompareWithMainOutcome

    /** The target is the main tip commit itself. */
    data object SameCommit : CompareWithMainOutcome

    /** The two histories have no common ancestor. */
    data object NoCommonHistory : CompareWithMainOutcome
}

/** The most branch names the merge-history heuristic scores when the repository has no `main` / `master`. */
const val MAX_HEURISTIC_CANDIDATES = 30

private const val ORIGIN = "origin"
private const val TRUNK_CANDIDATE = "trunk"
private const val DEVELOP_CANDIDATE = "develop"

/** Captures [ref]'s tip at the moment the menu item is chosen. */
fun localBranchCompareTarget(ref: GitRefEntry): CompareWithMainTarget {
    return CompareWithMainTarget(
        kind = CompareWithMainTargetKind.LOCAL_BRANCH,
        commitHash = ref.targetHash,
        label = ref.shortName,
        branchName = ref.shortName
    )
}

/** Captures [ref]'s tip at the moment the menu item is chosen; [branchName] has no remote prefix. */
fun remoteBranchCompareTarget(ref: GitRefEntry): CompareWithMainTarget {
    return CompareWithMainTarget(
        kind = CompareWithMainTargetKind.REMOTE_BRANCH,
        commitHash = ref.targetHash,
        label = ref.shortName,
        branchName = remoteBranchName(ref = ref)
    )
}

/** Captures [commit] at the moment the menu item is chosen. */
fun commitCompareTarget(commit: GitLogCommit): CompareWithMainTarget {
    return CompareWithMainTarget(
        kind = CompareWithMainTargetKind.COMMIT,
        commitHash = commit.hash,
        label = commit.shortHash,
        branchName = null
    )
}

/**
 * True when both compare entries are offered for [ref]: not a tag, not `<remote>/HEAD`, and not a `main` / `master`
 * branch. `origin/feature/main` is a feature branch, so only the exact branch name counts.
 */
fun compareWithMainOffered(ref: GitRefEntry): Boolean {
    if (ref.kind == GitRefKind.TAG || isRemoteHead(ref = ref)) {
        return false
    }
    val branchName = when (ref.kind) {
        GitRefKind.LOCAL -> {
            ref.shortName
        }
        GitRefKind.REMOTE -> {
            remoteBranchName(ref = ref) ?: return false
        }
        GitRefKind.TAG -> {
            return false
        }
    }
    return !MainBranchChooser.isMainBranchName(branchName = branchName)
}

/**
 * The ref to compare against for [mainBranchName]: `<preferredRemote>/<name>` first, then the local branch, then the
 * same name on any other remote. Tags and `<remote>/HEAD` are ignored. When [preferredRemote] is null, `origin` is
 * tried first; the other remotes follow in [refs] order.
 */
fun resolveMainRef(mainBranchName: String, refs: List<GitRefEntry>, preferredRemote: String?): GitRefEntry? {
    if (mainBranchName.isBlank()) {
        return null
    }
    val branches = refs.filter { ref -> ref.kind != GitRefKind.TAG && !isRemoteHead(ref = ref) }
    val firstRemote = preferredRemote ?: ORIGIN
    remoteRef(branches = branches, remote = firstRemote, branchName = mainBranchName)?.let { return it }
    branches.firstOrNull { ref -> ref.kind == GitRefKind.LOCAL && ref.shortName == mainBranchName }?.let { return it }
    return branches.firstOrNull { ref ->
        ref.kind == GitRefKind.REMOTE && ref.remote != firstRemote && remoteBranchName(ref = ref) == mainBranchName
    }
}

/**
 * The branch names the merge-history heuristic scores: `main` / `master` in [MainBranchChooser.CANDIDATE_NAMES] order
 * when either exists; otherwise every distinct branch name, with `develop`, `trunk` and the current HEAD's upstream
 * first (when present), then the rest in [refs] order, capped at [MAX_HEURISTIC_CANDIDATES].
 */
fun mainBranchCandidates(refs: List<GitRefEntry>): List<String> {
    val branches = refs.filter { ref -> ref.kind != GitRefKind.TAG && !isRemoteHead(ref = ref) }
    val names = branches.mapNotNull { ref -> branchNameOf(ref = ref) }.distinct()
    val standard = MainBranchChooser.CANDIDATE_NAMES.filter { name -> name in names }
    if (standard.isNotEmpty()) {
        return standard
    }
    val preferred = buildList {
        listOf(DEVELOP_CANDIDATE, TRUNK_CANDIDATE).filterTo(this) { name -> name in names }
        currentUpstreamBranch(branches = branches)?.let { name ->
            if (name in names && name !in this) {
                add(name)
            }
        }
    }
    return (preferred + names.filter { name -> name !in preferred }).take(MAX_HEURISTIC_CANDIDATES)
}

/**
 * The candidate with the most merges; ties go to the earlier candidate in [candidates]. Null when every count is 0
 * and there are 2 or more candidates (no evidence); the only candidate wins even with 0 merges.
 */
fun chooseByMergeCounts(candidates: List<String>, mergeCounts: Map<String, Int>): String? {
    if (candidates.isEmpty()) {
        return null
    }
    val best = candidates.maxByOrNull { candidate -> mergeCounts[candidate] ?: 0 } ?: return null
    if (candidates.size > 1 && (mergeCounts[best] ?: 0) == 0) {
        return null
    }
    return best
}

/** The comparison decision of [mode], so the pane only maps it to UI. */
fun compareOutcome(mode: CompareWithMainMode, targetHash: String, mainHash: String, mergeBase: String?): CompareWithMainOutcome {
    return when (mode) {
        CompareWithMainMode.WITH_MAIN_TIP -> {
            if (sameHash(first = targetHash, second = mainHash)) {
                CompareWithMainOutcome.SameCommit
            } else {
                CompareWithMainOutcome.ShowChanges(baseHash = mainHash, baseIsMergeBase = false)
            }
        }
        CompareWithMainMode.SINCE_BRANCHING -> {
            when {
                mergeBase == null -> {
                    CompareWithMainOutcome.NoCommonHistory
                }
                sameHash(first = mergeBase, second = targetHash) -> {
                    CompareWithMainOutcome.AlreadyInMain
                }
                else -> {
                    CompareWithMainOutcome.ShowChanges(baseHash = mergeBase, baseIsMergeBase = true)
                }
            }
        }
    }
}

private fun remoteRef(branches: List<GitRefEntry>, remote: String, branchName: String): GitRefEntry? {
    return branches.firstOrNull { ref ->
        ref.kind == GitRefKind.REMOTE && ref.remote == remote && remoteBranchName(ref = ref) == branchName
    }
}

private fun branchNameOf(ref: GitRefEntry): String? {
    return when (ref.kind) {
        GitRefKind.LOCAL -> {
            ref.shortName.takeIf { name -> name.isNotBlank() }
        }
        GitRefKind.REMOTE -> {
            remoteBranchName(ref = ref)
        }
        GitRefKind.TAG -> {
            null
        }
    }
}

/** The branch of the local HEAD's upstream (`origin/feature` gives `feature`), or null when HEAD has no upstream. */
private fun currentUpstreamBranch(branches: List<GitRefEntry>): String? {
    val head = branches.firstOrNull { ref -> ref.kind == GitRefKind.LOCAL && ref.isHead } ?: return null
    head.upstreamBranch?.takeIf { name -> name.isNotBlank() }?.let { return it }
    return head.upstream?.substringAfter(delimiter = '/', missingDelimiterValue = "")?.takeIf { name -> name.isNotBlank() }
}

private fun sameHash(first: String, second: String): Boolean {
    return first.equals(other = second, ignoreCase = true)
}