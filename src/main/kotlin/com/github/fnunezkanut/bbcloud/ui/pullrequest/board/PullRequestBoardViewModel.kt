package com.github.fnunezkanut.bbcloud.ui.pullrequest.board

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestAction
import com.github.fnunezkanut.bbcloud.settings.PullRequestListFilter
import com.github.fnunezkanut.bbcloud.settings.PullRequestProjectScope
import com.github.fnunezkanut.bbcloud.settings.PullRequestUserScope
import com.github.fnunezkanut.bbcloud.ui.pullrequests.PullRequestListKey
import com.github.fnunezkanut.bbcloud.ui.pullrequests.PullRequestSourceState
import com.github.fnunezkanut.bbcloud.ui.pullrequests.PullRequestsUiState
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.logger
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Orchestrates the PR Kanban board. The listing comes from the shared Pull Requests view model; only the board filter,
 * search, resolved window and optimistic draft moves are owned here.
 */
class PullRequestBoardViewModel(
    private val actions: PullRequestBoardActions,
    initialFilter: PullRequestListFilter,
    private val onFilterChanged: (PullRequestListFilter) -> Unit,
    private val organizationUrl: () -> String?,
    private val coroutineScope: CoroutineScope,
    private val clock: () -> Instant = { Clock.System.now() },
    private val runOnEdt: (() -> Unit) -> Unit = { block ->
        ApplicationManager.getApplication().invokeLater(block)
    },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private var lastListing: PullRequestsUiState = PullRequestsUiState()
    private var isNotConfigured: Boolean = false
    private var filter: PullRequestListFilter = initialFilter
    private var searchText: String = ""
    private var isShowingOlderResolved: Boolean = false
    private var pendingMoves: Map<PullRequestListKey, PendingBoardMove> = emptyMap()
    private var successfulMoveKeys: Set<PullRequestListKey> = emptySet()

    val state: MutableState<PullRequestBoardUiState> = mutableStateOf(
        buildPullRequestBoard(
            listing = lastListing,
            isNotConfigured = isNotConfigured,
            filter = filter,
            searchText = searchText,
            isShowingOlderResolved = isShowingOlderResolved,
            pendingMoves = pendingMoves,
            organizationUrl = organizationUrl(),
            now = clock()
        )
    )

    /** Receives the shared listing and reconciles any optimistic draft moves against it. */
    fun onListingChanged(listing: PullRequestsUiState, isNotConfigured: Boolean) {
        lastListing = listing
        this.isNotConfigured = isNotConfigured
        pendingMoves = resolvePendingMoves(pendingMoves = pendingMoves, listing = listing)
        successfulMoveKeys = successfulMoveKeys.intersect(pendingMoves.keys)
        val isReloadInProgress = listing.sourceStates.values.any { sourceState ->
            sourceState is PullRequestSourceState.Loading
        }
        if (!isReloadInProgress && successfulMoveKeys.isNotEmpty()) {
            // A successful write whose reload ended without the listing ever agreeing must not leave a stuck card.
            LOG.info(
                "PR Kanban reload finished; clearing ${successfulMoveKeys.size} pending move(s) " +
                    "whose listing state did not change"
            )
            pendingMoves = pendingMoves.filterKeys { key -> key !in successfulMoveKeys }
            successfulMoveKeys = emptySet()
        }
        recompute()
    }

    fun onUserScopeChanged(userScope: PullRequestUserScope) {
        LOG.info("User changed the user scope dropdown on the PR Kanban board: userScope=$userScope")
        updateFilter(filter = filter.copy(userScope = userScope))
    }

    fun onProjectScopeChanged(projectScope: PullRequestProjectScope) {
        LOG.info("User changed the project scope dropdown on the PR Kanban board: projectScope=$projectScope")
        updateFilter(filter = filter.copy(projectScope = projectScope))
    }

    fun onExcludeApprovedByMeChanged(checked: Boolean) {
        LOG.info("User toggled Exclude Approved by me on the PR Kanban board: checked=$checked")
        updateFilter(filter = filter.copy(excludeApprovedByMe = checked))
    }

    fun onSearchTextChanged(text: String) {
        LOG.info("User changed the PR Kanban search: length=${text.length}")
        searchText = text
        recompute()
    }

    fun onShowOlderResolvedChanged(show: Boolean) {
        LOG.info("User toggled older resolved pull requests on the PR Kanban board: show=$show")
        isShowingOlderResolved = show
        recompute()
    }

    fun onOpenTitle(card: PullRequestBoardCard) {
        LOG.info("User opened pull request #${card.key.id} from the PR Kanban board (${card.column})")
        actions.openTitle(card.row.pullRequest)
    }

    fun onOpenRepository(card: PullRequestBoardCard) {
        LOG.info("User opened the repository of pull request #${card.key.id} from the PR Kanban board (${card.column})")
        actions.openRepository(card.row.pullRequest)
    }

    fun onRefreshClicked() {
        LOG.info("User clicked Refresh on the PR Kanban board")
        actions.refresh()
    }

    fun onCreatePullRequestClicked() {
        LOG.info("User clicked Create Pull Request on the PR Kanban board")
        actions.createPullRequest()
    }

    fun onGoToSettings() {
        LOG.info("User clicked Go to Settings on the PR Kanban board")
        actions.goToSettings()
    }

    fun onCardDropped(card: PullRequestBoardCard, target: PullRequestBoardColumn) {
        requestMove(card = card, target = target, source = "drop")
    }

    fun onMoveRequested(card: PullRequestBoardCard, target: PullRequestBoardColumn) {
        requestMove(card = card, target = target, source = "hover action")
    }

    private fun requestMove(card: PullRequestBoardCard, target: PullRequestBoardColumn, source: String) {
        val action = boardMoveAction(from = card.column, to = target)
        if (action == null || !isDraggable(card = card)) {
            LOG.info(
                "PR Kanban move rejected from $source: pull request #${card.key.id}, " +
                    "${card.column} -> $target"
            )
            return
        }
        LOG.info(
            "User moved pull request #${card.key.id} from ${card.column} to $target " +
                "on the PR Kanban board ($action)"
        )
        pendingMoves = pendingMoves + (
            card.key to PendingBoardMove(
                key = card.key,
                targetColumn = target,
                expectsDraft = action == PullRequestAction.MarkAsDraft
            )
        )
        successfulMoveKeys = successfulMoveKeys - card.key
        recompute()
        coroutineScope.launch(ioDispatcher) {
            val result = actions.changeDraftState(pullRequest = card.row.pullRequest, action = action)
            runOnEdt {
                onMoveFinished(card = card, action = action, result = result)
            }
        }
    }

    private fun onMoveFinished(card: PullRequestBoardCard, action: PullRequestAction, result: BoardMoveResult) {
        when (result) {
            BoardMoveResult.Success -> {
                successfulMoveKeys = successfulMoveKeys + card.key
                LOG.info(
                    "PR Kanban move succeeded for pull request #${card.key.id} ($action); " +
                        "reloading the listing"
                )
                actions.reloadAfterMove()
            }
            BoardMoveResult.NoLongerApplicable -> {
                pendingMoves = pendingMoves - card.key
                successfulMoveKeys = successfulMoveKeys - card.key
                recompute()
                LOG.info(
                    "PR Kanban move no longer applies to pull request #${card.key.id}; " +
                        "reloading the listing"
                )
                actions.reloadAfterMove()
            }
            is BoardMoveResult.Failed -> {
                pendingMoves = pendingMoves - card.key
                successfulMoveKeys = successfulMoveKeys - card.key
                recompute()
                actions.notifyMoveFailed(
                    pullRequest = card.row.pullRequest,
                    action = action,
                    message = result.message
                )
                LOG.warn(
                    "PR Kanban move failed for pull request #${card.key.id} ($action): " +
                        (result.message ?: "no Bitbucket error message")
                )
            }
        }
    }

    private fun updateFilter(filter: PullRequestListFilter) {
        this.filter = filter
        onFilterChanged(filter)
        recompute()
    }

    private fun recompute() {
        state.value = buildPullRequestBoard(
            listing = lastListing,
            isNotConfigured = isNotConfigured,
            filter = filter,
            searchText = searchText,
            isShowingOlderResolved = isShowingOlderResolved,
            pendingMoves = pendingMoves,
            organizationUrl = organizationUrl(),
            now = clock()
        )
        val counts = state.value.columns.joinToString { column ->
            "${column.column}=${column.cards.size}"
        }
        LOG.debug("PR Kanban board rebuilt: $counts")
    }

    companion object {
        private val LOG = logger<PullRequestBoardViewModel>()
    }
}