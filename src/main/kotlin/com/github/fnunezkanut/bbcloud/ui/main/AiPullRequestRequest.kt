package com.github.fnunezkanut.bbcloud.ui.main

/**
 * The pull request facts the "Explain this PR with AI" and "Review this PR with AI" prompts need. No IntelliJ types,
 * so it can be unit tested.
 */
data class AiPullRequestRequest(
    val pullRequestId: Long,
    val title: String,
    val webUrl: String,
    val sourceBranch: String,
    val destinationBranch: String,
    val description: String?
)