package com.github.fnunezkanut.bbcloud.ui.pullrequest.create

/** User-facing texts when Kiro could not write a pull request description; supplied by the session from the bundle. */
class NewPullRequestDescriptionGenerationMessages(
    val timedOut: (Int) -> String,
    val failed: () -> String,
    val notLoggedIn: () -> String,
    val noChanges: () -> String
) {
    companion object {
        val DEFAULT = NewPullRequestDescriptionGenerationMessages(
            timedOut = { seconds -> "timed out after $seconds s" },
            failed = { "generation failed" },
            notLoggedIn = { "not logged in" },
            noChanges = { "no changes" }
        )
    }
}