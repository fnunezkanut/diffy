package com.github.fnunezkanut.bbcloud.ui.pullrequest.board

/** The four PR Kanban columns in display order. */
enum class PullRequestBoardColumn(val titleKey: String) {
    Draft("board.column.draft"),
    PendingReview("board.column.pendingReview"),
    RequiresChanges("board.column.requiresChanges"),
    Resolved("board.column.resolved")
}