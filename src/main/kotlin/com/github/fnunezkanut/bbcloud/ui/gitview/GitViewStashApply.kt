package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.view.GitStashEntry

/** What the Apply Stash dialog returns on OK. */
data class StashApplyChoice(val deleteAfterApplying: Boolean)

/**
 * One confirmed stash apply. [hash] is the stash commit the user clicked, used to detect that [selector] moved when the
 * stash list changed. [message] is the display text from [stashDisplayMessage].
 */
data class StashApplyRequest(val selector: String, val hash: String, val message: String, val deleteAfterApplying: Boolean)

/**
 * One confirmed stash deletion. [hash] is the stash commit the user clicked, used to detect that [selector] moved when
 * the stash list changed. [message] is the display text from [stashDisplayMessage].
 */
data class StashDeletionRequest(val selector: String, val hash: String, val message: String)

/** The stash message to show to the user: trimmed, or the selector when the message is blank. */
fun stashDisplayMessage(entry: GitStashEntry): String {
    val message = entry.message.trim()
    return message.ifEmpty { entry.selector }
}

/** The bundle key of the warning for an unfinished git operation, or null when none is in progress. */
fun stashOperationWarningKey(state: GitOperationState): String? {
    return when (state) {
        GitOperationState.NONE -> null
        GitOperationState.REBASING -> "gitView.stash.apply.dialog.warning.rebasing"
        GitOperationState.MERGING -> "gitView.stash.apply.dialog.warning.merging"
        GitOperationState.CHERRY_PICKING -> "gitView.stash.apply.dialog.warning.cherryPicking"
        GitOperationState.REVERTING -> "gitView.stash.apply.dialog.warning.reverting"
    }
}