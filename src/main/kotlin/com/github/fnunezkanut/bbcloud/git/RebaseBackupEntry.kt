package com.github.fnunezkanut.bbcloud.git

import kotlin.time.Instant

/**
 * One snapshot "Rebase onto latest with AI" saved before it sent the prompt: the `HEAD` of pull request
 * [pullRequestId] at [createdAt], plus the uncommitted tracked changes of that moment when [wipRef] is set.
 *
 * A snapshot is one entry even though git stores it as a head ref and an optional `-wip` ref.
 */
data class RebaseBackupEntry(
    val pullRequestId: Long,
    val createdAt: Instant,
    val headRef: String,
    val headHash: String,
    val wipRef: String?,
    val wipHash: String?
)