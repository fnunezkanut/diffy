package com.github.fnunezkanut.bbcloud.git.view

import com.github.fnunezkanut.bbcloud.git.RebaseBackupEntry
import com.github.fnunezkanut.bbcloud.git.RebaseBackupResult
import com.github.fnunezkanut.bbcloud.git.WorktreeEntry

/**
 * Which commits the git view lists: local branches, tags and HEAD, plus remote-tracking refs when [includeRemotes] is
 * true. Refs outside `refs/heads`, `refs/remotes` and `refs/tags` are never listed.
 */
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

/**
 * The identity `git commit` will record, from `git config user.name` and `user.email`. Either part may be blank.
 * [repositoryOverride] is true when this repository's own config (`git config --local`) sets either key.
 */
data class GitCommitAuthor(val name: String, val email: String, val repositoryOverride: Boolean = false)

/**
 * The commit identity split by where it comes from. [repositoryName] / [repositoryEmail] are the values in this
 * repository's own config (null when unset). [inheritedName] / [inheritedEmail] are what git uses without them
 * (global, system or included config); blank when unset.
 */
data class GitCommitAuthorSettings(val repositoryName: String?, val repositoryEmail: String?, val inheritedName: String, val inheritedEmail: String) {
    val hasRepositoryOverride: Boolean get() = repositoryName != null || repositoryEmail != null
}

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

/**
 * One ref that contains a commit, from `git for-each-ref --contains`. [targetHash] is the commit for a branch and the
 * peeled commit for an annotated tag; [annotatedTag] is true for a tag object.
 */
data class GitContainingRef(val fullName: String, val targetHash: String, val annotatedTag: Boolean)

/**
 * The successful outcome of [GitViewDataSource.squashCommits]. [rewritten] maps every old commit of the rewritten range
 * (the squash and the recreated commits above it) to its new commit.
 */
data class GitSquashResult(val squashCommitHash: String, val newTipHash: String, val previousTipHash: String, val rewritten: Map<String, String>)

/** One compare-and-swap ref update for [GitViewDataSource.updateRefs]. */
data class GitRefUpdate(val fullName: String, val newHash: String, val expectedOldHash: String)

/** The outcome of one [GitRefUpdate]; [reason] is git's error line when [updated] is false. */
data class GitRefUpdateOutcome(val fullName: String, val updated: Boolean, val reason: String?)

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

/**
 * What [GitViewDataSource.loadStagedChanges] read: [files] is the `git diff --cached --name-status` output, [diff] the
 * unified staged diff, cut to its first part when [diffTruncated] is true.
 */
data class GitStagedChanges(val files: String, val diff: String, val diffTruncated: Boolean)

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
     * The number of merge commits on the first-parent history of [refName] (a full ref name such as
     * `refs/remotes/origin/main`) committed in the last [sinceDays] days.
     */
    suspend fun loadFirstParentMergeCount(refName: String, sinceDays: Int): GitViewResult<Int>

    /**
     * The best common ancestor of [first] and [second], or null when the two histories have none.
     */
    suspend fun loadMergeBase(first: String, second: String): GitViewResult<String?>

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
     * The snapshots in `refs/diffy/backups`, newest first. Each snapshot pairs its `HEAD` ref with the `-wip` ref of the
     * uncommitted tracked changes when one was saved.
     */
    suspend fun loadRebaseBackups(): GitViewResult<List<RebaseBackupEntry>>

    /**
     * The commit that the rebase backup ref [ref] currently points at
     * (`git rev-parse --verify --quiet <ref>^{commit}`). A name that is not a backup ref fails without running git.
     */
    suspend fun resolveRebaseBackupRef(ref: String): GitViewResult<String>

    /**
     * Saves `HEAD` (and the uncommitted tracked changes) of pull request [pullRequestId] as a new backup snapshot,
     * without pruning older snapshots. Used to make a rollback undoable.
     */
    suspend fun createRebaseBackup(pullRequestId: Long): GitViewResult<RebaseBackupResult.Created>

    /** `git reset --hard <commitHash>`. An invalid [commitHash] fails without running git. */
    suspend fun resetHard(commitHash: String): GitViewResult<Unit>

    /**
     * `git stash apply <commitHash>` for the `git stash create` commit of a backup. An invalid [commitHash] fails
     * without running git.
     */
    suspend fun applyStashCommit(commitHash: String): GitViewResult<Unit>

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

    /**
     * The hunks of [path] on one side: [staged] false compares the index with the working tree,
     * true compares HEAD with the index. [originalPath] adds the old path of a staged rename so git can pair the two
     * into one entry. Empty when that side has no changes.
     */
    suspend fun loadFileDiff(path: String, originalPath: String?, staged: Boolean): GitViewResult<GitFileDiff>

    /**
     * What the next commit contains: the index compared with HEAD, or with the empty tree before the first commit.
     * The diff is cut on a line boundary to at most [maxDiffBytes] bytes. Read-only.
     */
    suspend fun loadStagedChanges(maxDiffBytes: Int): GitViewResult<GitStagedChanges>

    /** The synthetic all-added diff of an untracked file; a directory or a path outside the repository fails. */
    suspend fun loadUntrackedFileDiff(path: String): GitViewResult<GitFileDiff>

    /** True when git runs [path] through a clean/smudge filter (`git check-attr filter`), such as Git LFS. */
    suspend fun hasFilterAttribute(path: String): GitViewResult<Boolean>

    /**
     * Stages only [hunk] of [path], identified in the index-vs-working-tree diff. [HunkWriteOutcome.Changed] when the
     * diff or the index entry no longer matches; nothing is written in that case.
     */
    suspend fun stageHunk(path: String, hunk: GitDiffHunk): GitViewResult<HunkWriteOutcome>

    /**
     * Removes only [hunk] from the index version of [path], identified in the HEAD-vs-index diff. [originalPath] adds
     * the old path of a staged rename. [HunkWriteOutcome.Changed] when the diff or index entry no longer matches.
     */
    suspend fun unstageHunk(path: String, originalPath: String?, hunk: GitDiffHunk): GitViewResult<HunkWriteOutcome>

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

    /**
     * The repository's and inherited commit identities, for the commit author dialog. The repository values are null
     * when this repository's config does not set them; the inherited values are blank when no global, system or
     * included config sets them.
     */
    suspend fun loadCommitAuthorSettings(): GitViewResult<GitCommitAuthorSettings>

    /**
     * Sets `user.name` and `user.email` in this repository's config (`git config --local --replace-all`), so only this
     * repository and its work trees commit with them.
     */
    suspend fun setRepositoryCommitAuthor(name: String, email: String): GitViewResult<Unit>

    /**
     * Removes `user.name` and `user.email` from this repository's config (`git config --local --unset-all`), so git
     * uses the inherited identity again. Succeeds when a key was already absent.
     */
    suspend fun clearRepositoryCommitAuthor(): GitViewResult<Unit>

    /**
     * The full message and the files changed by the commit [hash]: against the first parent for a merge commit, every
     * file for a root commit. Needs git 2.31 or newer (`--diff-merges=first-parent`). An invalid [hash] fails without running git.
     */
    suspend fun loadCommitDetail(hash: String): GitViewResult<GitCommitDetail>

    /**
     * The full raw messages of [hashes], keyed by full hash. An empty [hashes] returns an empty map without running
     * git; a hash that is not a full hex object id fails without running git.
     */
    suspend fun loadCommitMessages(hashes: List<String>): GitViewResult<Map<String, String>>

    /**
     * The local branches, remote-tracking branches and tags that contain [commitHash] (`for-each-ref --contains`), with
     * the commit each ref points at. An invalid [commitHash] fails without running git.
     */
    suspend fun loadRefsContaining(commitHash: String): GitViewResult<List<GitContainingRef>>

    /**
     * Fetches one [branch] of [remote] into its remote-tracking ref and returns that ref's commit. Returns null when
     * the branch no longer exists on the remote; another failure is a [GitViewResult.Failure].
     */
    suspend fun fetchRemoteBranchTip(remote: String, branch: String): GitViewResult<String?>

    /**
     * Squashes the first-parent chain from [oldestHash] to [newestHash] into one commit and moves
     * `refs/heads/<branch>` to it, recreating the commits up to [expectedTipHash] above it. Never touches the index,
     * the working tree, a tag or a remote; never forces. Fails without moving the ref when the branch is not the
     * current one, the tip is not [expectedTipHash], the commits are not one first-parent chain based on [baseHash],
     * or any rewritten commit has more than one parent.
     */
    suspend fun squashCommits(
        branch: String,
        expectedTipHash: String,
        newestHash: String,
        oldestHash: String,
        baseHash: String,
        message: String
    ): GitViewResult<GitSquashResult>

    /**
     * Runs each [updates] entry as an atomic compare-and-swap (`git update-ref <ref> <new> <old>`). Names outside
     * `refs/heads/` and `refs/tags/`, and invalid hashes, are refused without running git. Every update is attempted
     * unless an earlier one fails; the outcomes are returned in input order.
     */
    suspend fun updateRefs(updates: List<GitRefUpdate>, reason: String): GitViewResult<List<GitRefUpdateOutcome>>

    /**
     * `git push --porcelain --force-with-lease=refs/heads/<remoteBranch>:<expectedRemoteHash> <remote>
     * refs/heads/<localBranch>:refs/heads/<remoteBranch>`. Refuses a pull request alias, a main/master branch and a
     * protected branch ([isProtected] is the IDE setting for the remote branch) without running git. A per-ref
     * rejection is a successful result; a connection, authentication or hook failure is a [GitViewResult.Failure].
     */
    suspend fun forcePushWithLease(
        remote: String,
        localBranch: String,
        remoteBranch: String,
        expectedRemoteHash: String,
        isProtected: Boolean
    ): GitViewResult<GitPushRefStatus>

    /**
     * `git commit` of the staged changes with [message]. On success the value is the number of files in the resulting
     * `HEAD` commit (0 when the count read failed).
     */
    suspend fun commit(message: String): GitViewResult<Int>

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
     * `git branch --set-upstream-to=<remote>/<remoteBranch> <localBranch>`. Changes only local git config; never
     * fetches or moves refs. Names that are blank or start with `-` fail without running git.
     */
    suspend fun setUpstream(localBranch: String, remote: String, remoteBranch: String): GitViewResult<Unit>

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