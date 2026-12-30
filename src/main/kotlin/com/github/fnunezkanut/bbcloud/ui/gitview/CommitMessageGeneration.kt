package com.github.fnunezkanut.bbcloud.ui.gitview

/** The outcome of [GitViewCommitMessageGenerator.generate]. */
sealed interface CommitMessageGeneration {
    /** The cleaned commit message. */
    data class Generated(val message: String) : CommitMessageGeneration

    /** kiro-cli refused the session because it is not logged in to Kiro. */
    data object NotLoggedIn : CommitMessageGeneration

    /** Any other failure, including an empty reply. */
    data object Failed : CommitMessageGeneration
}