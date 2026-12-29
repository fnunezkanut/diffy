package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.view.GitStagedChanges

/**
 * Writes a commit message for the staged changes. [generate] must be cancellable, and cancelling it must not wait for
 * the generator's own cleanup.
 */
fun interface GitViewCommitMessageGenerator {
    suspend fun generate(changes: GitStagedChanges): CommitMessageGeneration
}

/** The generator of unit tests and of IDEs without kiro-cli: it never writes a message. */
object NoGitViewCommitMessageGenerator : GitViewCommitMessageGenerator {
    override suspend fun generate(changes: GitStagedChanges): CommitMessageGeneration {
        return CommitMessageGeneration.Failed
    }
}