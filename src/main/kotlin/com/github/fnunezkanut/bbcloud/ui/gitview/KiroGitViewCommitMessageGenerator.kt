package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.view.GitStagedChanges
import com.github.fnunezkanut.bbcloud.kiro.KiroCommitMessageCleaner
import com.github.fnunezkanut.bbcloud.kiro.KiroCommitMessagePrompt
import com.github.fnunezkanut.bbcloud.kiro.KiroOneShotReply
import com.github.fnunezkanut.bbcloud.kiro.OneShotReply
import com.intellij.openapi.diagnostic.logger
import kotlinx.coroutines.CoroutineScope

/**
 * Writes a commit message with a one-shot `kiro-cli acp` session (see [KiroOneShotReply]). The prompt, the diff and the
 * reply are never logged.
 */
internal class KiroGitViewCommitMessageGenerator(scope: CoroutineScope) : GitViewCommitMessageGenerator {
    private val oneShot = KiroOneShotReply(scope = scope)

    override suspend fun generate(changes: GitStagedChanges): CommitMessageGeneration {
        val prompt = KiroCommitMessagePrompt.build(files = changes.files, diff = changes.diff, diffTruncated = changes.diffTruncated)
        return when (val outcome = oneShot.run(prompt = prompt, purpose = "commit message")) {
            is OneShotReply.Reply -> {
                val message = KiroCommitMessageCleaner.clean(reply = outcome.text)
                if (message == null) {
                    LOG.info("kiro-cli returned an empty commit message")
                    CommitMessageGeneration.Failed
                } else {
                    CommitMessageGeneration.Generated(message = message)
                }
            }
            OneShotReply.NotLoggedIn -> {
                CommitMessageGeneration.NotLoggedIn
            }
            OneShotReply.NotSetUp, OneShotReply.Failed -> {
                CommitMessageGeneration.Failed
            }
        }
    }

    private companion object {
        val LOG = logger<KiroGitViewCommitMessageGenerator>()
    }
}