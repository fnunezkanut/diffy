package com.github.fnunezkanut.bbcloud.git.view

import com.github.fnunezkanut.bbcloud.git.WorktreeEntry

/** Which commits the git view lists: local branches, tags and HEAD, plus remote-tracking refs when [includeRemotes] is true. */
data class HistoryScope(val includeRemotes: Boolean)

/**
 * The order of the commit list: by commit date (`--date-order`), or ancestors after descendants (`--topo-order`).
 * Ancestor order can need a larger walk before git prints the first commit, especially without a commit-graph file,
 * so its first page can be slower on large repositories; the reads keep the 60 s timeout of `GitViewProcessRunner`.
 */
enum class HistoryOrder {
    DATE,
    ANCESTOR
}

/** The outcome of one git view read or write. The data source never throws for git failures. */
sealed interface GitViewResult<out T> {
    data class Success<T>(val value: T) : GitViewResult<T>

    data class Failure(val message: String) : GitViewResult<Nothing>
}

/** The identity `git commit` will record, from `git config user.name` and `user.email`. Either part may be blank. */
data class GitCommitAuthor(val name: String, val email: String)

/** Whether `git branch -d` would accept a branch. [UNKNOWN] when the check failed. */
enum class BranchMergeState {
    MERGED,
    UNMERGED,
    UNKNOWN
}

/** One local branch to push and the branch it becomes on the remote. */
data class GitPushBranch(val local: String, val remoteBranch: String, val setUpstream: Boolean)

/** How the remote answered for one pushed ref (`git push --porcelain`). */
data class GitPushRefStatus(val localBranch: String, val accepted: Boolean, val upToDate: Boolean, val summary: String)

/** The outcome of [GitViewDataSource.pushBranches]. */
data class GitPushOutcome(val refs: List<GitPushRefStatus>, val trackingFailures: List<String>, val tagsPushed: Boolean?)

/** How far [GitViewDataSource.renameRemoteBranch] got. Failures carry git's error line. */
sealed interface RemoteRenameOutcome {
    /** The new remote branch exists, the old one is gone, and the local branch tracks the new one. */
    data object Renamed : RemoteRenameOutcome

    /** Nothing changed on the remote: the fetch or the copy failed (for example the new name already exists there). */
    data class NotCopied(val reason: String) : RemoteRenameOutcome

    /** The new remote branch was created, but the old one was kept (it moved on the remote, or deleting it was refused). */
    data class OldKept(val reason: String) : RemoteRenameOutcome

    /** The remote was renamed, but the local upstream could not be changed. */
    data class UpstreamNotSet(val reason: String) : RemoteRenameOutcome
}

/** The successful outcome of [GitViewDataSource.pull]: whether git reported that the branch was already up to date. */
data class GitPullOutcome(val upToDate: Boolean)

/** Everything the git view reads from and writes to one repository. */
interface GitViewDataSource {
    /** Lists the commits of [scope]; [order] selects `--date-order` or `--topo-order`. */
    suspend fun loadCommits(scope: HistoryScope, order: HistoryOrder, limit: Int, skip: Int, remoteNames: List<String>): GitViewResult<List<GitLogCommit>>

    suspend fun loadRemoteNames(): GitViewResult<List<String>>

    /**
     * Fetches the primary remote (`origin`, otherwise the first configured remote) with its configured refspec and
     * prunes stale remote-tracking refs. Runs unattended: it never prompts, changes local branches, or touches the
     * working tree. A repository without a remote is a successful no-op.
     */
    suspend fun fetchRemote(): GitViewResult<Unit>

    /** The fetch and push URLs of every remote that has one, by remote name (`git remote -v`). */
    suspend fun loadRemoteUrls(): GitViewResult<Map<String, List<String>>>

    /** The push URL of every remote (falling back to its fetch URL), by remote name (`git remote -v`). */
    suspend fun loadRemotePushUrls(): GitViewResult<Map<String, String>>

    suspend fun loadRefs(remoteNames: List<String>): GitViewResult<List<GitRefEntry>>

    /**
     * The hashes of at most [limit] commits on the first-parent history of [refNames] (full ref names such as
     * `refs/remotes/origin/main`). An empty [refNames] returns an empty set without running git.
     */
    suspend fun loadFirstParentHistory(refNames: List<String>, limit: Int): GitViewResult<Set<String>>

    /**
     * The hashes of at most [limit] commits that are reachable from a local branch but from no remote-tracking branch
     * (`git rev-list --branches --not --remotes`). An empty [remoteNames] returns an empty set without running git:
     * without a remote nothing can be pushed.
     */
    suspend fun loadUnpushedHashes(remoteNames: List<String>, limit: Int): GitViewResult<Set<String>>

    /**
     * The hashes of at most [limit] commits that are reachable from a remote-tracking branch but from no local branch
     * (`git rev-list --remotes --not --branches`). An empty [remoteNames] returns an empty set without running git.
     */
    suspend fun loadRemoteOnlyHashes(remoteNames: List<String>, limit: Int): GitViewResult<Set<String>>

    suspend fun loadStashes(): GitViewResult<List<GitStashEntry>>

    /**
     * The full commit hash that the stash [selector] (`stash@{N}`) currently points at
     * (`git rev-parse --verify --quiet <selector>^{commit}`). A selector that is not `stash@{N}` fails without running git.
     */
    suspend fun resolveStash(selector: String): GitViewResult<String>

    /** `git stash apply <selector>`: applies the stash to the working copy and keeps the entry. An invalid [selector] fails without running git. */
    suspend fun applyStash(selector: String): GitViewResult<Unit>

    /**
     * `git stash push` limited to [paths] (repository-relative, as in the status entries): their index and working tree
     * changes go into one stash entry and the paths return to `HEAD`; other files are untouched. [message] is optional.
     * An empty [paths] fails without running git, because git would then stash everything.
     */
    suspend fun stash(message: String, paths: List<String>): GitViewResult<Unit>

    /** `git stash drop <selector>`: deletes one stash entry. An invalid [selector] fails without running git. */
    suspend fun dropStash(selector: String): GitViewResult<Unit>

    suspend fun loadStatus(): GitViewResult<GitStatusSnapshot>

    suspend fun loadWorktrees(): GitViewResult<List<WorktreeEntry>>

    suspend fun stage(paths: List<String>): GitViewResult<Unit>

    /** [isInitialRepository] selects `git rm --cached`, because `git restore --staged` needs a `HEAD` commit. */
    suspend fun unstage(paths: List<String>, isInitialRepository: Boolean): GitViewResult<Unit>

    /**
     * `git restore --source=HEAD --staged --worktree -- <paths>`. Callers must filter out untracked and index-added
     * paths: git fails on an untracked path, and silently deletes an index-added file from disk.
     */
    suspend fun discardChanges(paths: List<String>): GitViewResult<Unit>

    /**
     * The subset of [paths] that exist in [revision] according to `git ls-tree`. An empty [paths] returns an empty set
     * without running git. A revision that would be read as an option fails without running git.
     */
    suspend fun loadPathsInRevision(revision: String, paths: List<String>): GitViewResult<Set<String>>

    /** `git worktree prune`: forgets worktrees whose folder no longer exists. It never deletes a folder. */
    suspend fun pruneWorktrees(): GitViewResult<Unit>

    /** The identity `git commit` records, from the git config. A key that is not set gives a blank part. */
    suspend fun loadCommitAuthor(): GitViewResult<GitCommitAuthor>

    /** The raw message of `HEAD` (`git log -1 --format=%B HEAD`), trailing newlines trimmed. */
    suspend fun loadHeadCommitMessage(): GitViewResult<String>

    /**
     * The full message and the files changed by the commit [hash]: against the first parent for a merge commit, every
     * file for a root commit. Needs git 2.31 or newer (`--diff-merges=first-parent`). An invalid [hash] fails without running git.
     */
    suspend fun loadCommitDetail(hash: String): GitViewResult<GitCommitDetail>

    /**
     * `git commit` of the staged changes with [message]; [amend] rewrites the last commit. On success the value is the
     * number of files in the resulting `HEAD` commit (0 when the count read failed).
     */
    suspend fun commit(message: String, amend: Boolean): GitViewResult<Int>

    /** Pushes `HEAD` to [branch] on [remote], optionally setting the upstream. It never forces. */
    suspend fun push(remote: String, branch: String, setUpstream: Boolean): GitViewResult<Unit>

    /**
     * `git pull --no-edit <remote> <branch>` into the current branch of this data source's fixed repository root. No
     * merge or rebase option is passed, so git applies the user's pull.rebase, branch.<name>.rebase and pull.ff config.
     * Never forces. Invalid remote or branch names fail without running git. On success the value tells whether git
     * reported that the branch was already up to date.
     */
    suspend fun pull(remote: String, branch: String): GitViewResult<GitPullOutcome>

    /**
     * Pushes the selected [branches] to [remote] in one `git push --porcelain`, then sets the upstream locally for the
     * accepted branches whose [GitPushBranch.setUpstream] is true, then pushes all tags when [pushAllTags] is true.
     * Never forces. Returns [GitViewResult.Failure] only when git produced no per-ref result at all (for example a
     * connection, authentication or pre-push hook failure); per-ref rejections are reported in [GitPushOutcome].
     */
    suspend fun pushBranches(remote: String, branches: List<GitPushBranch>, pushAllTags: Boolean): GitViewResult<GitPushOutcome>

    /**
     * `git branch -d` (or `-D` when [force]) of the local branch [name]. A name that is blank or starts with `-` fails
     * without running git.
     */
    suspend fun deleteLocalBranch(name: String, force: Boolean): GitViewResult<Unit>

    /**
     * `git push <remote> --delete refs/heads/<branch>`; git also removes the remote-tracking ref. When the push fails and
     * `git ls-remote` shows the branch is already gone on the server, the stale remote-tracking ref is removed and the
     * result is a success.
     */
    suspend fun deleteRemoteBranch(remote: String, branch: String): GitViewResult<Unit>

    /**
     * Renames [oldBranch] to [newBranch] on [remote], then points [localBranch] at the new remote-tracking branch.
     * Fetches the old branch, copies its remote commit with an empty lease, deletes the old branch with a lease on
     * that commit, and sets the upstream. Never forces and never pushes local commits; a pre-push hook may reject the
     * copy. The result says how far the sequence got: [RemoteRenameOutcome.NotCopied],
     * [RemoteRenameOutcome.OldKept], [RemoteRenameOutcome.UpstreamNotSet] or [RemoteRenameOutcome.Renamed].
     */
    suspend fun renameRemoteBranch(remote: String, oldBranch: String, newBranch: String, localBranch: String): GitViewResult<RemoteRenameOutcome>

    /**
     * Creates local branch [name] at [startPoint]. With [checkout] true runs `git checkout -b`; otherwise `git branch`.
     * Blank/option-like names or start points, and names that are not valid refs, fail without running git.
     */
    suspend fun createBranch(name: String, startPoint: String, checkout: Boolean): GitViewResult<Unit>

    /**
     * `git branch -m <old> <new>`. Never uses `-M`. Invalid or option-like names fail without running git.
     */
    suspend fun renameBranch(oldName: String, newName: String): GitViewResult<Unit>

    /**
     * Creates the lightweight local tag [name] at [commitHash]. Never forces, moves an existing tag, or changes the
     * working tree. Invalid names and non-commit-hash targets fail without running git.
     */
    suspend fun createTag(name: String, commitHash: String): GitViewResult<Unit>

    /** Deletes the local tag [name] with `git tag -d`. Invalid names fail without running git. */
    suspend fun deleteLocalTag(name: String): GitViewResult<Unit>

    /**
     * `git push <remote> --delete refs/tags/<name>`. When the push fails and `git ls-remote` shows the tag is already
     * gone on the server, the result is a success.
     */
    suspend fun deleteRemoteTag(remote: String, name: String): GitViewResult<Unit>

    /**
     * `git checkout <name>` of the existing local branch [name] in this data source's fixed repository root. Never
     * forces and never creates a branch. Blank/option-like/invalid names fail without running git.
     */
    suspend fun checkoutBranch(name: String): GitViewResult<Unit>

    /**
     * `git checkout --detach`: detaches HEAD at the current commit in this data source's fixed repository root. Never
     * forces.
     */
    suspend fun checkoutDetached(): GitViewResult<Unit>

    /**
     * `git merge-base --is-ancestor refs/heads/<branch> <target>`: exit 0 is [BranchMergeState.MERGED], exit 1 is
     * [BranchMergeState.UNMERGED], anything else (or an invalid name) is [BranchMergeState.UNKNOWN]. Never throws.
     */
    suspend fun loadBranchMergeState(branch: String, target: String): BranchMergeState
}