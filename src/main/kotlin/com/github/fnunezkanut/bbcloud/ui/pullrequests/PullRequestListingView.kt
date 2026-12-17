package com.github.fnunezkanut.bbcloud.ui.pullrequests

import com.github.fnunezkanut.bbcloud.settings.PullRequestListFilter
import com.github.fnunezkanut.bbcloud.settings.PullRequestProjectScope
import com.github.fnunezkanut.bbcloud.ui.otherprojects.WorkspacePullRequestRow
import com.github.fnunezkanut.bbcloud.ui.otherprojects.buildWorkspacePullRequestRow

/** The filtered view of a merged listing, shared by the Pull Requests tab and the PR Kanban board. */
internal data class FilteredPullRequestListing(val entries: List<PullRequestListEntry>, val card: PullRequestsCard, val isUserFilterUnavailable: Boolean)

/**
 * Applies [filter] to [merged] with the same rules as the Pull Requests tab: a saved CurrentProject scope behaves as
 * AnyProject while the project is Pending, and CurrentProjectUnavailable is derived from the effective filter. The
 * [sources] drive the card even when their entries are filtered out.
 */
internal fun filterPullRequestListing(
    merged: List<PullRequestListEntry>,
    sources: Map<PullRequestListingSource, PullRequestSourceState>,
    filter: PullRequestListFilter,
    currentUserUuid: String?,
    currentProject: CurrentProjectRepositoryState
): FilteredPullRequestListing {
    val currentRepository = (currentProject as? CurrentProjectRepositoryState.Found)?.repository
    val effectiveProjectScopeFilter = if (currentProject == CurrentProjectRepositoryState.Pending) {
        filter.copy(projectScope = PullRequestProjectScope.AnyProject)
    } else {
        filter
    }
    val isCurrentProjectFilterUnavailable = currentProject == CurrentProjectRepositoryState.Unavailable &&
        effectiveProjectScopeFilter.projectScope == PullRequestProjectScope.CurrentProject
    val visibleEntries = PullRequestListFiltering.apply(
        entries = merged,
        filter = effectiveProjectScopeFilter,
        currentUserUuid = currentUserUuid,
        currentProjectRepository = currentRepository
    )
    val card = derivePullRequestsCard(
        sources = sources,
        totalCount = merged.size,
        visibleCount = visibleEntries.size,
        isCurrentProjectFilterUnavailable = isCurrentProjectFilterUnavailable
    )
    val anyLoaded = sources.values.any { sourceState -> sourceState is PullRequestSourceState.Loaded }
    val isUserFilterUnavailable = filter.excludeApprovedByMe && currentUserUuid.isNullOrBlank() && anyLoaded
    return FilteredPullRequestListing(
        entries = visibleEntries,
        card = card,
        isUserFilterUnavailable = isUserFilterUnavailable
    )
}

/** Maps a merged entry to a card row with the shared approval, ownership and reviewer-data rules. */
internal fun PullRequestListEntry.toWorkspaceRow(organizationUrl: String?, currentUserUuid: String?): WorkspacePullRequestRow {
    return buildWorkspacePullRequestRow(
        pullRequest = pullRequest,
        organizationUrl = organizationUrl,
        authorAvatarUrl = pullRequest.summary.authorAvatarUrl,
        repoAvatarUrl = repoAvatarUrl,
        isApprovedByMe = PullRequestListFiltering.isApprovedBy(
            summary = pullRequest.summary,
            userUuid = currentUserUuid
        ),
        isMine = PullRequestListFiltering.isMine(
            entry = this,
            currentUserUuid = currentUserUuid
        ),
        hasReviewerData = source != PullRequestListingSource.WorkspaceAuthored
    )
}