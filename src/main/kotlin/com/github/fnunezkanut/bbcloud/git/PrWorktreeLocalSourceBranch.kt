package com.github.fnunezkanut.bbcloud.git

import com.github.fnunezkanut.bbcloud.project.PullRequestWorktreeLayout
import com.intellij.openapi.diagnostic.logger
import git4idea.repo.GitRepository

/**
 * Resolves the local source branch of a pull request work tree: the legacy branch named like the pull request source
 * branch, or the separate `diffy/pr<N>__<branch>` alias (see [PrWorktreeBranchNaming]).
 *
 * The answer comes from the branch the work tree has checked out, so a setting change never moves an existing work
 * tree to another name. Outside a pull request work tree (for example the Current Project flow) the pull request
 * source branch is returned unchanged.
 */
object PrWorktreeLocalSourceBranch {
    /**
     * The local branch that holds the pull request source of the project at [projectBasePath] in [repository].
     *
     * The pull request number comes from the work tree folder. When the project is not a pull request work tree, or
     * the work tree has no checked-out alias, the pull request [sourceBranch] is returned.
     */
    fun resolve(projectBasePath: String?, repository: GitRepository, sourceBranch: String): String {
        val prNumber = PullRequestWorktreeLayout.prNumberFromProjectBasePath(projectBasePath = projectBasePath)
        if (prNumber == null) {
            return sourceBranch
        }
        val currentBranch = repository.currentBranchName
        val localBranch = PrWorktreeBranchNaming.resolveLocalSource(
            prNumber = prNumber,
            sourceBranch = sourceBranch,
            currentBranch = currentBranch,
            localBranchExists = { name -> repository.branches.findLocalBranch(name) != null }
        )
        if (localBranch != sourceBranch) {
            LOG.debug("Pull request #$prNumber work tree uses the local source branch $localBranch instead of $sourceBranch")
        }
        return localBranch
    }

    /** True when [localBranch] is the separate local branch of the pull request and not its source branch. */
    fun isAlias(localBranch: String, sourceBranch: String): Boolean {
        return localBranch != sourceBranch
    }

    private val LOG = logger<PrWorktreeLocalSourceBranch>()
}