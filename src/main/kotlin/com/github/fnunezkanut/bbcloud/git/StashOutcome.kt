package com.github.fnunezkanut.bbcloud.git

/** The outcome of stashing one work tree before it is removed. */
sealed interface StashOutcome {
    /** Changes were saved in a new stash entry. */
    data object Stashed : StashOutcome

    /** Git had nothing to stash; the work tree can be removed without a new stash entry. */
    data object NothingToStash : StashOutcome

    /** Git could not stash, so the work tree must stay in place. */
    data class Failed(val output: String, val cause: Throwable? = null) : StashOutcome
}