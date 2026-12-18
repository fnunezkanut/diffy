package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.PrWorktreeBranchNaming
import com.github.fnunezkanut.bbcloud.git.view.GitPushBranch
import com.github.fnunezkanut.bbcloud.git.view.GitPushOutcome
import com.github.fnunezkanut.bbcloud.git.view.GitPushRefStatus
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefKind

/** One local branch the push dialog can send, with the target branch and the tracking decision. */
data class PushBranchRow(
    val localBranch: String,
    val remoteBranch: String,
    val isCurrent: Boolean,
    val tracksRemote: Boolean,
    val existingUpstream: String?,
    val ahead: Int,
    val behind: Int,
    val diverged: Boolean,
    val selectedByDefault: Boolean,
    val trackByDefault: Boolean,
    val isCandidate: Boolean
)

/** The rows for one target remote. */
data class PushPlan(val remote: String, val rows: List<PushBranchRow>)

/** The confirmed choices of the push dialog. */
data class GitViewPushRequest(val remote: String, val branches: List<GitPushBranch>, val pushAllTags: Boolean)

/** The state of the dialog's three-state Select All checkbox. */
enum class SelectAllState {
    ALL,
    NONE,
    SOME
}

/** The user-facing outcome of a push, or null when there is only an error to report. */
sealed interface PushResultSummary {
    data class Pushed(val branchCount: Int, val tagsPushed: Boolean) : PushResultSummary

    data object TagsOnly : PushResultSummary

    data object UpToDate : PushResultSummary
}

/** The pure parts of a push result: the success summary and the failures worth showing. */
data class PushReport(val summary: PushResultSummary?, val rejected: List<GitPushRefStatus>, val trackingFailures: List<String>, val tagsFailed: Boolean)

/** The remote a push dialog starts with: the current upstream, then origin, then the first remote. */
fun pushRemote(remoteNames: List<String>, currentUpstreamRemote: String?): String? {
    if (remoteNames.isEmpty()) {
        return null
    }
    if (currentUpstreamRemote != null && currentUpstreamRemote in remoteNames) {
        return currentUpstreamRemote
    }
    return if ("origin" in remoteNames) "origin" else remoteNames.first()
}

/**
 * Builds the push rows for [remote], or the default target when [remote] is null or unknown. The current branch comes
 * first, then the other local branches by case-insensitive name.
 */
fun pushPlan(refs: List<GitRefEntry>, remoteNames: List<String>, remote: String? = null): PushPlan? {
    val current = refs.firstOrNull { ref -> ref.kind == GitRefKind.LOCAL && ref.isHead }
    val target = when {
        remote != null && remote in remoteNames -> remote
        else -> pushRemote(remoteNames = remoteNames, currentUpstreamRemote = current?.upstreamRemote)
    } ?: return null
    val rows = refs
        .filter { ref -> ref.kind == GitRefKind.LOCAL }
        .map { ref -> pushRow(ref = ref, remote = target) }
        .sortedWith(compareByDescending<PushBranchRow> { row -> row.isCurrent }.thenBy { row -> row.localBranch.lowercase() })
    return PushPlan(remote = target, rows = rows)
}

private fun pushRow(ref: GitRefEntry, remote: String): PushBranchRow {
    val isCurrent = ref.isHead
    val tracksRemote = ref.upstreamRemote == remote && !ref.upstreamGone
    val existingUpstream = if (ref.upstreamRemote != null && ref.upstreamBranch != null) {
        "${ref.upstreamRemote}/${ref.upstreamBranch}"
    } else {
        null
    }
    val diverged = ref.ahead > 0 && ref.behind > 0
    val remoteBranch = if (tracksRemote) ref.upstreamBranch ?: ref.shortName else ref.shortName
    // A separate local pull request review branch must never be a push target. Without an upstream its target would be
    // its own name, so the row cannot be selected; with an upstream to the pull request branch it stays a normal row.
    val targetsAlias = PrWorktreeBranchNaming.isAnyPullRequestAlias(branchName = remoteBranch)
    return PushBranchRow(
        localBranch = ref.shortName,
        remoteBranch = remoteBranch,
        isCurrent = isCurrent,
        tracksRemote = tracksRemote,
        existingUpstream = existingUpstream,
        ahead = ref.ahead,
        behind = ref.behind,
        diverged = diverged,
        selectedByDefault = !targetsAlias && isCurrent && !diverged && (!tracksRemote || ref.ahead > 0),
        trackByDefault = !targetsAlias && ref.upstream == null,
        isCandidate = !targetsAlias && (isCurrent || !tracksRemote || ref.ahead > 0)
    )
}

/** Maps the selected rows, in row order, to the data-layer push request. Track choices of unselected rows are ignored. */
fun buildPushRequest(
    remote: String,
    rows: List<PushBranchRow>,
    selectedLocalBranches: Set<String>,
    trackedLocalBranches: Set<String>,
    pushAllTags: Boolean
): GitViewPushRequest {
    val branches = rows
        .filter { row -> row.localBranch in selectedLocalBranches }
        .map { row ->
            GitPushBranch(
                local = row.localBranch,
                remoteBranch = row.remoteBranch,
                setUpstream = !row.tracksRemote && row.localBranch in trackedLocalBranches
            )
        }
    return GitViewPushRequest(remote = remote, branches = branches, pushAllTags = pushAllTags)
}

/** [ALL] only when every visible row is selected, [NONE] when none is (also for an empty table), [SOME] otherwise. */
fun selectAllState(rows: List<PushBranchRow>, selected: Set<String>): SelectAllState {
    if (rows.isEmpty()) {
        return SelectAllState.NONE
    }
    val selectedRows = rows.count { row -> row.localBranch in selected }
    return when (selectedRows) {
        0 -> SelectAllState.NONE
        rows.size -> SelectAllState.ALL
        else -> SelectAllState.SOME
    }
}

/** All visible rows, unless they are all selected already; then none. */
fun toggleSelectAll(rows: List<PushBranchRow>, selected: Set<String>): Set<String> {
    return if (selectAllState(rows = rows, selected = selected) == SelectAllState.ALL) {
        emptySet()
    } else {
        rows.map { row -> row.localBranch }.toSet()
    }
}

/** The rows the dialog lists. Without candidates it falls back to every row so the table never looks broken. */
fun visibleRows(rows: List<PushBranchRow>, showAll: Boolean): List<PushBranchRow> {
    if (showAll) {
        return rows
    }
    val candidates = rows.filter { row -> row.isCandidate }
    return candidates.ifEmpty { rows }
}

/** Removes choices of rows hidden by the candidate filter from both sets. */
fun pruneHidden(visible: List<PushBranchRow>, selected: Set<String>, tracked: Set<String>): Pair<Set<String>, Set<String>> {
    val visibleNames = visible.map { row -> row.localBranch }.toSet()
    return selected.intersect(visibleNames) to tracked.intersect(visibleNames)
}

/**
 * Removes userinfo from HTTP(S) URLs so credentials cannot appear in the dialog. SSH users and local paths are kept:
 * they identify the target without carrying a token.
 */
fun remoteUrlForDisplay(url: String): String {
    val schemeLength = when {
        url.startsWith("https://", ignoreCase = true) -> HTTPS_PREFIX.length
        url.startsWith("http://", ignoreCase = true) -> HTTP_PREFIX.length
        else -> return url
    }
    val authorityEnd = url.indexOfAny(chars = AUTHORITY_DELIMITERS, startIndex = schemeLength).let { index ->
        if (index < 0) url.length else index
    }
    val at = url.lastIndexOf('@', startIndex = authorityEnd - 1)
    if (at < schemeLength) return url
    return url.substring(0, schemeLength) + url.substring(at + 1)
}

/** The success/error split the view model shows in the message banner. */
fun pushResultSummary(outcome: GitPushOutcome): PushReport {
    val changed = outcome.refs.count { ref -> ref.accepted && !ref.upToDate }
    val rejected = outcome.refs.filter { ref -> !ref.accepted }
    val tagsFailed = outcome.tagsPushed == false
    val summary = when {
        changed > 0 -> PushResultSummary.Pushed(branchCount = changed, tagsPushed = outcome.tagsPushed == true)
        outcome.tagsPushed == true -> PushResultSummary.TagsOnly
        rejected.isEmpty() && !tagsFailed -> PushResultSummary.UpToDate
        else -> null
    }
    return PushReport(
        summary = summary,
        rejected = rejected,
        trackingFailures = outcome.trackingFailures,
        tagsFailed = tagsFailed
    )
}

/** Clamped row focus movement; an empty table keeps the focus index at 0. */
fun moveFocus(index: Int, delta: Int, size: Int): Int {
    if (size <= 0) {
        return 0
    }
    return (index + delta).coerceIn(0, size - 1)
}

private const val HTTP_PREFIX = "http://"
private const val HTTPS_PREFIX = "https://"
private val AUTHORITY_DELIMITERS = charArrayOf('/', '?', '#')