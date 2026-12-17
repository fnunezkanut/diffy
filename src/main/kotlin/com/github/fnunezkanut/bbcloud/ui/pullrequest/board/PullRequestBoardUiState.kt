package com.github.fnunezkanut.bbcloud.ui.pullrequest.board

import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestState
import com.github.fnunezkanut.bbcloud.settings.PullRequestListFilter
import com.github.fnunezkanut.bbcloud.ui.otherprojects.WorkspacePullRequestRow
import com.github.fnunezkanut.bbcloud.ui.pullrequests.CurrentProjectRepositoryState
import com.github.fnunezkanut.bbcloud.ui.pullrequests.PullRequestListKey
import com.github.fnunezkanut.bbcloud.ui.pullrequests.PullRequestListingSource
import com.github.fnunezkanut.bbcloud.ui.pullrequests.PullRequestSourceState
import com.github.fnunezkanut.bbcloud.ui.pullrequests.PullRequestsCard
import com.github.fnunezkanut.bbcloud.ui.pullrequests.PullRequestsUiState
import com.github.fnunezkanut.bbcloud.ui.pullrequests.filterPullRequestListing
import com.github.fnunezkanut.bbcloud.ui.pullrequests.toWorkspaceRow
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

internal val RESOLVED_WINDOW: Duration = 7.days

/** One card on the board, derived from a shared listing row. */
data class PullRequestBoardCard(
    val row: WorkspacePullRequestRow,
    val badge: PullRequestBoardBadge,
    val column: PullRequestBoardColumn,
    val isMovePending: Boolean = false
) {
    /** De-duplicates across workspace, repository and pull request id. */
    val key: PullRequestListKey
        get() {
            val pullRequest = row.pullRequest
            return PullRequestListKey(
                workspace = pullRequest.workspace.lowercase(),
                repoSlug = pullRequest.repoSlug.lowercase(),
                id = pullRequest.summary.id
            )
        }
}

/** The cards of one column, including how many older resolved cards the window hides. */
data class PullRequestBoardColumnState(val column: PullRequestBoardColumn, val cards: List<PullRequestBoardCard>, val hiddenOlderCount: Int = 0)

enum class PullRequestBoardContent {
    NotConfigured,
    Hidden,
    Loading,
    Board,
    Empty,
    FilteredEmpty,
    SearchEmpty,
    CurrentProjectUnavailable,
    Error
}

/** The optimistic state of a draft write while Bitbucket and the next listing load catch up. */
data class PendingBoardMove(val key: PullRequestListKey, val targetColumn: PullRequestBoardColumn, val expectsDraft: Boolean)

/** Immutable state rendered by the PR Kanban screen. */
data class PullRequestBoardUiState(
    val content: PullRequestBoardContent,
    val columns: List<PullRequestBoardColumnState> = emptyList(),
    val filter: PullRequestListFilter,
    val isProjectScopeOffered: Boolean = false,
    val searchText: String = "",
    val isShowingOlderResolved: Boolean = false,
    val totalCount: Int = 0,
    val visibleCount: Int = 0,
    val failedSources: Set<PullRequestListingSource> = emptySet(),
    val isUserFilterUnavailable: Boolean = false,
    val avatarRevision: Int = 0
)

/**
 * Builds the board solely from the shared Pull Requests listing and local board preferences. Filtering is delegated to
 * [filterPullRequestListing]; classification, search, resolved-window hiding, pending moves and ordering stay pure.
 */
internal fun buildPullRequestBoard(
    listing: PullRequestsUiState,
    isNotConfigured: Boolean,
    filter: PullRequestListFilter,
    searchText: String,
    isShowingOlderResolved: Boolean,
    pendingMoves: Map<PullRequestListKey, PendingBoardMove>,
    organizationUrl: String?,
    now: Instant,
    resolvedWindow: Duration = RESOLVED_WINDOW
): PullRequestBoardUiState {
    if (isNotConfigured) {
        return PullRequestBoardUiState(
            content = PullRequestBoardContent.NotConfigured,
            columns = emptyBoardColumns(),
            filter = filter,
            searchText = searchText,
            isShowingOlderResolved = isShowingOlderResolved
        )
    }

    val filtered = filterPullRequestListing(
        merged = listing.mergedEntries,
        sources = listing.sourceStates,
        filter = filter,
        currentUserUuid = listing.currentUserUuid,
        currentProject = listing.currentProject
    )
    val filteredRows = filtered.entries.map { entry ->
        entry.toWorkspaceRow(
            organizationUrl = organizationUrl,
            currentUserUuid = listing.currentUserUuid
        )
    }
    val searchedRows = filteredRows.filter { row ->
        matchesBoardSearch(row = row, query = searchText)
    }
    val cards = searchedRows.map { row ->
        val classified = PullRequestBoardClassifier.placementOf(row = row)
        val initialCard = PullRequestBoardCard(
            row = row,
            badge = classified.badge,
            column = classified.column
        )
        val pending = pendingMoves[initialCard.key]
        if (pending == null) {
            initialCard
        } else {
            initialCard.copy(
                column = pending.targetColumn,
                badge = badgeForPendingTarget(
                    targetColumn = pending.targetColumn,
                    originalBadge = classified.badge
                ),
                isMovePending = true
            )
        }
    }
    val visibleCards = if (isShowingOlderResolved) {
        cards
    } else {
        cards.filterNot { card -> isOlderResolved(card = card, now = now, resolvedWindow = resolvedWindow) }
    }
    val hiddenOlderCount = if (isShowingOlderResolved) {
        0
    } else {
        cards.count { card ->
            isOlderResolved(card = card, now = now, resolvedWindow = resolvedWindow)
        }
    }
    val cardsByColumn = visibleCards.groupBy { card -> card.column }
    val columns = PullRequestBoardColumn.entries.map { column ->
        PullRequestBoardColumnState(
            column = column,
            cards = cardsByColumn[column].orEmpty().sortedWith(CARD_ORDER),
            hiddenOlderCount = if (column == PullRequestBoardColumn.Resolved) hiddenOlderCount else 0
        )
    }
    val content = if (
        filtered.card == PullRequestsCard.Listing &&
        searchText.isNotBlank() &&
        searchedRows.isEmpty()
    ) {
        PullRequestBoardContent.SearchEmpty
    } else {
        contentOf(card = filtered.card)
    }
    return PullRequestBoardUiState(
        content = content,
        columns = columns,
        filter = filter,
        isProjectScopeOffered = listing.currentProject != CurrentProjectRepositoryState.Pending,
        searchText = searchText,
        isShowingOlderResolved = isShowingOlderResolved,
        totalCount = filteredRows.size,
        visibleCount = searchedRows.size,
        failedSources = listing.sourceStates
            .filterValues { sourceState -> sourceState is PullRequestSourceState.Failed }
            .keys,
        isUserFilterUnavailable = filtered.isUserFilterUnavailable,
        avatarRevision = listing.avatarRevision
    )
}

/**
 * Drops a pending move once the reloaded merged listing agrees with its target draft flag. A closed or vanished pull
 * request also clears the move. Otherwise it stays pending, including while the listing is still loading.
 */
internal fun resolvePendingMoves(
    pendingMoves: Map<PullRequestListKey, PendingBoardMove>,
    listing: PullRequestsUiState
): Map<PullRequestListKey, PendingBoardMove> {
    val entriesByKey = listing.mergedEntries.associateBy { entry -> entry.key }
    return pendingMoves.filter { (key, move) ->
        val summary = entriesByKey[key]?.pullRequest?.summary
        summary != null &&
            summary.state == PullRequestState.Open &&
            summary.isDraft != move.expectsDraft
    }
}

private fun contentOf(card: PullRequestsCard): PullRequestBoardContent {
    return when (card) {
        PullRequestsCard.Hidden -> PullRequestBoardContent.Hidden
        PullRequestsCard.Loading -> PullRequestBoardContent.Loading
        PullRequestsCard.Listing -> PullRequestBoardContent.Board
        PullRequestsCard.Empty -> PullRequestBoardContent.Empty
        PullRequestsCard.FilteredEmpty -> PullRequestBoardContent.FilteredEmpty
        PullRequestsCard.CurrentProjectUnavailable -> PullRequestBoardContent.CurrentProjectUnavailable
        PullRequestsCard.Error -> PullRequestBoardContent.Error
    }
}

private fun badgeForPendingTarget(targetColumn: PullRequestBoardColumn, originalBadge: PullRequestBoardBadge): PullRequestBoardBadge {
    return when (targetColumn) {
        PullRequestBoardColumn.Draft,
        PullRequestBoardColumn.PendingReview,
        PullRequestBoardColumn.RequiresChanges -> PullRequestBoardBadge.None
        PullRequestBoardColumn.Resolved -> originalBadge
    }
}

private fun isOlderResolved(card: PullRequestBoardCard, now: Instant, resolvedWindow: Duration): Boolean {
    if (card.column != PullRequestBoardColumn.Resolved) {
        return false
    }
    return card.row.pullRequest.summary.updatedOn < now - resolvedWindow
}

private fun emptyBoardColumns(): List<PullRequestBoardColumnState> {
    return PullRequestBoardColumn.entries.map { column ->
        PullRequestBoardColumnState(column = column, cards = emptyList())
    }
}

private val CARD_ORDER: Comparator<PullRequestBoardCard> =
    compareByDescending<PullRequestBoardCard> { card -> card.row.pullRequest.summary.updatedOn }
        .thenByDescending { card -> card.row.pullRequest.summary.id }