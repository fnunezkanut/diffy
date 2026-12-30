package com.github.fnunezkanut.bbcloud.ui.pullrequest.create

import com.github.fnunezkanut.bbcloud.git.PullRequestBranchChangesReader
import com.github.fnunezkanut.bbcloud.kiro.KiroOneShotReply
import com.github.fnunezkanut.bbcloud.kiro.KiroPullRequestDescriptionCleaner
import com.github.fnunezkanut.bbcloud.kiro.KiroPullRequestDescriptionPrompt
import com.github.fnunezkanut.bbcloud.kiro.OneShotReply
import com.intellij.openapi.diagnostic.logger
import kotlinx.coroutines.CoroutineScope
import java.nio.file.Path

/**
 * Writes a pull request description from the branch changes with a one-shot kiro-cli session (see [KiroOneShotReply]).
 * The prompt, the diff and the reply are never logged.
 */
internal class KiroPullRequestDescriptionGenerator(
    scope: CoroutineScope,
    private val worktreePath: Path?,
    private val reader: PullRequestBranchChangesReader = PullRequestBranchChangesReader(),
    private val oneShot: KiroOneShotReply = KiroOneShotReply(scope = scope)
) : PullRequestDescriptionGenerator {
    override suspend fun generate(request: PullRequestDescriptionRequest): PullRequestDescriptionGeneration {
        if (worktreePath == null) {
            LOG.info("Pull request description generation stopped: no repository path")
            return PullRequestDescriptionGeneration.Failed
        }
        val changes = reader.read(
            worktreePath = worktreePath,
            sourceBranch = request.sourceBranch,
            destinationBranch = request.destinationBranch,
            maxDiffBytes = DESCRIPTION_MAX_DIFF_BYTES
        ) ?: return PullRequestDescriptionGeneration.Failed
        if (changes.files.isBlank()) {
            LOG.info("Pull request description generation stopped: no changes between the branches")
            return PullRequestDescriptionGeneration.NoChanges
        }
        val prompt = KiroPullRequestDescriptionPrompt.build(
            title = request.title,
            sourceBranch = request.sourceBranch,
            destinationBranch = request.destinationBranch,
            changes = changes
        )
        return when (val outcome = oneShot.run(prompt = prompt, purpose = "pull request description")) {
            is OneShotReply.Reply -> {
                val description = KiroPullRequestDescriptionCleaner.clean(reply = outcome.text)
                if (description == null) {
                    LOG.info("kiro-cli returned an empty pull request description")
                    PullRequestDescriptionGeneration.Failed
                } else {
                    PullRequestDescriptionGeneration.Generated(description = description)
                }
            }
            OneShotReply.NotLoggedIn -> {
                PullRequestDescriptionGeneration.NotLoggedIn
            }
            OneShotReply.NotSetUp, OneShotReply.Failed -> {
                PullRequestDescriptionGeneration.Failed
            }
        }
    }

    private companion object {
        val LOG = logger<KiroPullRequestDescriptionGenerator>()
        const val DESCRIPTION_MAX_DIFF_BYTES = 48 * 1024
    }
}