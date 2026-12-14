package com.github.fnunezkanut.bbcloud.git

/**
 * Pure decisions that give a pull request worktree branch an upstream, so ahead/behind, `git pull` and `git push` work
 * in the worktree without extra setup.
 *
 * The worktree branch is created from `FETCH_HEAD`, which is a plain commit, so git's `branch.autoSetupMerge` never
 * configures tracking for it. The upstream is set in a separate step, and only when the branch has none, so an
 * upstream the user chose is never replaced.
 */
object WorktreeBranchTracking {
    private const val HEADS_PREFIX = "refs/heads/"

    /**
     * The forced refspec that fetches [branch] from [remoteName] into its remote-tracking ref. Naming the destination
     * explicitly keeps the remote-tracking ref current even when the remote's configured fetch refspec does not cover
     * [branch], for example in a single-branch clone.
     */
    fun fetchRefspec(remoteName: String, branch: String): String {
        return "+$HEADS_PREFIX$branch:${remoteTrackingRef(remoteName = remoteName, branch = branch)}"
    }

    /** The full remote-tracking ref of [branch]; the full form cannot be confused with a local branch named `<remote>/<branch>`. */
    fun remoteTrackingRef(remoteName: String, branch: String): String {
        return "refs/remotes/$remoteName/$branch"
    }

    /** The full local ref of [branch], used to read its configured upstream. */
    fun localRef(branch: String): String {
        return "$HEADS_PREFIX$branch"
    }

    /**
     * Returns whether the upstream should be set, given the output of `git for-each-ref --format=%(upstream)` for the
     * branch. Only an empty upstream qualifies: a configured upstream, including one that is gone, is the user's choice
     * and is kept. A null [upstreamOutput] (the read failed) never qualifies, so a failed read changes nothing.
     */
    fun needsUpstream(upstreamOutput: String?): Boolean {
        if (upstreamOutput == null) {
            return false
        }
        return GitCommandOutput.lastOutputLine(combinedOutput = upstreamOutput) == null
    }
}