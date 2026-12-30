package com.github.fnunezkanut.bbcloud.ui.pullrequest.create

/** What the description is written for: the form's current title and branch pair. */
data class PullRequestDescriptionRequest(val title: String, val sourceBranch: String, val destinationBranch: String)

/** The outcome of [PullRequestDescriptionGenerator.generate]. */
sealed interface PullRequestDescriptionGeneration {
    /** The cleaned Markdown description. */
    data class Generated(val description: String) : PullRequestDescriptionGeneration

    /** kiro-cli refused the session because it is not logged in to Kiro. */
    data object NotLoggedIn : PullRequestDescriptionGeneration

    /** The branches hold no changes to describe. */
    data object NoChanges : PullRequestDescriptionGeneration

    /** Any other failure, including an empty reply. */
    data object Failed : PullRequestDescriptionGeneration
}

/** Writes a pull request description. [generate] must be cancellable and must not wait for the generator's own cleanup. */
fun interface PullRequestDescriptionGenerator {
    suspend fun generate(request: PullRequestDescriptionRequest): PullRequestDescriptionGeneration
}

/** A generator that always fails, for tests and defaults. */
object NoPullRequestDescriptionGenerator : PullRequestDescriptionGenerator {
    override suspend fun generate(request: PullRequestDescriptionRequest): PullRequestDescriptionGeneration {
        return PullRequestDescriptionGeneration.Failed
    }
}