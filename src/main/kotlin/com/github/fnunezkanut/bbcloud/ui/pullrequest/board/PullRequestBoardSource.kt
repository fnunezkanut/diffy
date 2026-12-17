package com.github.fnunezkanut.bbcloud.ui.pullrequest.board

import androidx.compose.runtime.State
import com.github.fnunezkanut.bbcloud.ui.otherprojects.WorkspaceHeaderState
import com.github.fnunezkanut.bbcloud.ui.pullrequests.PullRequestsUiState

/** The live Pull Requests listing and its flows, as the PR Kanban board reads them. Implemented by DiffyToolWindowPanel. */
interface PullRequestBoardSource {
    val listingState: State<PullRequestsUiState>
    val isNotConfigured: State<Boolean>

    /** Workspace name and URL, refresh enabled, create pull request visible. */
    val headerState: State<WorkspaceHeaderState>

    fun avatarIconFor(url: String?, fallback: javax.swing.Icon): javax.swing.Icon

    /** Creates the tool window content when needed and loads the listing with IfStale when it never loaded. */
    fun ensureLoaded()

    val actions: PullRequestBoardActions
}