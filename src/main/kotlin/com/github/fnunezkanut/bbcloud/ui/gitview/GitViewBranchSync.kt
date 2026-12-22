@file:Suppress("ktlint:standard:function-naming")
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefKind
import com.github.fnunezkanut.bbcloud.ui.components.DiffyTooltip
import com.github.fnunezkanut.bbcloud.ui.components.RoundedBadge
import com.github.fnunezkanut.bbcloud.ui.components.actionButtonHoverBackground
import com.github.fnunezkanut.bbcloud.ui.components.contextHelpForeground
import org.jetbrains.jewel.foundation.theme.JewelTheme
import org.jetbrains.jewel.ui.component.Text

/** The compact sync state shown beside one local branch in the Visual Git sidebar. */
enum class BranchSyncBadgeKind {
    AHEAD,
    BEHIND,
    DIVERGED,
    UNPUBLISHED,
    LOCAL_ONLY,
    NOT_TRACKING,
    NO_REMOTE,
    NO_UPSTREAM,
    SYNC_UNKNOWN
}

/**
 * The presentation data of one local branch's sync pill. [matchingRemotes] are the known remote-tracking branches with
 * the same branch path even when the local branch has no upstream; they are tooltip detail, not a comparison target.
 */
data class BranchSyncBadge(
    val kind: BranchSyncBadgeKind,
    val branchName: String,
    val ahead: Int = 0,
    val behind: Int = 0,
    val upstream: String? = null,
    val upstreamRemote: String? = null,
    val upstreamBranch: String? = null,
    val matchingRemotes: List<String> = emptyList()
)

/** One remote branch a "Track" menu item would set as the upstream of [localBranch]. */
data class BranchTrackTarget(val localBranch: String, val remote: String, val remoteBranch: String) {
    val displayName: String
        get() {
            return "$remote/$remoteBranch"
        }
}

/**
 * Maps [ref] to its sync pill using the configured [remoteNames] and the remote-tracking refs in [refs].
 *
 * The counts come from `git for-each-ref`'s upstream tracking data. A same-name remote branch is never used as a
 * substitute upstream, so no invented counts are shown for a branch without an upstream. When such a branch exists,
 * the pill says "Not tracking" instead of "Local only".
 */
fun branchSyncBadge(ref: GitRefEntry, refs: List<GitRefEntry>, remoteNames: List<String>): BranchSyncBadge? {
    if (ref.kind != GitRefKind.LOCAL) {
        return null
    }
    val remoteRefs = refs.filter { candidate -> candidate.kind == GitRefKind.REMOTE }
    val remoteShortNames = remoteRefs.map { candidate -> candidate.shortName }.toSet()
    val matching = matchingRemoteBranches(localName = ref.shortName, remoteRefs = remoteRefs)
    return branchSyncBadge(
        ref = ref,
        remoteNames = remoteNames,
        remoteShortNames = remoteShortNames,
        matchingRemotes = matching
    )
}

/**
 * The sync pills of every local branch in [refs], keyed by full ref name. Remote-tracking data is scanned once for
 * the whole sidebar instead of once per row.
 */
fun branchSyncBadges(refs: List<GitRefEntry>, remoteNames: List<String>): Map<String, BranchSyncBadge> {
    val remoteRefs = refs.filter { candidate -> candidate.kind == GitRefKind.REMOTE }
    val remoteShortNames = remoteRefs.map { candidate -> candidate.shortName }.toSet()
    return refs
        .filter { ref -> ref.kind == GitRefKind.LOCAL }
        .mapNotNull { ref ->
            val badge = branchSyncBadge(
                ref = ref,
                remoteNames = remoteNames,
                remoteShortNames = remoteShortNames,
                matchingRemotes = matchingRemoteBranches(localName = ref.shortName, remoteRefs = remoteRefs)
            )
            badge?.let { value -> ref.fullName to value }
        }
        .toMap()
}

/**
 * The branch path of a remote-tracking ref, or null when its structured remote name is missing or does not match
 * [GitRefEntry.shortName]. Keeping the exact `remote/` prefix makes remote names containing `/` unambiguous.
 */
fun remoteBranchName(ref: GitRefEntry): String? {
    val remoteName = ref.remote ?: return null
    val prefix = "$remoteName/"
    if (!ref.shortName.startsWith(prefix = prefix)) {
        return null
    }
    return ref.shortName.removePrefix(prefix = prefix).ifEmpty { null }
}

private fun matchingRemoteBranches(localName: String, remoteRefs: List<GitRefEntry>): List<GitRefEntry> {
    return remoteRefs
        .filter { ref -> remoteBranchName(ref = ref) == localName }
        .sortedBy { ref -> ref.shortName }
}

/**
 * The remote branches a "Track" item is offered for: one per same-name remote-tracking branch of a
 * [BranchSyncBadgeKind.NOT_TRACKING] badge, `origin` first and then by remote name. Empty for every other badge.
 */
fun branchTrackTargets(badge: BranchSyncBadge?, refs: List<GitRefEntry>, remoteNames: List<String>): List<BranchTrackTarget> {
    if (badge?.kind != BranchSyncBadgeKind.NOT_TRACKING) {
        return emptyList()
    }
    val preferredRemote = "origin"
    return refs
        .filter { ref -> ref.kind == GitRefKind.REMOTE }
        .filter { ref -> ref.remote != null && ref.remote in remoteNames }
        .filter { ref -> remoteBranchName(ref = ref) == badge.branchName }
        .mapNotNull { ref ->
            ref.remote?.let { remote ->
                BranchTrackTarget(localBranch = badge.branchName, remote = remote, remoteBranch = badge.branchName)
            }
        }
        .distinctBy { target -> target.remote }
        .sortedWith(compareBy<BranchTrackTarget> { target -> target.remote != preferredRemote }.thenBy { target -> target.remote })
}

private fun branchSyncBadge(ref: GitRefEntry, remoteNames: List<String>, remoteShortNames: Set<String>, matchingRemotes: List<GitRefEntry>): BranchSyncBadge? {
    val base = BranchSyncBadge(
        kind = BranchSyncBadgeKind.SYNC_UNKNOWN,
        branchName = ref.shortName,
        upstream = ref.upstream,
        upstreamRemote = ref.upstreamRemote,
        upstreamBranch = ref.upstreamBranch,
        matchingRemotes = matchingRemotes.map { remote -> remote.shortName }
    )
    return when {
        ref.upstreamGone -> {
            base.copy(kind = BranchSyncBadgeKind.NO_UPSTREAM)
        }
        ref.upstream == null -> {
            when {
                remoteNames.isEmpty() -> base.copy(kind = BranchSyncBadgeKind.NO_REMOTE)
                matchingRemotes.isNotEmpty() -> base.copy(kind = BranchSyncBadgeKind.NOT_TRACKING)
                ref.isHead -> base.copy(kind = BranchSyncBadgeKind.UNPUBLISHED)
                else -> base.copy(kind = BranchSyncBadgeKind.LOCAL_ONLY)
            }
        }
        ref.upstream !in remoteShortNames -> {
            base.copy(kind = BranchSyncBadgeKind.SYNC_UNKNOWN)
        }
        ref.ahead < 0 || ref.behind < 0 -> {
            base.copy(kind = BranchSyncBadgeKind.SYNC_UNKNOWN)
        }
        ref.ahead > 0 && ref.behind > 0 -> {
            base.copy(kind = BranchSyncBadgeKind.DIVERGED, ahead = ref.ahead, behind = ref.behind)
        }
        ref.ahead > 0 -> {
            base.copy(kind = BranchSyncBadgeKind.AHEAD, ahead = ref.ahead)
        }
        ref.behind > 0 -> {
            base.copy(kind = BranchSyncBadgeKind.BEHIND, behind = ref.behind)
        }
        else -> {
            null
        }
    }
}

private data class BranchSyncPillColors(val fill: Color, val content: Color, val outline: Color)

/** The compact text of the pill. Arrows and explicit state labels keep the meaning independent of color. */
private fun BranchSyncBadge.compactText(): String {
    return when (kind) {
        BranchSyncBadgeKind.AHEAD -> DiffyBundle.message("gitView.branch.sync.ahead", ahead)
        BranchSyncBadgeKind.BEHIND -> DiffyBundle.message("gitView.branch.sync.behind", behind)
        BranchSyncBadgeKind.DIVERGED -> DiffyBundle.message("gitView.branch.sync.diverged", ahead, behind)
        BranchSyncBadgeKind.UNPUBLISHED -> DiffyBundle.message("gitView.branch.sync.unpublished")
        BranchSyncBadgeKind.LOCAL_ONLY -> DiffyBundle.message("gitView.branch.sync.localOnly")
        BranchSyncBadgeKind.NOT_TRACKING -> DiffyBundle.message("gitView.branch.sync.notTracking")
        BranchSyncBadgeKind.NO_REMOTE -> DiffyBundle.message("gitView.branch.sync.noRemote")
        BranchSyncBadgeKind.NO_UPSTREAM -> DiffyBundle.message("gitView.branch.sync.noUpstream")
        BranchSyncBadgeKind.SYNC_UNKNOWN -> DiffyBundle.message("gitView.branch.sync.unknown")
    }
}

private fun withFreshness(message: String): String {
    return "$message ${DiffyBundle.message("gitView.branch.sync.freshness")}"
}

/** The exact, non-color-only explanation shown in the tooltip and exposed to accessibility services. */
private fun branchSyncTooltip(badge: BranchSyncBadge): String {
    return when (badge.kind) {
        BranchSyncBadgeKind.AHEAD -> {
            val count = DiffyBundle.message("gitView.branch.sync.ahead.count", badge.ahead)
            val upstream = badge.upstream ?: badge.branchName
            withFreshness(DiffyBundle.message("gitView.branch.sync.ahead.tooltip", count, upstream))
        }
        BranchSyncBadgeKind.BEHIND -> {
            val count = DiffyBundle.message("gitView.branch.sync.behind.count", badge.behind)
            val upstream = badge.upstream ?: badge.branchName
            withFreshness(DiffyBundle.message("gitView.branch.sync.behind.tooltip", count, upstream))
        }
        BranchSyncBadgeKind.DIVERGED -> {
            val ahead = DiffyBundle.message("gitView.branch.sync.ahead.count", badge.ahead)
            val behind = DiffyBundle.message("gitView.branch.sync.behind.count", badge.behind)
            val upstream = badge.upstream ?: badge.branchName
            withFreshness(DiffyBundle.message("gitView.branch.sync.diverged.tooltip", ahead, behind, upstream))
        }
        BranchSyncBadgeKind.UNPUBLISHED -> {
            withFreshness(DiffyBundle.message("gitView.branch.sync.unpublished.tooltip", badge.branchName))
        }
        BranchSyncBadgeKind.LOCAL_ONLY -> {
            withFreshness(DiffyBundle.message("gitView.branch.sync.localOnly.tooltip", badge.branchName))
        }
        BranchSyncBadgeKind.NOT_TRACKING -> {
            val remotes = badge.matchingRemotes.joinToString(separator = ", ")
            withFreshness(DiffyBundle.message("gitView.branch.sync.notTracking.tooltip", badge.branchName, remotes))
        }
        BranchSyncBadgeKind.NO_REMOTE -> {
            DiffyBundle.message("gitView.branch.sync.noRemote.tooltip")
        }
        BranchSyncBadgeKind.NO_UPSTREAM -> {
            val message = if (badge.upstream == null) {
                DiffyBundle.message("gitView.branch.sync.noUpstream.unknown.tooltip")
            } else {
                DiffyBundle.message("gitView.branch.sync.noUpstream.tooltip", badge.upstream)
            }
            withFreshness(message)
        }
        BranchSyncBadgeKind.SYNC_UNKNOWN -> {
            withFreshness(DiffyBundle.message("gitView.branch.sync.unknown.tooltip", badge.branchName))
        }
    }
}

@Composable
private fun branchSyncPillColors(kind: BranchSyncBadgeKind): BranchSyncPillColors {
    return when (kind) {
        BranchSyncBadgeKind.AHEAD -> {
            val accent = if (JewelTheme.isDark) Color(0xFF548AF7) else Color(0xFF3574F0)
            BranchSyncPillColors(
                fill = accent.copy(alpha = 0.12f),
                content = accent,
                outline = accent.copy(alpha = 0.45f)
            )
        }
        BranchSyncBadgeKind.BEHIND,
        BranchSyncBadgeKind.DIVERGED -> {
            val warning = gitViewWarningColor()
            BranchSyncPillColors(
                fill = warning.copy(alpha = 0.12f),
                content = warning,
                outline = warning.copy(alpha = 0.45f)
            )
        }
        BranchSyncBadgeKind.UNPUBLISHED,
        BranchSyncBadgeKind.LOCAL_ONLY,
        BranchSyncBadgeKind.NOT_TRACKING,
        BranchSyncBadgeKind.NO_REMOTE,
        BranchSyncBadgeKind.NO_UPSTREAM,
        BranchSyncBadgeKind.SYNC_UNKNOWN -> {
            val muted = contextHelpForeground()
            BranchSyncPillColors(
                fill = actionButtonHoverBackground(),
                content = muted,
                outline = muted.copy(alpha = 0.45f)
            )
        }
    }
}

/** A compact ahead/behind or no-upstream pill. It is informational only; it never starts a git action. */
@Composable
internal fun BranchSyncPill(badge: BranchSyncBadge, modifier: Modifier = Modifier) {
    val tooltip = branchSyncTooltip(badge = badge)
    val colors = branchSyncPillColors(kind = badge.kind)
    DiffyTooltip(tooltip = { Text(text = tooltip) }) {
        RoundedBadge(
            text = badge.compactText(),
            fillColor = colors.fill,
            outlineColor = colors.outline,
            contentColor = colors.content,
            maxLines = 1,
            modifier = modifier.semantics { contentDescription = tooltip }
        )
    }
}