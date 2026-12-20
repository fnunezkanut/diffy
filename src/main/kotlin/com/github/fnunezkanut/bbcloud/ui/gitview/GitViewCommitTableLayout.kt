package com.github.fnunezkanut.bbcloud.ui.gitview

/** The columns of the Visual Git commit table whose widths can be resized. */
enum class GitViewCommitColumn {
    GRAPH,
    DATE,
    AUTHOR,
    COMMIT,
    DESCRIPTION
}

/**
 * The persisted widths of the Visual Git commit table, in logical dp. Graph is also bounded below by the width its
 * lanes need, and [DESCRIPTION_WIDTH_AUTOMATIC] makes an untouched Description fill the remaining viewport.
 */
data class GitViewCommitTableLayout(
    val graphWidthDp: Int = DEFAULT_GRAPH_WIDTH_DP,
    val dateWidthDp: Int = DEFAULT_DATE_WIDTH_DP,
    val authorWidthDp: Int = DEFAULT_AUTHOR_WIDTH_DP,
    val commitWidthDp: Int = DEFAULT_COMMIT_WIDTH_DP,
    val descriptionWidthDp: Int = DESCRIPTION_WIDTH_AUTOMATIC
) {
    /** The stored width of [column]. A Description value of [DESCRIPTION_WIDTH_AUTOMATIC] means automatic sizing. */
    fun widthDp(column: GitViewCommitColumn): Int {
        return when (column) {
            GitViewCommitColumn.GRAPH -> graphWidthDp
            GitViewCommitColumn.DATE -> dateWidthDp
            GitViewCommitColumn.AUTHOR -> authorWidthDp
            GitViewCommitColumn.COMMIT -> commitWidthDp
            GitViewCommitColumn.DESCRIPTION -> descriptionWidthDp
        }
    }

    /** Returns a layout with [column] set to the clamped [widthDp]; all other column choices are preserved. */
    fun withWidthDp(column: GitViewCommitColumn, widthDp: Int): GitViewCommitTableLayout {
        return when (column) {
            GitViewCommitColumn.GRAPH -> {
                copy(graphWidthDp = widthDp.coerceIn(MIN_GRAPH_WIDTH_DP, MAX_GRAPH_WIDTH_DP))
            }
            GitViewCommitColumn.DATE -> {
                copy(dateWidthDp = widthDp.coerceIn(MIN_DATE_WIDTH_DP, MAX_DATE_WIDTH_DP))
            }
            GitViewCommitColumn.AUTHOR -> {
                copy(authorWidthDp = widthDp.coerceIn(MIN_AUTHOR_WIDTH_DP, MAX_AUTHOR_WIDTH_DP))
            }
            GitViewCommitColumn.COMMIT -> {
                copy(commitWidthDp = widthDp.coerceIn(MIN_COMMIT_WIDTH_DP, MAX_COMMIT_WIDTH_DP))
            }
            GitViewCommitColumn.DESCRIPTION -> {
                copy(
                    descriptionWidthDp = widthDp.coerceIn(MIN_DESCRIPTION_WIDTH_DP, MAX_DESCRIPTION_WIDTH_DP)
                )
            }
        }
    }

    /**
     * Returns a layout with [column] moved by [deltaDp]. An automatic Description starts from its nominal explicit
     * width so a drag always produces a concrete saved width. Graph callers that know the lane minimum should use
     * [withWidthDp] from their effective rendered width instead.
     */
    fun resizedByDp(column: GitViewCommitColumn, deltaDp: Int): GitViewCommitTableLayout {
        val currentWidth = if (column == GitViewCommitColumn.DESCRIPTION && descriptionWidthDp == DESCRIPTION_WIDTH_AUTOMATIC) {
            DEFAULT_DESCRIPTION_WIDTH_DP
        } else {
            widthDp(column = column)
        }
        return withWidthDp(column = column, widthDp = currentWidth + deltaDp)
    }

    /** Clamps persisted values, preserving [DESCRIPTION_WIDTH_AUTOMATIC] as the one valid automatic value. */
    fun sanitized(): GitViewCommitTableLayout {
        val sanitizedDescription = if (descriptionWidthDp == DESCRIPTION_WIDTH_AUTOMATIC) {
            DESCRIPTION_WIDTH_AUTOMATIC
        } else {
            descriptionWidthDp.coerceIn(MIN_DESCRIPTION_WIDTH_DP, MAX_DESCRIPTION_WIDTH_DP)
        }
        return copy(
            graphWidthDp = graphWidthDp.coerceIn(MIN_GRAPH_WIDTH_DP, MAX_GRAPH_WIDTH_DP),
            dateWidthDp = dateWidthDp.coerceIn(MIN_DATE_WIDTH_DP, MAX_DATE_WIDTH_DP),
            authorWidthDp = authorWidthDp.coerceIn(MIN_AUTHOR_WIDTH_DP, MAX_AUTHOR_WIDTH_DP),
            commitWidthDp = commitWidthDp.coerceIn(MIN_COMMIT_WIDTH_DP, MAX_COMMIT_WIDTH_DP),
            descriptionWidthDp = sanitizedDescription
        )
    }

    /** The Graph width after applying the width required by the currently visible lanes. */
    fun resolvedGraphWidthDp(laneMinimumWidthDp: Int): Int {
        return maxOf(graphWidthDp, laneMinimumWidthDp, MIN_GRAPH_WIDTH_DP)
    }

    /**
     * Resolves Description against the space left after the other columns. An automatic Description fills that space,
     * or uses [MIN_DESCRIPTION_WIDTH_DP] when the fixed columns already overflow the viewport. An explicit width is
     * returned unchanged.
     */
    fun resolvedDescriptionWidthDp(availableWidthDp: Int, graphWidthDp: Int, showCommitHashes: Boolean): Int {
        if (descriptionWidthDp != DESCRIPTION_WIDTH_AUTOMATIC) {
            return descriptionWidthDp
        }
        val fixedWidth = graphWidthDp + dateWidthDp + authorWidthDp + if (showCommitHashes) commitWidthDp else 0
        return (availableWidthDp - fixedWidth).coerceAtLeast(MIN_DESCRIPTION_WIDTH_DP)
    }

    /** The total table width, including an automatic Description, before any trailing empty viewport space. */
    fun visibleWidthDp(availableWidthDp: Int, graphLaneMinimumWidthDp: Int, showCommitHashes: Boolean): Int {
        val graphWidth = resolvedGraphWidthDp(laneMinimumWidthDp = graphLaneMinimumWidthDp)
        val descriptionWidth = resolvedDescriptionWidthDp(
            availableWidthDp = availableWidthDp,
            graphWidthDp = graphWidth,
            showCommitHashes = showCommitHashes
        )
        val optionalCommitWidth = if (showCommitHashes) commitWidthDp else 0
        return graphWidth + dateWidthDp + authorWidthDp + optionalCommitWidth + descriptionWidth
    }

    companion object {
        /** One 14 dp graph lane plus 8 dp of horizontal padding. */
        internal const val DEFAULT_GRAPH_WIDTH_DP = 22
        internal const val MIN_GRAPH_WIDTH_DP = 22
        internal const val MAX_GRAPH_WIDTH_DP = 320

        internal const val DEFAULT_DATE_WIDTH_DP = 150
        internal const val MIN_DATE_WIDTH_DP = 100
        internal const val MAX_DATE_WIDTH_DP = 400

        internal const val DEFAULT_AUTHOR_WIDTH_DP = 180
        internal const val MIN_AUTHOR_WIDTH_DP = 100
        internal const val MAX_AUTHOR_WIDTH_DP = 600

        internal const val DEFAULT_COMMIT_WIDTH_DP = 70
        internal const val MIN_COMMIT_WIDTH_DP = 60
        internal const val MAX_COMMIT_WIDTH_DP = 200

        /** Stored in place of a Description width until the user chooses one; the table then fills the viewport. */
        internal const val DESCRIPTION_WIDTH_AUTOMATIC = 0
        internal const val DEFAULT_DESCRIPTION_WIDTH_DP = 400
        internal const val MIN_DESCRIPTION_WIDTH_DP = 120
        internal const val MAX_DESCRIPTION_WIDTH_DP = 2_000
    }
}