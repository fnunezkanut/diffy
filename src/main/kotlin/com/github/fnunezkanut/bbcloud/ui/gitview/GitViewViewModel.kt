package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestListResult
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestListSource
import com.github.fnunezkanut.bbcloud.cache.PullRequestCacheRefresh
import com.github.fnunezkanut.bbcloud.git.BranchWorktreeAddResult
import com.github.fnunezkanut.bbcloud.git.GitCommandOutput
import com.github.fnunezkanut.bbcloud.git.MainBranchChooser
import com.github.fnunezkanut.bbcloud.git.RebaseBackupEntry
import com.github.fnunezkanut.bbcloud.git.RebaseBackupPruneOutcome
import com.github.fnunezkanut.bbcloud.git.StashOutcome
import com.github.fnunezkanut.bbcloud.git.WorktreeEntry
import com.github.fnunezkanut.bbcloud.git.WorktreeRemovalResult
import com.github.fnunezkanut.bbcloud.git.view.BranchWorktreeIndicator
import com.github.fnunezkanut.bbcloud.git.view.GitCommitAuthor
import com.github.fnunezkanut.bbcloud.git.view.GitCommitAuthorSettings
import com.github.fnunezkanut.bbcloud.git.view.GitCommitDetail
import com.github.fnunezkanut.bbcloud.git.view.GitDiffHunk
import com.github.fnunezkanut.bbcloud.git.view.GitLogCommit
import com.github.fnunezkanut.bbcloud.git.view.GitPullOutcome
import com.github.fnunezkanut.bbcloud.git.view.GitPushOutcome
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefKind
import com.github.fnunezkanut.bbcloud.git.view.GitRefUpdate
import com.github.fnunezkanut.bbcloud.git.view.GitRemoteProviders
import com.github.fnunezkanut.bbcloud.git.view.GitSquashResult
import com.github.fnunezkanut.bbcloud.git.view.GitStageState
import com.github.fnunezkanut.bbcloud.git.view.GitStashEntry
import com.github.fnunezkanut.bbcloud.git.view.GitStatusBranchInfo
import com.github.fnunezkanut.bbcloud.git.view.GitStatusEntry
import com.github.fnunezkanut.bbcloud.git.view.GitStatusSnapshot
import com.github.fnunezkanut.bbcloud.git.view.GitViewDataSource
import com.github.fnunezkanut.bbcloud.git.view.GitViewResult
import com.github.fnunezkanut.bbcloud.git.view.GraphLayoutState
import com.github.fnunezkanut.bbcloud.git.view.GraphTrunk
import com.github.fnunezkanut.bbcloud.git.view.HistoryOrder
import com.github.fnunezkanut.bbcloud.git.view.HistoryScope
import com.github.fnunezkanut.bbcloud.git.view.HunkWriteOutcome
import com.github.fnunezkanut.bbcloud.git.view.RemoteRenameOutcome
import com.github.fnunezkanut.bbcloud.project.BranchWorktreeLayout.LeftoverAction
import com.intellij.openapi.diagnostic.logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** User-facing texts the view model shows after a commit; supplied by [GitViewRepositoryPane] from the bundle. */
class GitViewCommitMessages(val committed: (Int) -> String, val committedAndPushed: (Int, String) -> String) {
    companion object {
        val DEFAULT = GitViewCommitMessages(
            committed = { count -> "committed $count" },
            committedAndPushed = { count, target -> "committed $count and pushed $target" }
        )
    }
}

/** User-facing texts when Kiro could not write a commit message; supplied by [GitViewRepositoryPane] from the bundle. */
class GitViewCommitMessageGenerationMessages(val timedOut: (Int) -> String, val failed: () -> String, val notLoggedIn: () -> String) {
    companion object {
        val DEFAULT = GitViewCommitMessageGenerationMessages(
            timedOut = { seconds -> "timed out after $seconds s" },
            failed = { "generation failed" },
            notLoggedIn = { "not logged in" }
        )
    }
}

/** User-facing texts after the commit author setting changes; supplied by [GitViewRepositoryPane] from the bundle. */
class GitViewCommitAuthorMessages(val overridden: () -> String, val inherited: () -> String) {
    companion object {
        val DEFAULT = GitViewCommitAuthorMessages(
            overridden = { "author overridden" },
            inherited = { "author inherited" }
        )
    }
}

/** User-facing texts the view model shows while and after a native push; supplied by [GitViewRepositoryPane]. */
class GitViewPushMessages(
    val progressTitle: (remote: String) -> String,
    val pushed: (remote: String, branchCount: Int) -> String,
    val pushedWithTags: (remote: String, branchCount: Int) -> String,
    val tagsPushed: (remote: String) -> String,
    val upToDate: (remote: String) -> String,
    val rejected: (branches: String) -> String,
    val trackingFailed: (branches: String) -> String,
    val tagsFailed: () -> String,
    val failed: () -> String,
    val cancelled: () -> String
) {
    companion object {
        val DEFAULT = GitViewPushMessages(
            progressTitle = { remote -> "Pushing to $remote..." },
            pushed = { remote, count -> "pushed $count branch(es) to $remote" },
            pushedWithTags = { remote, count -> "pushed $count branch(es) and tags to $remote" },
            tagsPushed = { remote -> "pushed tags to $remote" },
            upToDate = { remote -> "everything up to date on $remote" },
            rejected = { branches -> "rejected: $branches" },
            trackingFailed = { branches -> "pushed, but tracking not set for: $branches" },
            tagsFailed = { "pushing tags failed" },
            failed = { "push failed" },
            cancelled = { "push cancelled" }
        )
    }
}

/** User-facing texts the view model shows while and after the toolbar Pull; supplied by [GitViewRepositoryPane]. */
class GitViewPullMessages(
    val progressTitle: (remote: String, branch: String) -> String,
    val pulled: (remote: String, branch: String) -> String,
    val upToDate: (remote: String, branch: String) -> String,
    val failed: () -> String,
    val cancelled: () -> String,
    val untrackedHint: (remoteRef: String) -> String = { remoteRef -> "$remoteRef is not tracked" }
) {
    companion object {
        val DEFAULT = GitViewPullMessages(
            progressTitle = { remote, branch -> "Pulling $branch from $remote..." },
            pulled = { remote, branch -> "pulled $branch from $remote" },
            upToDate = { remote, branch -> "$branch is already up to date with $remote" },
            failed = { "pull failed" },
            cancelled = { "pull cancelled" },
            untrackedHint = { remoteRef -> "$remoteRef is not tracked. Use Track $remoteRef in the branch menu to see ahead/behind." }
        )
    }
}

/**
 * User-facing texts the view model shows while and after deleting a branch; supplied by [GitViewRepositoryPane] from the bundle.
 */
class GitViewBranchDeletionMessages(
    val progressTitle: (String) -> String,
    val deleted: (String) -> String,
    val deletedWithRemote: (String, String) -> String,
    val cancelled: () -> String,
    val deletedRemoteCancelled: (String) -> String
) {
    companion object {
        val DEFAULT = GitViewBranchDeletionMessages(
            progressTitle = { name -> "deleting $name" },
            deleted = { name -> "deleted $name" },
            deletedWithRemote = { name, remote -> "deleted $name and $remote" },
            cancelled = { "cancelled" },
            deletedRemoteCancelled = { name -> "deleted $name, remote cancelled" }
        )
    }
}

/** User-facing texts the view model shows while and after deleting a remote branch. */
class GitViewRemoteBranchDeletionMessages(val progressTitle: (String) -> String, val deleted: (String) -> String, val cancelled: () -> String) {
    companion object {
        val DEFAULT = GitViewRemoteBranchDeletionMessages(
            progressTitle = { name -> "deleting $name" },
            deleted = { name -> "deleted $name" },
            cancelled = { "remote branch deletion cancelled" }
        )
    }
}

/** User-facing texts the view model shows while and after setting a branch upstream. */
class GitViewUpstreamMessages(
    val progressTitle: (remoteRef: String) -> String,
    val tracked: (localBranch: String, remoteRef: String) -> String,
    val cancelled: () -> String
) {
    companion object {
        val DEFAULT = GitViewUpstreamMessages(
            progressTitle = { remoteRef -> "setting upstream to $remoteRef" },
            tracked = { localBranch, remoteRef -> "$localBranch now tracks $remoteRef" },
            cancelled = { "setting the upstream cancelled" }
        )
    }
}

/**
 * User-facing texts the view model shows while and after creating a branch; supplied by [GitViewRepositoryPane] from the bundle.
 */
class GitViewBranchCreationMessages(
    val progressTitle: (String) -> String,
    val created: (String) -> String,
    val createdCheckedOut: (String) -> String,
    val cancelled: () -> String
) {
    companion object {
        val DEFAULT = GitViewBranchCreationMessages(
            progressTitle = { name -> "creating $name" },
            created = { name -> "created $name" },
            createdCheckedOut = { name -> "created and checked out $name" },
            cancelled = { "branch creation cancelled" }
        )
    }
}

/** User-facing texts the view model shows while and after renaming a branch; supplied by [GitViewRepositoryPane]. */
class GitViewBranchRenameMessages(
    val progressTitle: (String) -> String,
    val renamed: (oldName: String, newName: String) -> String,
    val renamedWithRemote: (oldName: String, newName: String, remoteLabel: String) -> String,
    val remoteNotCopied: (newName: String, remoteLabel: String, reason: String) -> String,
    val remoteOldKept: (newName: String, newRemoteLabel: String, oldRemoteLabel: String, reason: String) -> String,
    val remoteUpstreamNotSet: (newName: String, remoteLabel: String, reason: String) -> String,
    val renamedRemoteCancelled: (oldName: String, newName: String) -> String,
    val cancelled: () -> String
) {
    companion object {
        val DEFAULT = GitViewBranchRenameMessages(
            progressTitle = { name -> "renaming $name" },
            renamed = { oldName, newName -> "renamed $oldName to $newName" },
            renamedWithRemote = { oldName, newName, remoteLabel -> "renamed $oldName to $newName and $remoteLabel" },
            remoteNotCopied = { newName, remoteLabel, reason ->
                "renamed the local branch to $newName, but $remoteLabel was not renamed: $reason"
            },
            remoteOldKept = { newName, newRemoteLabel, oldRemoteLabel, reason ->
                "renamed the branch to $newName and created $newRemoteLabel, but $oldRemoteLabel was kept: $reason"
            },
            remoteUpstreamNotSet = { newName, remoteLabel, reason ->
                "renamed the branch to $newName and on the remote, but it does not track $remoteLabel yet: $reason"
            },
            renamedRemoteCancelled = { oldName, newName ->
                "renamed $oldName to $newName, remote rename cancelled"
            },
            cancelled = { "branch rename cancelled" }
        )
    }
}

/**
 * User-facing texts the view model shows while and after creating a tag; supplied by [GitViewRepositoryPane] from the bundle.
 */
class GitViewTagCreationMessages(
    val progressTitle: (String) -> String,
    val created: (String) -> String,
    val createdAndPushed: (String, String) -> String,
    val pushFailed: (name: String, reason: String) -> String,
    val pushFailureReason: () -> String,
    val creationFailed: () -> String,
    val pushAlreadyRunning: () -> String,
    val missingRemote: () -> String,
    val cancelled: () -> String,
    val createdPushCancelled: (String) -> String
) {
    companion object {
        val DEFAULT = GitViewTagCreationMessages(
            progressTitle = { name -> "creating $name" },
            created = { name -> "created $name" },
            createdAndPushed = { name, remote -> "created $name and pushed all tags to $remote" },
            pushFailed = { name, reason -> "created $name, but pushing tags failed: $reason" },
            pushFailureReason = { "pushing tags failed" },
            creationFailed = { "creating the tag failed" },
            pushAlreadyRunning = { "wait for the current push before pushing tags" },
            missingRemote = { "no git remote is configured" },
            cancelled = { "tag creation cancelled" },
            createdPushCancelled = { name -> "created $name, but pushing tags was cancelled" }
        )
    }
}

/**
 * User-facing texts the view model shows while and after squashing and undoing a squash; supplied by
 * [GitViewRepositoryPane] from the bundle.
 */
class GitViewSquashMessages(
    val progressTitle: (count: Int, branch: String) -> String,
    val squashed: (count: Int, shortHash: String) -> String,
    val squashedAndPushed: (count: Int, shortHash: String, remoteLabel: String) -> String,
    val tagsMoved: (count: Int) -> String,
    val tagsFailed: (names: String) -> String,
    val remoteChanged: (remoteLabel: String) -> String,
    val remoteGone: (count: Int, shortHash: String, remoteLabel: String) -> String,
    val pushRejected: (count: Int, shortHash: String, remoteLabel: String, reason: String, previousShortHash: String) -> String,
    val pushFailed: (count: Int, shortHash: String, remoteLabel: String, previousShortHash: String) -> String,
    val failed: (reason: String) -> String,
    val cancelled: () -> String,
    val squashedPushCancelled: (count: Int, shortHash: String) -> String,
    val selectionChanged: () -> String,
    val undoProgressTitle: (branch: String) -> String,
    val undone: (branch: String, previousShortHash: String) -> String,
    val undoneWithRemote: (branch: String, previousShortHash: String, remoteLabel: String) -> String,
    val undoFailed: (reason: String) -> String,
    val undoPushRejected: (remoteLabel: String, reason: String) -> String,
    val undoUnavailable: () -> String
) {
    companion object {
        val DEFAULT = GitViewSquashMessages(
            progressTitle = { count, branch -> "squashing $count commits on $branch" },
            squashed = { count, shortHash -> "squashed $count commits into $shortHash" },
            squashedAndPushed = { count, shortHash, remote -> "squashed $count commits into $shortHash and pushed to $remote" },
            tagsMoved = { count -> "moved $count tag(s) to the new commits" },
            tagsFailed = { names -> "could not move tags: $names" },
            remoteChanged = { remote -> "$remote has commits that are not in your branch; pull first, then squash" },
            remoteGone = { count, shortHash, remote -> "squashed $count commits into $shortHash; $remote no longer exists" },
            pushRejected = { count, shortHash, remote, reason, previous ->
                "squashed $count commits into $shortHash, but $remote rejected the force push: $reason; " +
                    "the previous tip $previous is in the reflog"
            },
            pushFailed = { count, shortHash, remote, previous ->
                "squashed $count commits into $shortHash, but pushing to $remote failed; " +
                    "the previous tip $previous is in the reflog"
            },
            failed = { reason -> "squash failed: $reason" },
            cancelled = { "squash cancelled" },
            squashedPushCancelled = { count, shortHash -> "squashed $count commits into $shortHash; the force push was cancelled" },
            selectionChanged = { "the selection or branch changed; refresh and try again" },
            undoProgressTitle = { branch -> "undoing the squash on $branch" },
            undone = { branch, previous -> "restored $branch to $previous" },
            undoneWithRemote = { branch, previous, remote -> "restored $branch to $previous and pushed to $remote" },
            undoFailed = { reason -> "undoing the squash failed: $reason" },
            undoPushRejected = { remote, reason -> "restored the local branch, but $remote rejected the force push: $reason" },
            undoUnavailable = { "the branch moved after the squash; undo is no longer available" }
        )
    }
}

private data class SquashRunOutcome(
    val failure: String? = null,
    val remoteChanged: String? = null,
    val remoteGone: String? = null,
    val squash: GitSquashResult? = null,
    val movedTags: List<SquashMovedRef> = emptyList(),
    val tagFailures: List<String> = emptyList(),
    val pushRejectedReason: String? = null,
    val pushFailed: Boolean = false,
    val pushedTo: PushTarget? = null,
    val pushedHash: String? = null,
    val previousRemoteHash: String? = null
)

private data class UndoRunOutcome(
    val localFailure: String? = null,
    val tagFailures: List<String> = emptyList(),
    val pushRejectedReason: String? = null,
    val pushFailed: Boolean = false,
    val pushedTo: PushTarget? = null
)

/** A confirmed tag deletion: the local tag [name] and, when [remote] is not null, the same tag on that remote. */
data class TagDeletionRequest(val name: String, val remote: String?)

/**
 * User-facing texts the view model shows while and after deleting a tag; supplied by [GitViewRepositoryPane] from the bundle.
 */
class GitViewTagDeletionMessages(
    val progressTitle: (String) -> String,
    val deleted: (String) -> String,
    val deletedWithRemote: (name: String, remote: String) -> String,
    val remoteFailed: (name: String, reason: String) -> String,
    val cancelled: () -> String
) {
    companion object {
        val DEFAULT = GitViewTagDeletionMessages(
            progressTitle = { name -> "deleting $name" },
            deleted = { name -> "deleted $name" },
            deletedWithRemote = { name, remote -> "deleted $name and $remote" },
            remoteFailed = { name, reason -> "deleted $name, but deleting it on the remote failed: $reason" },
            cancelled = { "tag deletion cancelled" }
        )
    }
}

/**
 * User-facing texts the view model shows while and after checking out a local branch; supplied by
 * [GitViewRepositoryPane] from the bundle.
 */
class GitViewBranchCheckoutMessages(val progressTitle: (String) -> String, val checkedOut: (String) -> String, val cancelled: () -> String) {
    companion object {
        val DEFAULT = GitViewBranchCheckoutMessages(
            progressTitle = { name -> "checking out $name" },
            checkedOut = { name -> "switched to $name" },
            cancelled = { "branch checkout cancelled" }
        )
    }
}

/**
 * User-facing texts the view model shows after applying a stash; supplied by [GitViewRepositoryPane] from the bundle.
 * Each text that takes a name receives the display message of the stash.
 */
class GitViewStashMessages(
    val applied: (String) -> String,
    val appliedAndDeleted: (String) -> String,
    val appliedNotDeleted: (String) -> String,
    val stashChanged: () -> String
) {
    companion object {
        val DEFAULT = GitViewStashMessages(
            applied = { name -> "applied $name" },
            appliedAndDeleted = { name -> "applied and deleted $name" },
            appliedNotDeleted = { name -> "applied $name, not deleted" },
            stashChanged = { "stash changed" }
        )
    }
}

/** The user-facing text the view model shows after stashing; supplied by [GitViewRepositoryPane] from the bundle. */
class GitViewStashCreationMessages(val stashed: (branch: String?, fileCount: Int) -> String, val selectionChanged: () -> String) {
    companion object {
        val DEFAULT = GitViewStashCreationMessages(
            stashed = { branch, fileCount ->
                if (branch == null) "stashed $fileCount files" else "stashed $fileCount files on $branch"
            },
            selectionChanged = { "stash selection changed" }
        )
    }
}

/** The user-facing text the view model shows after deleting a stash; supplied by [GitViewRepositoryPane] from the bundle. */
class GitViewStashDeletionMessages(val deleted: (String) -> String, val stashChanged: () -> String) {
    companion object {
        val DEFAULT = GitViewStashDeletionMessages(
            deleted = { name -> "deleted $name" },
            stashChanged = { "stash changed" }
        )
    }
}

/**
 * User-facing texts for "Rollback to this backup"; supplied by [GitViewRepositoryPane] from the bundle. [label] is the
 * text of the backup row and [safetyRef] the ref the current commit was saved under.
 */
class GitViewRebaseBackupMessages(
    val progressTitle: (String) -> String,
    val rolledBack: (label: String, safetyRef: String) -> String,
    val rolledBackWipFailed: (label: String, wipRef: String, reason: String, safetyRef: String) -> String,
    val resetFailed: (reason: String, safetyRef: String) -> String,
    val safetyBackupFailed: (String) -> String,
    val backupChanged: () -> String,
    val uncommittedChanges: () -> String,
    val wrongCheckout: (Long) -> String,
    val operationInProgress: () -> String,
    val busy: () -> String
) {
    companion object {
        val DEFAULT = GitViewRebaseBackupMessages(
            progressTitle = { label -> "rolling back to $label" },
            rolledBack = { label, safetyRef -> "rolled back to $label; previous commit saved as $safetyRef" },
            rolledBackWipFailed = { label, wipRef, reason, _ -> "rolled back to $label; uncommitted changes $wipRef failed: $reason" },
            resetFailed = { reason, safetyRef -> "rollback failed: $reason; previous commit saved as $safetyRef" },
            safetyBackupFailed = { reason -> "rollback not started: $reason" },
            backupChanged = { "backup changed" },
            uncommittedChanges = { "commit, stash or discard your changes first" },
            wrongCheckout = { id -> "open the work tree or branch of PR #$id to roll back" },
            operationInProgress = { "finish or abort the current git operation first" },
            busy = { "wait for the current Visual Git operation" }
        )
    }
}

/** User-facing texts for the pending-file discard and delete actions; supplied by [GitViewRepositoryPane]. */
class GitViewPendingFileMessages(
    val discarded: (Int) -> String,
    val removed: (Int) -> String,
    val refused: (Int) -> String,
    val removeFailed: (path: String, reason: String) -> String
) {
    companion object {
        val DEFAULT = GitViewPendingFileMessages(
            discarded = { count -> "discarded changes in $count files" },
            removed = { count -> "deleted $count new files" },
            refused = { count -> "$count files were not deleted because they exist in a commit or on the remote" },
            removeFailed = { path, reason -> "could not delete $path: $reason" }
        )
    }
}

/** User-facing texts for the hunk panel; supplied by [GitViewRepositoryPane]. */
class GitViewHunkMessages(val changed: () -> String, val notSupported: () -> String) {
    companion object {
        val DEFAULT = GitViewHunkMessages(
            changed = { "the file changed, so the hunks were reloaded; try again" },
            notSupported = { "this file cannot be edited here; use Show diff" }
        )
    }
}

/** The result of one pending-file remove attempt, after the execution-time safety checks. */
private data class PendingFileRemovalOutcome(
    val refusedCount: Int = 0,
    val deletedCount: Int = 0,
    val safetyFailure: String? = null,
    val unstageFailure: String? = null,
    val deleteFailures: Map<String, String> = emptyMap()
)

/** How one stash apply ended. */
private sealed interface StashApplyOutcome {
    /** The selector no longer points at the clicked stash, so git did not run. */
    data object Moved : StashApplyOutcome

    data class ApplyFailed(val message: String) : StashApplyOutcome

    /** Applied; the stash was kept as asked. */
    data object Applied : StashApplyOutcome

    data object AppliedAndDropped : StashApplyOutcome

    /** Applied, but the selector moved before the drop, so the drop was skipped. */
    data object AppliedDropSkipped : StashApplyOutcome

    data class AppliedDropFailed(val message: String) : StashApplyOutcome
}

/** How one stash deletion ended. */
private sealed interface StashDeletionOutcome {
    /** The selector no longer points at the clicked stash, so git did not run. */
    data object Moved : StashDeletionOutcome

    data object Deleted : StashDeletionOutcome

    data class DeleteFailed(val message: String) : StashDeletionOutcome
}

/** The result of one Pull Requests sidebar load, before it is applied on the EDT. */
private sealed interface PullRequestLoadOutcome {
    data object NotConfigured : PullRequestLoadOutcome

    data class Loaded(val pullRequests: List<SidebarPullRequest>, val isStale: Boolean) : PullRequestLoadOutcome

    data object Failed : PullRequestLoadOutcome
}

/**
 * Holds the state of one `visual.git` tab and runs its loading and staging.
 *
 * A refresh loads the refs, stashes, status, worktrees and the first commit page in parallel and applies them in one
 * update. Refresh generations drop the result of a refresh that a newer one replaced. Refresh requests from git events
 * are debounced, and while the tab is hidden they only mark the state as stale. State changes run through [runOnEdt].
 * Opening or focusing the view starts a coalesced unattended fetch; success requests a refresh, while failure blocks
 * further automatic fetches for this view model so a later focus does not repeat a failing network request.
 */
class GitViewViewModel(
    repository: GitViewRepository,
    private val dataSource: GitViewDataSource,
    private val coroutineScope: CoroutineScope,
    private val runOnEdt: (() -> Unit) -> Unit,
    private val operationState: () -> GitOperationState,
    private val jumpTargetNotLoadedMessage: () -> String,
    private val commitMessages: GitViewCommitMessages = GitViewCommitMessages.DEFAULT,
    /** Writes a commit message for the staged changes ("Generate commit message with Kiro"); never writes one in tests. */
    private val commitMessageGenerator: GitViewCommitMessageGenerator = NoGitViewCommitMessageGenerator,
    private val commitMessageGenerationMessages: GitViewCommitMessageGenerationMessages = GitViewCommitMessageGenerationMessages.DEFAULT,
    /** The limit for reading the staged changes and writing the message together. */
    private val commitMessageGenerationTimeout: Duration = DEFAULT_COMMIT_MESSAGE_GENERATION_TIMEOUT,
    private val commitAuthorMessages: GitViewCommitAuthorMessages = GitViewCommitAuthorMessages.DEFAULT,
    private val branchDeletionMessages: GitViewBranchDeletionMessages = GitViewBranchDeletionMessages.DEFAULT,
    private val remoteBranchDeletionMessages: GitViewRemoteBranchDeletionMessages = GitViewRemoteBranchDeletionMessages.DEFAULT,
    private val branchCreationMessages: GitViewBranchCreationMessages = GitViewBranchCreationMessages.DEFAULT,
    private val upstreamMessages: GitViewUpstreamMessages = GitViewUpstreamMessages.DEFAULT,
    private val branchRenameMessages: GitViewBranchRenameMessages = GitViewBranchRenameMessages.DEFAULT,
    private val tagCreationMessages: GitViewTagCreationMessages = GitViewTagCreationMessages.DEFAULT,
    private val tagDeletionMessages: GitViewTagDeletionMessages = GitViewTagDeletionMessages.DEFAULT,
    private val squashMessages: GitViewSquashMessages = GitViewSquashMessages.DEFAULT,
    /** True when the IDE's Git settings protect [branch name]; defaults to false for unit tests. */
    private val isBranchProtected: (String) -> Boolean = { false },
    private val branchCheckoutMessages: GitViewBranchCheckoutMessages = GitViewBranchCheckoutMessages.DEFAULT,
    private val stashMessages: GitViewStashMessages = GitViewStashMessages.DEFAULT,
    private val stashCreationMessages: GitViewStashCreationMessages = GitViewStashCreationMessages.DEFAULT,
    private val stashDeletionMessages: GitViewStashDeletionMessages = GitViewStashDeletionMessages.DEFAULT,
    private val rebaseBackupMessages: GitViewRebaseBackupMessages = GitViewRebaseBackupMessages.DEFAULT,
    /** Prunes backups of merged or declined pull requests; a no-op without a Bitbucket remote and in tests. */
    private val rebaseBackupReconciler: GitViewRebaseBackupReconciler = NoGitViewRebaseBackupReconciler,
    private val pushMessages: GitViewPushMessages = GitViewPushMessages.DEFAULT,
    private val pullMessages: GitViewPullMessages = GitViewPullMessages.DEFAULT,
    private val pendingFileMessages: GitViewPendingFileMessages = GitViewPendingFileMessages.DEFAULT,
    /** User-facing texts for the hunk panel. */
    private val hunkMessages: GitViewHunkMessages = GitViewHunkMessages.DEFAULT,
    /**
     * Discards one hunk of the working tree file [path], given as a path relative to the repository root. Called off
     * the EDT; the pane edits the document on the EDT. Returns [HunkWriteOutcome.Changed] when the file no longer
     * contains the hunk.
     */
    private val discardHunkInWorkingTree: suspend (path: String, hunk: GitDiffHunk) -> GitViewResult<HunkWriteOutcome> = { _, _ ->
        GitViewResult.Failure(message = "Discard hunk is not available")
    },
    /**
     * Called on the EDT after a write that changed working tree files (apply stash, discard or remove), so the pane can
     * refresh the VFS and the git4idea repository. It must return quickly and move blocking work off the EDT.
     */
    private val onWorkingTreeChanged: () -> Unit = {},
    /**
     * Deletes new (untracked or index-added) files from disk, given as paths relative to the repository root. The
     * pane deletes through the VFS so Local History keeps a copy. Returns the paths that could not be deleted with
     * the reason. Called off the EDT.
     */
    private val deleteNewFiles: suspend (paths: List<String>) -> Map<String, String> = { emptyMap() },
    /** Runs a write with IDE progress; [GitViewRepositoryPane] passes `withBackgroundProgress`. */
    private val runInBackground: suspend (title: String, block: suspend () -> Unit) -> Unit = { _, block -> block() },
    /**
     * Asks on the EDT whether to check out a branch despite uncommitted work, or when the working-tree status could not
     * be read. Returns true only for an explicit confirmation. Defaults to allowing checkout for non-UI tests.
     */
    private val confirmCheckout: suspend (targetBranch: String, warningKind: CheckoutWarningKind) -> Boolean = { _, _ -> true },
    /** Creates branch work trees and opens their windows; the default cannot attach anything. */
    private val worktreeAttacher: GitViewWorktreeAttacher = NoGitViewWorktreeAttacher,
    private val worktreeAttachMessages: GitViewWorktreeAttachMessages = GitViewWorktreeAttachMessages.DEFAULT,
    private val worktreeDetachMessages: GitViewWorktreeDetachMessages = GitViewWorktreeDetachMessages.DEFAULT,
    /** True when the project of this view has been closed or disposed, so no banner can be shown any more. */
    private val isProjectDisposed: () -> Boolean = { false },
    /** Shows a balloon after the view's own window was closed to remove its work tree. */
    private val notifyWorktreeDetach: (title: String, message: String, error: Boolean) -> Unit = { _, _, _ -> },
    /**
     * Asks on the EDT whether the leftover folder of the named work tree may be deleted permanently, after moving it to
     * the Trash failed. Returns true only for an explicit confirmation.
     */
    private val confirmPermanentDelete: suspend (worktreeName: String) -> Boolean = { false },
    private val pageSize: Int = DEFAULT_PAGE_SIZE,
    private val debounce: Duration = DEFAULT_DEBOUNCE,
    private val debounceDelay: suspend (Duration) -> Unit = { duration -> delay(duration) },
    private val openFeedbackDuration: Duration = DEFAULT_OPEN_FEEDBACK_DURATION,
    private val openFeedbackDelay: suspend (Duration) -> Unit = { duration -> delay(duration) },
    private val initialShowRemoteBranches: Boolean = false,
    private val onShowRemoteBranchesChanged: (Boolean) -> Unit = {},
    private val initialShowCommitHashes: Boolean = true,
    private val onShowCommitHashesChanged: (Boolean) -> Unit = {},
    private val initialUseAncestorOrdering: Boolean = false,
    private val onUseAncestorOrderingChanged: (Boolean) -> Unit = {},
    private val initialCommitTableLayout: GitViewCommitTableLayout = GitViewCommitTableLayout(),
    private val onCommitTableLayoutChanged: (GitViewCommitTableLayout) -> Unit = {},
    private val copyToClipboard: (String) -> Unit = {},
    private val authorAvatars: GitViewAuthorAvatarSource = NoGitViewAuthorAvatars,
    /** The open pull requests of the Pull Requests sidebar section and its open flow. */
    private val pullRequestSource: GitViewPullRequestSource = NoGitViewPullRequests,
    /** Opens the Diffy settings page modally on the EDT and returns after it closes. */
    private val openSettings: () -> Unit = {},
    /** Runs after a successful open/focus fetch so the pane can refresh Git4Idea's cached refs off the EDT. */
    private val onRemoteRefsFetched: suspend () -> Unit = {}
) {
    val state: MutableState<GitViewUiState> = mutableStateOf(
        GitViewUiState(
            repository = repository,
            historyScope = HistoryScope(includeRemotes = initialShowRemoteBranches),
            historyOrder = if (initialUseAncestorOrdering) HistoryOrder.ANCESTOR else HistoryOrder.DATE,
            showCommitHashes = initialShowCommitHashes,
            commitTableLayout = initialCommitTableLayout.sanitized(),
            pullRequests = if (repository.hasBitbucketRemote) {
                SidebarPullRequestsState.NotLoaded
            } else {
                SidebarPullRequestsState.Hidden
            }
        )
    )

    private var commitTableLayoutDirty = false

    private val generation = AtomicInteger(0)
    private val pullRequestGeneration = AtomicInteger(0)
    private val pullRequestOpeningGeneration = AtomicInteger(0)
    private var pullRequestOpeningJob: Job? = null
    private var rebaseBackupReconcileJob: Job? = null
    private var layoutState = GraphLayoutState()
    private var layoutTrunk: GraphTrunk = GraphTrunk.NONE
    private var layoutReservesTrunkLane = false
    private var layoutHeadHash: String? = null
    private var layoutRemoteOnlyHashes: Set<String> = emptySet()
    private val debounceLock = Any()
    private var debounceJob: Job? = null
    private val backgroundFetchLock = Any()
    private var backgroundFetchJob: Job? = null

    @Volatile
    private var automaticFetchBlockedAfterFailure = false

    /** An error that the next refresh result must not clear (a failed commit or push). */
    private var errorToKeep: String? = null

    /** The running commit detail read; cancelled when another commit or the working tree is selected. */
    private var detailJob: Job? = null

    /** The running hunk read of the selected pending file; cancelled when the selection or the view changes. */
    private var hunkJob: Job? = null

    private val hunkGeneration = AtomicInteger(0)

    /** The running "Generate commit message with Kiro" request; cancelled by a second click or when Kiro goes away. */
    private var commitMessageJob: Job? = null

    /** Bumped for every commit message request and stop, so the result of a stopped request is dropped. */
    private val commitMessageGeneration = AtomicInteger(0)

    /** Commits never change, so their details are cached by hash. Only touched on the EDT. */
    private val detailCache = object : LinkedHashMap<String, GitCommitDetail>(DETAIL_CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, GitCommitDetail>): Boolean {
            return size > DETAIL_CACHE_SIZE
        }
    }

    /** Every author already looked up for an avatar, matched or not. Only touched on the EDT, like [detailCache]. */
    private val lookedUpAuthors = mutableSetOf<GitViewAuthor>()

    @Volatile
    private var tabSelected = true

    /** Reloads everything now. Must be called on the EDT. */
    fun refresh() {
        refresh(resetCommits = false)
    }

    /** A refresh requested by a git or VCS event; debounced, and deferred while the tab is hidden. Thread safe. */
    fun requestRefresh(reason: String) {
        if (!tabSelected) {
            LOG.debug("Visual Git marked stale while hidden ($reason)")
            runOnEdt { state.value = state.value.copy(isStale = true) }
            return
        }
        LOG.debug("Visual Git refresh requested ($reason)")
        synchronized(debounceLock) {
            debounceJob?.cancel()
            debounceJob = coroutineScope.launch {
                debounceDelay(debounce)
                runOnEdt { refresh() }
            }
        }
    }

    /**
     * Starts the unattended fetch associated with opening or focusing Visual Git. Calls while a fetch is active
     * coalesce. After a failure, automatic fetches stay blocked for this pane so a broken credential or network does
     * not cause one request per editor switch; a newly created pane starts unblocked.
     */
    fun fetchOnOpen() {
        if (pullRequestsExpanded() && state.value.pullRequests !is SidebarPullRequestsState.NotLoaded) {
            loadPullRequests(refresh = PullRequestCacheRefresh.IfStale)
        }
        synchronized(backgroundFetchLock) {
            if (automaticFetchBlockedAfterFailure) {
                LOG.debug("Visual Git background fetch skipped: an earlier fetch failed for this pane")
                return
            }
            if (backgroundFetchJob?.isActive == true) {
                LOG.debug("Visual Git background fetch already running; coalescing open/focus request")
                return
            }
            LOG.debug("Visual Git background fetch requested")
            backgroundFetchJob = coroutineScope.launch { runBackgroundFetch() }
        }
    }

    private suspend fun runBackgroundFetch() {
        runOnEdt { state.value = state.value.copy(backgroundFetchInProgress = true) }
        try {
            when (val result = dataSource.fetchRemote()) {
                is GitViewResult.Success -> {
                    automaticFetchBlockedAfterFailure = false
                    currentCoroutineContext().ensureActive()
                    try {
                        onRemoteRefsFetched()
                    } catch (exception: CancellationException) {
                        throw exception
                    } catch (exception: Exception) {
                        LOG.warn("Visual Git could not refresh Git4Idea after a background fetch", exception)
                    }
                    currentCoroutineContext().ensureActive()
                    requestRefresh(reason = "background fetch completed")
                }
                is GitViewResult.Failure -> {
                    automaticFetchBlockedAfterFailure = true
                    LOG.debug("Visual Git background fetch failed")
                }
            }
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            automaticFetchBlockedAfterFailure = true
            LOG.warn("Visual Git background fetch failed unexpectedly", exception)
        } finally {
            runOnEdt { state.value = state.value.copy(backgroundFetchInProgress = false) }
        }
    }

    fun setTabSelected(selected: Boolean) {
        tabSelected = selected
        if (selected && state.value.isStale) {
            refresh()
        }
    }

    fun onRefreshClicked() {
        LOG.info("User refreshed the Visual Git")
        if (pullRequestsExpanded()) {
            loadPullRequests(refresh = PullRequestCacheRefresh.Force)
        }
        refresh()
    }

    fun highlightCommit(hash: String?) {
        LOG.info("User highlighted a commit in the Visual Git: ${hash?.take(GitLogCommit.SHORT_HASH_LENGTH)}")
        state.value = state.value.copy(
            highlightedCommitHash = hash,
            commitSelectionAnchorHash = hash,
            workingTreeSelected = false
        )
        clearHunks()
        if (hash == null) {
            clearCommitDetail()
        } else {
            loadCommitDetail(hash = hash)
        }
    }

    /**
     * Extends the Shift+click range from the anchor to [hash]. A range of two or more commits shows the selection
     * summary instead of one commit's detail; extending back onto the anchor loads that commit's detail again.
     */
    fun extendCommitSelection(hash: String) {
        val current = state.value
        if (current.workingTreeSelected || current.highlightedCommitHash == null || current.commitSelectionAnchorHash == null) {
            highlightCommit(hash = hash)
            return
        }
        LOG.info("User extended the Visual Git commit selection: hash=${hash.take(GitLogCommit.SHORT_HASH_LENGTH)}")
        state.value = current.copy(highlightedCommitHash = hash, workingTreeSelected = false)
        clearHunks()
        if (isMultiCommitSelection(state = state.value)) {
            clearCommitDetail()
        } else {
            loadCommitDetail(hash = hash)
        }
    }

    /** Selects the Uncommitted changes row, which shows the changes view. */
    fun selectWorkingTree() {
        LOG.info("User selected the Uncommitted changes row in the Visual Git")
        selectWorkingTreeRow()
    }

    /** The toolbar Commit button: shows the changes view. It never closes it. */
    fun showChangesView() {
        LOG.info("User opened the changes view from the Visual Git toolbar")
        selectWorkingTreeRow()
    }

    /** Shows the commit view for a request from outside Visual Git, such as the orange bar of a pull request work tree. */
    fun showCommitView() {
        LOG.info("User opened the Visual Git commit view from outside Visual Git")
        selectWorkingTreeRow()
    }

    private fun selectWorkingTreeRow() {
        state.value = state.value.copy(
            workingTreeSelected = true,
            highlightedCommitHash = null,
            commitSelectionAnchorHash = null
        )
        clearCommitDetail()
        loadHunks(keepCurrent = false)
    }

    fun selectCommitFile(path: String) {
        LOG.info("User selected a commit file in the Visual Git")
        state.value = state.value.copy(selectedCommitFilePath = path)
    }

    /** Reads the detail of the highlighted commit again, after a failure. */
    fun retryCommitDetail() {
        val hash = state.value.highlightedCommitHash ?: return
        LOG.info("User retried loading a commit detail in the Visual Git")
        loadCommitDetail(hash = hash)
    }

    /** Shows the cached detail of [hash] at once, or reads it. A detail that is already loading or shown is kept. */
    private fun loadCommitDetail(hash: String) {
        when (val current = state.value.commitDetail) {
            is CommitDetailState.Loading -> if (current.hash == hash) return
            is CommitDetailState.Loaded -> if (current.hash == hash) return
            else -> Unit
        }
        detailJob?.cancel()
        val cached = detailCache[hash]
        if (cached != null) {
            LOG.debug("Visual Git served a commit detail from the cache")
            state.value = state.value.copy(
                commitDetail = CommitDetailState.Loaded(hash = hash, detail = cached),
                selectedCommitFilePath = cached.files.firstOrNull()?.path
            )
            return
        }
        state.value = state.value.copy(commitDetail = CommitDetailState.Loading(hash = hash), selectedCommitFilePath = null)
        detailJob = coroutineScope.launch {
            val result = dataSource.loadCommitDetail(hash = hash)
            runOnEdt { applyCommitDetail(hash = hash, result = result) }
        }
    }

    private fun applyCommitDetail(hash: String, result: GitViewResult<GitCommitDetail>) {
        val current = state.value
        if (current.workingTreeSelected || current.highlightedCommitHash != hash) {
            LOG.debug("Dropping a stale Visual Git commit detail")
            return
        }
        state.value = when (result) {
            is GitViewResult.Success -> {
                detailCache[hash] = result.value
                current.copy(
                    commitDetail = CommitDetailState.Loaded(hash = hash, detail = result.value),
                    selectedCommitFilePath = result.value.files.firstOrNull()?.path
                )
            }
            is GitViewResult.Failure -> {
                LOG.warn("Visual Git could not load a commit detail")
                current.copy(commitDetail = CommitDetailState.Failed(hash = hash, message = result.message), selectedCommitFilePath = null)
            }
        }
    }

    private fun clearCommitDetail() {
        detailJob?.cancel()
        detailJob = null
        if (state.value.commitDetail != CommitDetailState.None || state.value.selectedCommitFilePath != null) {
            state.value = state.value.copy(commitDetail = CommitDetailState.None, selectedCommitFilePath = null)
        }
    }

    fun selectStatusFile(path: String) {
        LOG.info("User selected a pending file in the Visual Git")
        val changed = state.value.selectedStatusPath != path
        state.value = state.value.copy(selectedStatusPath = path)
        if (changed) {
            loadHunks(keepCurrent = false)
        }
    }

    /** Reads the hunks of the selected pending file again, after a failure. */
    fun retryHunks() {
        LOG.info("User retried loading the hunks of a pending file in the Visual Git")
        loadHunks(keepCurrent = false)
    }

    /**
     * Loads the unstaged and staged hunks of the selected pending file. [keepCurrent] leaves the previous hunks
     * visible (marked [FileHunksState.Loaded.reloading]) until the new ones arrive. Late results are dropped.
     */
    private fun loadHunks(keepCurrent: Boolean) {
        val current = state.value
        val entry = current.statusEntries.firstOrNull { candidate -> candidate.path == current.selectedStatusPath }
        if (!changesViewVisible(state = current) || entry == null) {
            clearHunks()
            return
        }
        if (entry.isConflicted || entry.isSubmodule) {
            hunkGeneration.incrementAndGet()
            hunkJob?.cancel()
            hunkJob = null
            state.value = current.copy(
                fileHunks = FileHunksState.Loaded(path = entry.path, unstaged = null, staged = null, hasFilter = false)
            )
            return
        }
        val previous = current.fileHunks
        val next = if (keepCurrent && previous is FileHunksState.Loaded && previous.path == entry.path) {
            previous.copy(reloading = true)
        } else {
            FileHunksState.Loading(path = entry.path)
        }
        hunkJob?.cancel()
        val generation = hunkGeneration.incrementAndGet()
        state.value = current.copy(fileHunks = next)
        hunkJob = coroutineScope.launch {
            val result = try {
                readFileHunks(entry = entry)
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                LOG.warn("Visual Git could not read the hunks of a pending file", exception)
                GitViewResult.Failure(message = exception.message.orEmpty())
            }
            runOnEdt { applyFileHunks(generation = generation, path = entry.path, result = result) }
        }
    }

    private suspend fun readFileHunks(entry: GitStatusEntry): GitViewResult<FileHunksState.Loaded> {
        if (entry.isUntracked) {
            return when (val result = dataSource.loadUntrackedFileDiff(path = entry.path)) {
                is GitViewResult.Failure -> {
                    result
                }
                is GitViewResult.Success -> {
                    GitViewResult.Success(
                        value = FileHunksState.Loaded(
                            path = entry.path,
                            unstaged = result.value,
                            staged = null,
                            hasFilter = false
                        )
                    )
                }
            }
        }
        return coroutineScope {
            val filter = async { dataSource.hasFilterAttribute(path = entry.path) }
            val unstaged = if (entry.workTreeStatus != GitStatusEntry.UNCHANGED) {
                async { dataSource.loadFileDiff(path = entry.path, originalPath = null, staged = false) }
            } else {
                null
            }
            val staged = if (entry.indexStatus != GitStatusEntry.UNCHANGED) {
                async { dataSource.loadFileDiff(path = entry.path, originalPath = entry.originalPath, staged = true) }
            } else {
                null
            }
            val hasFilter = when (val result = filter.await()) {
                is GitViewResult.Failure -> {
                    return@coroutineScope result
                }
                is GitViewResult.Success -> {
                    result.value
                }
            }
            val unstagedDiff = when (val result = unstaged?.await()) {
                null -> {
                    null
                }
                is GitViewResult.Failure -> {
                    return@coroutineScope result
                }
                is GitViewResult.Success -> {
                    result.value
                }
            }
            val stagedDiff = when (val result = staged?.await()) {
                null -> {
                    null
                }
                is GitViewResult.Failure -> {
                    return@coroutineScope result
                }
                is GitViewResult.Success -> {
                    result.value
                }
            }
            GitViewResult.Success(
                value = FileHunksState.Loaded(
                    path = entry.path,
                    unstaged = unstagedDiff,
                    staged = stagedDiff,
                    hasFilter = hasFilter
                )
            )
        }
    }

    private fun applyFileHunks(generation: Int, path: String, result: GitViewResult<FileHunksState.Loaded>) {
        val current = state.value
        if (generation != hunkGeneration.get() || current.selectedStatusPath != path || !changesViewVisible(state = current)) {
            LOG.debug("Dropping stale Visual Git hunks")
            return
        }
        state.value = current.copy(
            fileHunks = when (result) {
                is GitViewResult.Success -> {
                    result.value
                }
                is GitViewResult.Failure -> {
                    LOG.warn("Visual Git could not load the hunks of a pending file")
                    FileHunksState.Failed(path = path, message = result.message)
                }
            }
        )
    }

    private fun clearHunks() {
        hunkGeneration.incrementAndGet()
        hunkJob?.cancel()
        hunkJob = null
        if (state.value.fileHunks != FileHunksState.None) {
            state.value = state.value.copy(fileHunks = FileHunksState.None)
        }
    }

    fun setHistoryScope(scope: HistoryScope) {
        val previous = state.value.historyScope
        if (scope == previous) return
        LOG.info("User changed the Visual Git branch scope to $scope")
        if (scope.includeRemotes != previous.includeRemotes) {
            onShowRemoteBranchesChanged(scope.includeRemotes)
        }
        state.value = state.value.copy(historyScope = scope)
        refresh(resetCommits = true)
    }

    /** Shows or hides the Commit column and persists the choice. No refresh: the column is a pure view option. */
    fun setShowCommitHashes(show: Boolean) {
        if (show == state.value.showCommitHashes) {
            return
        }
        LOG.info("User toggled Show Commit Hashes in the Visual Git to $show")
        onShowCommitHashesChanged(show)
        state.value = state.value.copy(showCommitHashes = show)
    }

    /** Switches the history between date order and ancestor order, persists the choice, and reloads the first page. */
    fun setUseAncestorOrdering(enabled: Boolean) {
        val order = if (enabled) HistoryOrder.ANCESTOR else HistoryOrder.DATE
        if (order == state.value.historyOrder) {
            return
        }
        LOG.info("User toggled Use Ancestor Ordering in the Visual Git to $enabled")
        onUseAncestorOrderingChanged(enabled)
        state.value = state.value.copy(historyOrder = order)
        refresh(resetCommits = true)
    }

    /**
     * Updates one commit-table column during a drag without persisting it. The caller resolves Graph's lane minimum
     * and an automatic Description's current width before passing the absolute [widthDp].
     */
    fun resizeCommitTableLayout(column: GitViewCommitColumn, widthDp: Int) {
        val current = state.value.commitTableLayout
        val updated = current.withWidthDp(column = column, widthDp = widthDp)
        if (updated == current) {
            return
        }
        state.value = state.value.copy(commitTableLayout = updated)
        commitTableLayoutDirty = true
    }

    /** Persists the final layout once when a drag ends or is cancelled; intermediate drag deltas stay in memory. */
    fun commitTableLayoutResizeFinished() {
        if (!commitTableLayoutDirty) {
            return
        }
        commitTableLayoutDirty = false
        val layout = state.value.commitTableLayout.sanitized()
        state.value = state.value.copy(commitTableLayout = layout)
        LOG.info(
            "User resized Visual Git commit-table columns: graph=${layout.graphWidthDp}, date=${layout.dateWidthDp}, " +
                "author=${layout.authorWidthDp}, commit=${layout.commitWidthDp}, description=${layout.descriptionWidthDp}"
        )
        onCommitTableLayoutChanged(layout)
    }

    /** Copies the name of a branch from the sidebar context menu. */
    fun copyBranchName(branchName: String) {
        LOG.info("User copied a branch name from the Visual Git context menu")
        copyToClipboard(branchName)
    }

    /** Copies the full hash of [commit] to the clipboard (context menu "Copy Commit Hash"). */
    fun copyCommitHash(commit: GitLogCommit) {
        LOG.info("User copied a full commit hash from the Visual Git context menu")
        copyToClipboard(commit.hash)
    }

    /** Copies the short hash of [commit] to the clipboard (context menu "Copy Short Commit Hash"). */
    fun copyShortCommitHash(commit: GitLogCommit) {
        LOG.info("User copied a short commit hash from the Visual Git context menu")
        copyToClipboard(commit.shortHash)
    }

    /** The Bitbucket match of [commit]'s author, or null. */
    fun authorMatch(commit: GitLogCommit): GitViewAuthorMatch? {
        return state.value.authorMatches[GitViewAuthor(name = commit.authorName, email = commit.authorEmail)]
    }

    /** The loaded avatar at [url], or null while it is not loaded. */
    fun loadedAvatarIcon(url: String): javax.swing.Icon? {
        return authorAvatars.loadedIconOrNull(url = url)
    }

    fun setSidebarFilter(filter: String) {
        state.value = state.value.copy(sidebarFilter = filter)
    }

    fun toggleSidebarSection(section: SidebarSection) {
        LOG.info("User toggled the $section section of the Visual Git")
        val collapsed = state.value.collapsedSidebarSections
        state.value = state.value.copy(collapsedSidebarSections = if (section in collapsed) collapsed - section else collapsed + section)
        if (section == SidebarSection.PULL_REQUESTS && pullRequestsExpanded()) {
            when (state.value.pullRequests) {
                SidebarPullRequestsState.NotLoaded,
                SidebarPullRequestsState.NotConfigured,
                SidebarPullRequestsState.Failed -> loadPullRequests(refresh = PullRequestCacheRefresh.IfStale)
                else -> Unit
            }
        }
    }

    private fun pullRequestsExpanded(): Boolean {
        return SidebarSection.PULL_REQUESTS !in state.value.collapsedSidebarSections
    }

    /**
     * What the Rename Branch dialog should say about open pull requests whose source is [source]. The lookup is live
     * and never cached. Runs off the EDT like [loadPullRequests] and never throws for a Bitbucket failure.
     */
    suspend fun renamePullRequestCheck(source: RemoteBranchTarget): RenamePullRequestCheck {
        val repository = state.value.repository
        if (!repository.hasBitbucketRemote) {
            LOG.info("Visual Git branch rename pull request check: outcome=NotApplicable, count=0")
            return RenamePullRequestCheck.NotApplicable
        }
        val workspace = repository.workspace
        val repoSlug = repository.repoSlug
        if (workspace == null || repoSlug == null || source.remote != repository.remoteName) {
            LOG.info("Visual Git branch rename pull request check: outcome=NotApplicable, count=0")
            return RenamePullRequestCheck.NotApplicable
        }
        val check = try {
            val result = withContext(Dispatchers.Default) {
                pullRequestSource.listOpenPullRequestsFromBranch(
                    workspace = workspace,
                    repoSlug = repoSlug,
                    sourceBranch = source.branch
                )
            }
            when (result) {
                GitViewPullRequestsResult.NotConfigured -> {
                    RenamePullRequestCheck.Unavailable
                }
                is GitViewPullRequestsResult.Listed -> {
                    when (val listResult = result.result) {
                        is PullRequestListResult.Success -> {
                            val open = openPullRequestsFromBranch(
                                summaries = listResult.pullRequests,
                                sourceBranch = source.branch
                            )
                            if (open.isEmpty()) {
                                RenamePullRequestCheck.NoneOpen
                            } else {
                                RenamePullRequestCheck.Open(pullRequests = open)
                            }
                        }
                        is PullRequestListResult.Failed -> {
                            RenamePullRequestCheck.Unavailable
                        }
                    }
                }
            }
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            LOG.warn("Visual Git could not check open pull requests for a branch rename", exception)
            RenamePullRequestCheck.Unavailable
        }
        val count = (check as? RenamePullRequestCheck.Open)?.pullRequests?.size ?: 0
        LOG.info("Visual Git branch rename pull request check: outcome=${check.javaClass.simpleName}, count=$count")
        return check
    }

    /** Loads the open pull requests. Must be called on the EDT. */
    private fun loadPullRequests(refresh: PullRequestCacheRefresh) {
        val repository = state.value.repository
        if (!repository.hasBitbucketRemote) {
            return
        }
        val workspace = repository.workspace
        val repoSlug = repository.repoSlug
        if (workspace == null || repoSlug == null) {
            LOG.info("Cannot load Visual Git pull requests: the Bitbucket remote is incomplete")
            return
        }
        when (state.value.pullRequests) {
            SidebarPullRequestsState.NotLoaded,
            SidebarPullRequestsState.NotConfigured,
            SidebarPullRequestsState.Failed -> {
                state.value = state.value.copy(pullRequests = SidebarPullRequestsState.Loading)
            }
            else -> {}
        }
        val loadGeneration = pullRequestGeneration.incrementAndGet()
        coroutineScope.launch {
            val outcome = try {
                when (val result = pullRequestSource.listPullRequests(workspace = workspace, repoSlug = repoSlug, refresh = refresh)) {
                    GitViewPullRequestsResult.NotConfigured -> PullRequestLoadOutcome.NotConfigured
                    is GitViewPullRequestsResult.Listed -> pullRequestLoadOutcome(result = result.result)
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                LOG.warn("Visual Git could not load pull requests for $workspace/$repoSlug", exception)
                PullRequestLoadOutcome.Failed
            }
            runOnEdt {
                if (pullRequestGeneration.get() == loadGeneration) {
                    state.value = state.value.copy(pullRequests = appliedPullRequests(outcome = outcome))
                } else {
                    LOG.debug("Dropping a stale Visual Git pull request load")
                }
            }
        }
    }

    private fun pullRequestLoadOutcome(result: PullRequestListResult): PullRequestLoadOutcome {
        return when (result) {
            is PullRequestListResult.Success -> {
                val open = openSidebarPullRequests(summaries = result.pullRequests)
                LOG.debug("Loaded ${open.size} open pull request(s) for Visual Git (${result.source})")
                PullRequestLoadOutcome.Loaded(
                    pullRequests = open,
                    isStale = result.source == PullRequestListSource.StaleFallback
                )
            }
            is PullRequestListResult.Failed -> {
                LOG.debug("Visual Git pull request listing failed")
                PullRequestLoadOutcome.Failed
            }
        }
    }

    private fun appliedPullRequests(outcome: PullRequestLoadOutcome): SidebarPullRequestsState {
        return when (outcome) {
            PullRequestLoadOutcome.NotConfigured -> {
                SidebarPullRequestsState.NotConfigured
            }
            is PullRequestLoadOutcome.Loaded -> {
                SidebarPullRequestsState.Loaded(pullRequests = outcome.pullRequests, isStale = outcome.isStale)
            }
            PullRequestLoadOutcome.Failed -> {
                val previous = state.value.pullRequests
                if (previous is SidebarPullRequestsState.Loaded) {
                    previous.copy(isStale = true)
                } else {
                    SidebarPullRequestsState.Failed
                }
            }
        }
    }

    /** Opens [pullRequest] in its own PR work tree window, or focuses this window when it is that PR's work tree. */
    fun openPullRequest(pullRequest: SidebarPullRequest) {
        val current = isCurrentWorktreePullRequest(pullRequest = pullRequest, currentWorktree = state.value.currentWorktree)
        LOG.info("User opened pull request #${pullRequest.id} from the Visual Git sidebar (current=$current)")
        showPullRequestOpenFeedback(pullRequestId = pullRequest.id)
        val repository = state.value.repository
        val workspace = repository.workspace
        val repoSlug = repository.repoSlug
        if (workspace == null || repoSlug == null) {
            LOG.info("Cannot open pull request #${pullRequest.id}: the repository has no Bitbucket coordinates")
            return
        }
        pullRequestSource.openPullRequest(workspace = workspace, repoSlug = repoSlug, prNumber = pullRequest.id)
    }

    /** Shows the spinner and row highlight for [openFeedbackDuration], restarting when another row is clicked. */
    private fun showPullRequestOpenFeedback(pullRequestId: Long) {
        val feedbackGeneration = pullRequestOpeningGeneration.incrementAndGet()
        pullRequestOpeningJob?.cancel()
        state.value = state.value.copy(openingPullRequestId = pullRequestId)
        pullRequestOpeningJob = coroutineScope.launch {
            openFeedbackDelay(openFeedbackDuration)
            runOnEdt {
                if (pullRequestOpeningGeneration.get() == feedbackGeneration && state.value.openingPullRequestId == pullRequestId) {
                    state.value = state.value.copy(openingPullRequestId = null)
                }
            }
        }
    }

    /** Opens the Diffy settings page, then reloads the section when the modal dialog closes. Called on the EDT. */
    fun signInClicked() {
        LOG.info("User clicked Sign in to Bitbucket in the Visual Git sidebar")
        openSettings()
        loadPullRequests(refresh = PullRequestCacheRefresh.Force)
    }

    /** Collapses or expands the worktree node at [path] (a `Path.toString()`) of the Local section. */
    fun toggleWorktreeNode(path: String) {
        val collapsed = state.value.collapsedWorktreePaths
        val nowCollapsed = path !in collapsed
        LOG.info("User toggled a worktree node of the Visual Git: collapsed=$nowCollapsed")
        state.value = state.value.copy(collapsedWorktreePaths = if (nowCollapsed) collapsed + path else collapsed - path)
    }

    /**
     * Opens the work tree [node] in its own IDE window, or focuses that window, together with its `visual.git` tab. A
     * pull request work tree opens through the pull request flow, so its window also gets the pull request editor tab.
     * Called on the EDT.
     */
    fun openWorktreeInAnotherWindow(node: LocalWorktreeNode) {
        if (!worktreeWindowOpenOffered(node = node) || !worktreeWindowOpenEnabled(node = node, state = state.value)) {
            LOG.info("Open in Another Window was requested in the Visual Git while unavailable")
            return
        }
        val repository = state.value.repository
        val pullRequestId = node.location.pullRequestId
        val workspace = repository.workspace
        val repoSlug = repository.repoSlug
        if (pullRequestId != null && workspace != null && repoSlug != null) {
            LOG.info("User opened PR work tree #$pullRequestId in another window from the Visual Git sidebar")
            showPullRequestOpenFeedback(pullRequestId = pullRequestId)
            pullRequestSource.openPullRequest(
                workspace = workspace,
                repoSlug = repoSlug,
                prNumber = pullRequestId
            )
            return
        }
        LOG.info(
            "User opened a Visual Git work tree in another window: " +
                "mainWorktree=${node.location.isMainWorktree}, pullRequestWorktree=${pullRequestId != null}"
        )
        val pathKey = node.location.path.toString()
        state.value = state.value.copy(worktreeWindowOpeningPaths = state.value.worktreeWindowOpeningPaths + pathKey)
        coroutineScope.launch {
            var opened = false
            var cancelled = false
            try {
                opened = worktreeAttacher.openWorktreeWindow(
                    displayName = repository.displayName,
                    worktreePath = node.location.path
                )
            } catch (exception: CancellationException) {
                cancelled = true
                throw exception
            } catch (exception: Exception) {
                LOG.warn("Opening a Visual Git work tree in another window failed", exception)
            } finally {
                runOnEdt {
                    state.value = state.value.copy(
                        worktreeWindowOpeningPaths = state.value.worktreeWindowOpeningPaths - pathKey,
                        errorMessage = if (!opened && !cancelled) {
                            worktreeAttachMessages.openWindowFailed(node.folderName)
                        } else {
                            state.value.errorMessage
                        }
                    )
                }
            }
        }
    }

    fun dismissMessages() {
        state.value = state.value.copy(errorMessage = null, infoMessage = null, squashUndo = null)
    }

    fun loadMore() {
        val current = state.value
        if (current.loadingMore || !current.canLoadMore) return
        LOG.info("User loaded more commits in the Visual Git: loaded=${current.commits.size}")
        loadPages(targetHash = null, maxPages = 1)
    }

    /** Highlights the commit [hash] points at, loading up to [MAX_JUMP_PAGES] more pages when it is not loaded yet. */
    fun jumpToCommit(hash: String) {
        LOG.info("User jumped to ${hash.take(GitLogCommit.SHORT_HASH_LENGTH)} in the Visual Git")
        if (state.value.commits.any { commit -> commit.hash == hash }) {
            state.value = state.value.copy(
                highlightedCommitHash = hash,
                commitSelectionAnchorHash = hash,
                workingTreeSelected = false,
                infoMessage = null
            )
            clearHunks()
            loadCommitDetail(hash = hash)
            return
        }
        if (!state.value.canLoadMore || state.value.loadingMore) {
            state.value = state.value.copy(infoMessage = jumpTargetNotLoadedMessage())
            return
        }
        loadPages(targetHash = hash, maxPages = MAX_JUMP_PAGES)
    }

    fun toggleStaged(path: String) {
        val current = state.value
        val entry = current.statusEntries.firstOrNull { candidate -> candidate.path == path } ?: return
        if (current.stagingInProgress || entry.isConflicted) return
        val unstage = entry.stageState == GitStageState.STAGED
        LOG.info("User ${if (unstage) "unstaged" else "staged"} a file in the Visual Git")
        changeStaging(entries = listOf(entry), unstage = unstage)
    }

    fun toggleAllStaged() {
        val current = state.value
        if (current.stagingInProgress) return
        val toggleable = current.statusEntries.filterNot { entry -> entry.isConflicted }
        val unstage = masterCheckboxState(entries = current.statusEntries) == MasterCheckboxState.ON
        val affected = if (unstage) toggleable else toggleable.filter { entry -> entry.stageState != GitStageState.STAGED }
        if (affected.isEmpty()) return
        LOG.info("User ${if (unstage) "unstaged" else "staged"} all pending files in the Visual Git: count=${affected.size}")
        changeStaging(entries = affected, unstage = unstage)
    }

    /**
     * Restores the requested files from HEAD in both the index and the working tree. The requested paths are
     * re-resolved against the current state so a stale menu or dialog cannot discard a newly added file.
     */
    fun discardChanges(paths: List<String>) {
        val current = state.value
        if (!pendingFileActionsEnabled(state = current)) {
            LOG.info("Discard was requested in the Visual Git while another write runs")
            return
        }
        val requestedPaths = paths.toSet()
        val isInitialRepository = current.branchInfo?.isInitial == true
        val entries = current.statusEntries.filter { entry ->
            entry.path in requestedPaths && canDiscard(entry = entry, isInitialRepository = isInitialRepository)
        }
        if (entries.isEmpty()) {
            LOG.info("Discard was requested in the Visual Git without an eligible file")
            return
        }
        LOG.info("User discarded changes in the Visual Git: count=${entries.size}")
        val pathsToRestore = discardPaths(entries = entries)
        state.value = current.copy(stagingInProgress = true)
        coroutineScope.launch {
            val result = dataSource.discardChanges(paths = pathsToRestore)
            runOnEdt { finishDiscardChanges(count = entries.size, result = result) }
        }
    }

    private fun finishDiscardChanges(count: Int, result: GitViewResult<Unit>) {
        when (result) {
            is GitViewResult.Success -> {
                errorToKeep = null
                state.value = state.value.copy(
                    stagingInProgress = false,
                    infoMessage = pendingFileMessages.discarded(count),
                    errorMessage = null
                )
            }
            is GitViewResult.Failure -> {
                LOG.warn("Discarding changes failed in the Visual Git: count=$count")
                errorToKeep = result.message
                state.value = state.value.copy(
                    stagingInProgress = false,
                    infoMessage = null,
                    errorMessage = result.message
                )
            }
        }
        onWorkingTreeChanged()
        refresh()
    }

    /**
     * Deletes the requested new files after verifying, against git, that none exists in HEAD or the upstream branch.
     * Any failed safety check aborts the whole operation, so an unreadable repository never causes a deletion.
     */
    fun removeNewFiles(paths: List<String>) {
        val current = state.value
        if (!pendingFileActionsEnabled(state = current)) {
            LOG.info("Deleting new files was requested in the Visual Git while another write runs")
            return
        }
        val requestedPaths = paths.toSet()
        val entries = current.statusEntries.filter { entry -> entry.path in requestedPaths && canRemove(entry = entry) }
        if (entries.isEmpty()) {
            LOG.info("Deleting new files was requested in the Visual Git without an eligible file")
            return
        }
        LOG.info("User deleted new files in the Visual Git: count=${entries.size}")
        state.value = current.copy(stagingInProgress = true)
        coroutineScope.launch {
            val outcome = removeNewFilesSafely(entries = entries)
            runOnEdt { finishRemoveNewFiles(outcome = outcome) }
        }
    }

    private suspend fun removeNewFilesSafely(entries: List<GitStatusEntry>): PendingFileRemovalOutcome {
        val candidatePaths = entries.map { entry -> entry.path }
        val branch = when (val status = dataSource.loadStatus()) {
            is GitViewResult.Success -> {
                status.value.branch
            }
            is GitViewResult.Failure -> {
                return PendingFileRemovalOutcome(safetyFailure = status.message)
            }
        }
        var inHead = emptySet<String>()
        var inUpstream = emptySet<String>()
        if (!branch.isInitial) {
            when (val result = dataSource.loadPathsInRevision(revision = "HEAD", paths = candidatePaths)) {
                is GitViewResult.Success -> {
                    inHead = result.value
                }
                is GitViewResult.Failure -> {
                    return PendingFileRemovalOutcome(safetyFailure = result.message)
                }
            }
        }
        if (branch.upstream != null) {
            when (val result = loadUpstreamRevision(branch = branch)) {
                is GitViewResult.Success -> {
                    val upstreamRevision = result.value
                    if (upstreamRevision != null) {
                        when (val paths = dataSource.loadPathsInRevision(revision = upstreamRevision, paths = candidatePaths)) {
                            is GitViewResult.Success -> {
                                inUpstream = paths.value
                            }
                            is GitViewResult.Failure -> {
                                return PendingFileRemovalOutcome(safetyFailure = paths.message)
                            }
                        }
                    }
                }
                is GitViewResult.Failure -> {
                    return PendingFileRemovalOutcome(safetyFailure = result.message)
                }
            }
        }
        val refusedPaths = inHead + inUpstream
        val refusedCount = entries.count { entry -> entry.path in refusedPaths }
        val allowed = entries.filterNot { entry -> entry.path in refusedPaths }
        if (allowed.isEmpty()) {
            return PendingFileRemovalOutcome(refusedCount = refusedCount)
        }
        val toUnstage = allowed
            .filter { entry -> !entry.isUntracked && entry.isAdded }
            .map { entry -> entry.path }
        if (toUnstage.isNotEmpty()) {
            val result = dataSource.unstage(paths = toUnstage, isInitialRepository = branch.isInitial)
            if (result is GitViewResult.Failure) {
                return PendingFileRemovalOutcome(refusedCount = refusedCount, unstageFailure = result.message)
            }
        }
        val allowedPaths = allowed.map { entry -> entry.path }
        val failures = try {
            deleteNewFiles(allowedPaths)
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            LOG.warn("Deleting new files failed unexpectedly in the Visual Git", exception)
            allowedPaths.associateWith { exception.message.orEmpty() }
        }
        return PendingFileRemovalOutcome(
            refusedCount = refusedCount,
            deletedCount = allowedPaths.count { path -> path !in failures },
            deleteFailures = failures
        )
    }

    private fun finishRemoveNewFiles(outcome: PendingFileRemovalOutcome) {
        val safetyFailure = outcome.safetyFailure
        val unstageFailure = outcome.unstageFailure
        when {
            safetyFailure != null -> {
                LOG.warn("Deleting new files was aborted in the Visual Git because a safety check failed")
                showRemoveError(message = safetyFailure)
            }
            unstageFailure != null -> {
                LOG.warn("Deleting new files was aborted in the Visual Git because unstaging failed")
                showRemoveError(message = unstageFailure)
            }
            else -> {
                val infoParts = mutableListOf<String>()
                if (outcome.deletedCount > 0) {
                    infoParts += pendingFileMessages.removed(outcome.deletedCount)
                }
                if (outcome.refusedCount > 0) {
                    infoParts += pendingFileMessages.refused(outcome.refusedCount)
                }
                if (outcome.deleteFailures.isNotEmpty()) {
                    LOG.warn("Deleting new files failed in the Visual Git: count=${outcome.deleteFailures.size}")
                    val (path, reason) = outcome.deleteFailures.entries.first()
                    infoParts += pendingFileMessages.removeFailed(path, reason)
                    showRemoveError(message = infoParts.joinToString(separator = " "))
                } else {
                    errorToKeep = null
                    state.value = state.value.copy(
                        stagingInProgress = false,
                        infoMessage = infoParts.joinToString(separator = " ").ifEmpty { null },
                        errorMessage = null
                    )
                }
            }
        }
        onWorkingTreeChanged()
        refresh()
    }

    private fun showRemoveError(message: String) {
        errorToKeep = message
        state.value = state.value.copy(stagingInProgress = false, infoMessage = null, errorMessage = message)
    }

    /** The full upstream ref to check before deleting; a local-tracking branch uses refs/heads. */
    private suspend fun loadUpstreamRevision(branch: GitStatusBranchInfo): GitViewResult<String?> {
        val upstream = branch.upstream ?: return GitViewResult.Success(value = null)
        val remoteNames = when (val result = dataSource.loadRemoteNames()) {
            is GitViewResult.Success -> {
                result.value
            }
            is GitViewResult.Failure -> {
                return GitViewResult.Failure(message = result.message)
            }
        }
        val refs = when (val result = dataSource.loadRefs(remoteNames = remoteNames)) {
            is GitViewResult.Success -> {
                result.value
            }
            is GitViewResult.Failure -> {
                return GitViewResult.Failure(message = result.message)
            }
        }
        if (refs.isEmpty()) {
            return GitViewResult.Success(value = fallbackUpstreamRevision(upstream = upstream, remoteNames = remoteNames))
        }
        val current = refs.firstOrNull { ref -> ref.kind == GitRefKind.LOCAL && ref.isHead }
        if (current == null || branch.head == null || current.shortName != branch.head || current.upstream != upstream) {
            LOG.debug("Visual Git could not match the upstream to the current branch")
            return GitViewResult.Failure(message = "Could not verify the upstream branch")
        }
        val remote = current.upstreamRemote
        val target = current.upstreamBranch
        if (remote == null || target == null) {
            return GitViewResult.Success(value = fallbackUpstreamRevision(upstream = upstream, remoteNames = remoteNames))
        }
        val revision = if (remote == ".") "refs/heads/$target" else "refs/remotes/$remote/$target"
        return GitViewResult.Success(value = revision)
    }

    /** Used when refs are not available; a known remote prefix means remote-tracking, otherwise local-tracking. */
    private fun fallbackUpstreamRevision(upstream: String, remoteNames: List<String>): String {
        if (upstream.startsWith("refs/")) {
            return upstream
        }
        val isRemote = remoteNames.any { remote -> upstream == remote || upstream.startsWith("$remote/") }
        return if (isRemote) "refs/remotes/$upstream" else "refs/heads/$upstream"
    }

    fun setCommitMessage(message: String) {
        state.value = state.value.copy(commitMessage = message)
    }

    /** Shows or hides "Generate commit message with Kiro"; hiding it stops a running request. */
    fun setKiroCommitMessageAvailable(available: Boolean) {
        val current = state.value
        if (current.kiroCommitMessageAvailable == available) {
            return
        }
        LOG.debug("Kiro commit message generation available in the Visual Git: $available")
        if (!available && current.commitMessageGenerating) {
            stopCommitMessageGeneration()
        }
        state.value = state.value.copy(kiroCommitMessageAvailable = available)
    }

    /**
     * Asks Kiro for a commit message for the staged changes and puts it into the message box, replacing its text. A
     * click while a request runs stops it instead.
     */
    fun generateCommitMessage() {
        val current = state.value
        if (current.commitMessageGenerating) {
            cancelCommitMessageGeneration()
            return
        }
        if (!commitMessageGenerationEnabled(state = current)) {
            LOG.info("Generate commit message with Kiro was requested in the Visual Git while unavailable")
            return
        }
        LOG.info("User clicked Generate commit message with Kiro in the Visual Git: staged=${stagedFileCount(state = current)}")
        val generation = commitMessageGeneration.incrementAndGet()
        state.value = current.copy(commitMessageGenerating = true)
        commitMessageJob = coroutineScope.launch {
            val outcome = withTimeoutOrNull(commitMessageGenerationTimeout) {
                when (val changes = dataSource.loadStagedChanges(maxDiffBytes = COMMIT_MESSAGE_MAX_DIFF_BYTES)) {
                    is GitViewResult.Success -> {
                        commitMessageGenerator.generate(changes = changes.value)
                    }
                    is GitViewResult.Failure -> {
                        LOG.debug("Reading the staged changes for a commit message failed: ${changes.message}")
                        CommitMessageGeneration.Failed
                    }
                }
            }
            runOnEdt { finishCommitMessageGeneration(generation = generation, outcome = outcome) }
        }
    }

    /** Stops a running "Generate commit message with Kiro" request; its late result is ignored. */
    fun cancelCommitMessageGeneration() {
        LOG.info("User stopped generating the commit message with Kiro in the Visual Git")
        stopCommitMessageGeneration()
    }

    private fun stopCommitMessageGeneration() {
        commitMessageGeneration.incrementAndGet()
        commitMessageJob?.cancel()
        commitMessageJob = null
        state.value = state.value.copy(commitMessageGenerating = false)
    }

    /** [outcome] null means the request reached [commitMessageGenerationTimeout]. */
    private fun finishCommitMessageGeneration(generation: Int, outcome: CommitMessageGeneration?) {
        if (generation != commitMessageGeneration.get()) {
            LOG.debug("Dropped the result of a stopped commit message request")
            return
        }
        commitMessageJob = null
        val error = when (outcome) {
            is CommitMessageGeneration.Generated -> {
                LOG.info("Kiro wrote a commit message in the Visual Git")
                errorToKeep = null
                state.value = state.value.copy(commitMessageGenerating = false, commitMessage = outcome.message, errorMessage = null)
                return
            }
            null -> {
                val seconds = commitMessageGenerationTimeout.inWholeSeconds.toInt()
                LOG.warn("Kiro did not write a commit message within $seconds s")
                commitMessageGenerationMessages.timedOut(seconds)
            }
            CommitMessageGeneration.NotLoggedIn -> {
                LOG.info("Kiro could not write a commit message: kiro-cli is not logged in")
                commitMessageGenerationMessages.notLoggedIn()
            }
            CommitMessageGeneration.Failed -> {
                LOG.warn("Kiro could not write a commit message in the Visual Git")
                commitMessageGenerationMessages.failed()
            }
        }
        errorToKeep = error
        state.value = state.value.copy(commitMessageGenerating = false, errorMessage = error, infoMessage = null)
    }

    fun setPushAfterCommit(enabled: Boolean) {
        LOG.info("User toggled push after commit in the Visual Git: enabled=$enabled")
        state.value = state.value.copy(pushAfterCommit = enabled)
    }

    /** Reads the repository and inherited identities for the commit author dialog; the data source switches to IO. */
    suspend fun loadCommitAuthorSettings(): GitViewResult<GitCommitAuthorSettings> {
        return dataSource.loadCommitAuthorSettings()
    }

    /**
     * Applies the dialog's choice to this repository's config: writes the override or removes it. A commit cannot
     * start until the write and the following refresh have finished.
     */
    fun updateCommitAuthor(request: CommitAuthorRequest) {
        if (!commitAuthorSettingsAvailable(state = state.value)) {
            LOG.info("Commit author update was requested in the Visual Git while unavailable")
            return
        }
        LOG.info(
            "User changed the commit author in the Visual Git: override=${request is CommitAuthorRequest.Override}"
        )
        state.value = state.value.copy(commitAuthorUpdateInProgress = true)
        coroutineScope.launch {
            val result = when (request) {
                is CommitAuthorRequest.Override -> {
                    dataSource.setRepositoryCommitAuthor(
                        name = request.name.trim(),
                        email = request.email.trim()
                    )
                }
                CommitAuthorRequest.UseInherited -> {
                    dataSource.clearRepositoryCommitAuthor()
                }
            }
            runOnEdt { finishCommitAuthorUpdate(request = request, result = result) }
        }
    }

    private fun finishCommitAuthorUpdate(request: CommitAuthorRequest, result: GitViewResult<Unit>) {
        when (result) {
            is GitViewResult.Success -> {
                val message = when (request) {
                    is CommitAuthorRequest.Override -> commitAuthorMessages.overridden()
                    CommitAuthorRequest.UseInherited -> commitAuthorMessages.inherited()
                }
                errorToKeep = null
                state.value = state.value.copy(
                    commitAuthorUpdateInProgress = false,
                    infoMessage = message,
                    errorMessage = null
                )
            }
            is GitViewResult.Failure -> {
                LOG.warn("Changing the commit author failed in the Visual Git")
                errorToKeep = result.message
                state.value = state.value.copy(
                    commitAuthorUpdateInProgress = false,
                    errorMessage = result.message,
                    infoMessage = null
                )
            }
        }
        refresh()
    }

    fun commit() {
        val current = state.value
        val blocker = commitBlocker(state = current)
        if (blocker != null) {
            LOG.info("User tried to commit in the Visual Git but it is blocked: $blocker")
            return
        }
        val staged = current.statusEntries.count { entry -> entry.stageState != GitStageState.UNSTAGED }
        val target = pushTarget(state = current)?.takeIf { current.pushAfterCommit && pushAllowed(state = current) }
        LOG.info("User committed in the Visual Git: staged=$staged, push=${target != null}")
        val message = current.commitMessage
        state.value = current.copy(commitInProgress = true)
        coroutineScope.launch {
            val committed = dataSource.commit(message = message)
            val pushed = if (committed is GitViewResult.Success && target != null) {
                dataSource.push(remote = target.remote, branch = target.branch, setUpstream = target.setUpstream)
            } else {
                null
            }
            runOnEdt { finishCommit(committed = committed, pushed = pushed, target = target, staged = staged) }
        }
    }

    private fun finishCommit(committed: GitViewResult<Int>, pushed: GitViewResult<Unit>?, target: PushTarget?, staged: Int) {
        if (committed is GitViewResult.Failure) {
            LOG.warn("Committing failed in the Visual Git")
            errorToKeep = committed.message
            state.value = state.value.copy(commitInProgress = false, errorMessage = committed.message)
            refresh()
            return
        }
        val pushFailure = pushed as? GitViewResult.Failure
        val committedFiles = (committed as GitViewResult.Success).value.takeIf { count -> count > 0 } ?: staged
        val info = if (target != null && pushFailure == null) {
            commitMessages.committedAndPushed(committedFiles, target.label)
        } else {
            commitMessages.committed(committedFiles)
        }
        if (pushFailure != null) {
            LOG.warn("Pushing after the commit failed in the Visual Git")
            errorToKeep = pushFailure.message
        }
        state.value = state.value.copy(
            commitInProgress = false,
            commitMessage = "",
            infoMessage = info,
            errorMessage = pushFailure?.message
        )
        refresh()
    }

    /** Runs the native Push dialog's request as a cancellable background task. */
    fun push(request: GitViewPushRequest) {
        if (state.value.pushInProgress) {
            LOG.info("User tried to push in the Visual Git while another push runs")
            return
        }
        if (state.value.branchRenameInProgress || state.value.squashInProgress || state.value.squashUndoInProgress) {
            LOG.info("User tried to push in the Visual Git while a branch rename or squash runs")
            return
        }
        val tracked = request.branches.count { branch -> branch.setUpstream }
        LOG.info(
            "User pushed in the Visual Git: remote=${request.remote}, branches=${request.branches.size}, " +
                "tracked=$tracked, tags=${request.pushAllTags}"
        )
        state.value = state.value.copy(pushInProgress = true)
        coroutineScope.launch {
            try {
                var outcome: GitViewResult<GitPushOutcome>? = null
                runInBackground(pushMessages.progressTitle(request.remote)) {
                    outcome = dataSource.pushBranches(
                        remote = request.remote,
                        branches = request.branches,
                        pushAllTags = request.pushAllTags
                    )
                }
                val result = outcome ?: GitViewResult.Failure(message = pushMessages.failed())
                refreshGit4IdeaAfter(action = "a push")
                runOnEdt { finishPush(request = request, result = result) }
            } catch (exception: CancellationException) {
                LOG.info("User cancelled pushing in the Visual Git: remote=${request.remote}")
                runOnEdt { finishCancelledPush() }
                throw exception
            }
        }
    }

    private fun finishPush(request: GitViewPushRequest, result: GitViewResult<GitPushOutcome>) {
        if (result is GitViewResult.Failure) {
            LOG.warn("Pushing in the Visual Git failed")
            val message = result.message.ifBlank { pushMessages.failed() }
            errorToKeep = message
            state.value = state.value.copy(
                pushInProgress = false,
                errorMessage = message,
                infoMessage = null
            )
            refresh()
            return
        }
        val report = pushResultSummary(outcome = (result as GitViewResult.Success).value)
        if (report.rejected.isNotEmpty()) {
            LOG.warn("Pushing in the Visual Git had rejected refs: count=${report.rejected.size}")
        }
        val errorParts = mutableListOf<String>()
        if (report.rejected.isNotEmpty()) {
            val branches = report.rejected.joinToString(", ") { ref ->
                "${ref.localBranch} ${ref.summary}".trimEnd()
            }
            errorParts += pushMessages.rejected(branches)
        }
        if (report.trackingFailures.isNotEmpty()) {
            errorParts += pushMessages.trackingFailed(report.trackingFailures.joinToString(", "))
        }
        if (report.tagsFailed) {
            errorParts += pushMessages.tagsFailed()
        }
        val errorText = errorParts.joinToString("; ").ifEmpty { null }
        val infoText = when (val summary = report.summary) {
            is PushResultSummary.Pushed -> {
                if (summary.tagsPushed) {
                    pushMessages.pushedWithTags(request.remote, summary.branchCount)
                } else {
                    pushMessages.pushed(request.remote, summary.branchCount)
                }
            }
            PushResultSummary.TagsOnly -> {
                pushMessages.tagsPushed(request.remote)
            }
            PushResultSummary.UpToDate -> {
                pushMessages.upToDate(request.remote)
            }
            null -> {
                null
            }
        }
        if (errorText != null) {
            val message = listOfNotNull(infoText, errorText).joinToString("; ")
            errorToKeep = message
            state.value = state.value.copy(
                pushInProgress = false,
                errorMessage = message,
                infoMessage = null
            )
        } else {
            state.value = state.value.copy(
                pushInProgress = false,
                errorMessage = null,
                infoMessage = infoText
            )
        }
        refresh()
    }

    private fun finishCancelledPush() {
        state.value = state.value.copy(
            pushInProgress = false,
            errorMessage = null,
            infoMessage = pushMessages.cancelled()
        )
        refresh()
    }

    /** Pulls the target the toolbar decision selected as a cancellable background task. */
    fun pull(target: GitViewPullTarget) {
        if (state.value.pullInProgress || state.value.pushInProgress ||
            state.value.squashInProgress || state.value.squashUndoInProgress
        ) {
            LOG.info("User tried to pull in the Visual Git while another push, pull or squash runs")
            return
        }
        LOG.info("User pulled in the Visual Git: remote=${target.remote}, tracked=${target.tracked}")
        state.value = state.value.copy(pullInProgress = true)
        coroutineScope.launch {
            try {
                var outcome: GitViewResult<GitPullOutcome>? = null
                runInBackground(pullMessages.progressTitle(target.remote, target.remoteBranch)) {
                    outcome = dataSource.pull(remote = target.remote, branch = target.remoteBranch)
                }
                val result = outcome ?: GitViewResult.Failure(message = pullMessages.failed())
                refreshGit4IdeaAfter(action = "a pull")
                runOnEdt { finishPull(target = target, result = result) }
            } catch (exception: CancellationException) {
                LOG.info("User cancelled pulling in the Visual Git")
                runOnEdt { finishCancelledPull() }
                throw exception
            }
        }
    }

    private fun finishPull(target: GitViewPullTarget, result: GitViewResult<GitPullOutcome>) {
        onWorkingTreeChanged()
        if (result is GitViewResult.Failure) {
            LOG.warn("Pulling in the Visual Git failed")
            val message = result.message.ifBlank { pullMessages.failed() }
            errorToKeep = message
            state.value = state.value.copy(
                pullInProgress = false,
                errorMessage = message,
                infoMessage = null
            )
            refresh()
            return
        }
        val outcome = (result as GitViewResult.Success).value
        val info = if (outcome.upToDate) {
            pullMessages.upToDate(target.remote, target.remoteBranch)
        } else {
            pullMessages.pulled(target.remote, target.remoteBranch)
        }
        val infoWithHint = if (target.tracked) {
            info
        } else {
            "$info ${pullMessages.untrackedHint("${target.remote}/${target.remoteBranch}")}"
        }
        state.value = state.value.copy(
            pullInProgress = false,
            errorMessage = null,
            infoMessage = infoWithHint
        )
        refresh()
    }

    private fun finishCancelledPull() {
        onWorkingTreeChanged()
        state.value = state.value.copy(
            pullInProgress = false,
            errorMessage = null,
            infoMessage = pullMessages.cancelled()
        )
        refresh()
    }

    /** Lets Git4Idea notice refs changed by the CLI pull or push (upstream, remote-tracking refs) off the EDT. */
    private suspend fun refreshGit4IdeaAfter(action: String) {
        try {
            onRemoteRefsFetched()
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            LOG.warn("Visual Git could not refresh Git4Idea after $action", exception)
        }
    }

    fun pruneMissingWorktrees() {
        val current = state.value
        if (current.pruneInProgress || current.worktreeDetachInProgress) return
        val prunable = current.worktrees.count { entry -> entry.isPrunable }
        LOG.info("User pruned missing worktrees: count=$prunable")
        state.value = current.copy(pruneInProgress = true)
        coroutineScope.launch {
            val result = dataSource.pruneWorktrees()
            runOnEdt {
                state.value = state.value.copy(pruneInProgress = false)
                when (result) {
                    is GitViewResult.Success -> {
                        refresh()
                    }
                    is GitViewResult.Failure -> {
                        LOG.warn("Pruning missing worktrees failed in the Visual Git")
                        state.value = state.value.copy(errorMessage = result.message)
                    }
                }
            }
        }
    }

    /**
     * Deletes a local branch, and its remote branch when the request has one, as a cancellable background task. The
     * remote branch is only deleted when the local delete succeeded. Cancelling skips the steps that have not started.
     */
    fun deleteBranch(request: BranchDeletionRequest) {
        if (state.value.branchDeletionInProgress) {
            LOG.info("User tried to delete a branch in the Visual Git while another deletion runs")
            return
        }
        if (state.value.worktreeDetachInProgress) {
            LOG.info("User tried to delete a branch in the Visual Git while a work tree detach runs")
            return
        }
        if (state.value.branchRenameInProgress) {
            LOG.info("User tried to delete a branch in the Visual Git while a rename runs")
            return
        }
        if (state.value.squashInProgress || state.value.squashUndoInProgress) {
            LOG.info("User tried to delete a branch in the Visual Git while a squash runs")
            return
        }
        LOG.info(
            "User deleted a local branch in the Visual Git: force=${request.force}, deleteRemote=${request.remoteBranch != null}, pruneFirst=${request.pruneWorktreesFirst}"
        )
        state.value = state.value.copy(branchDeletionInProgress = true)
        coroutineScope.launch {
            var localDeleted = false
            try {
                runInBackground(branchDeletionMessages.progressTitle(request.branchName)) {
                    if (request.pruneWorktreesFirst) {
                        val pruned = dataSource.pruneWorktrees()
                        if (pruned is GitViewResult.Failure) {
                            runOnEdt { finishBranchDeletion(request = request, local = pruned, remote = null) }
                            return@runInBackground
                        }
                    }
                    currentCoroutineContext().ensureActive()
                    val local = dataSource.deleteLocalBranch(name = request.branchName, force = request.force)
                    localDeleted = local is GitViewResult.Success
                    val target = request.remoteBranch?.takeIf { localDeleted }
                    if (target != null) {
                        currentCoroutineContext().ensureActive()
                    }
                    val remote = target?.let { remoteTarget ->
                        dataSource.deleteRemoteBranch(remote = remoteTarget.remote, branch = remoteTarget.branch)
                    }
                    runOnEdt { finishBranchDeletion(request = request, local = local, remote = remote) }
                }
            } catch (exception: CancellationException) {
                LOG.info("User cancelled deleting a branch in the Visual Git: localDeleted=$localDeleted")
                runOnEdt { finishCancelledBranchDeletion(request = request, localDeleted = localDeleted) }
                throw exception
            }
        }
    }

    private fun finishBranchDeletion(request: BranchDeletionRequest, local: GitViewResult<Unit>, remote: GitViewResult<Unit>?) {
        if (local is GitViewResult.Failure) {
            LOG.warn("Deleting a local branch failed in the Visual Git: force=${request.force}")
            errorToKeep = local.message
            state.value = state.value.copy(branchDeletionInProgress = false, errorMessage = local.message, infoMessage = null)
            refresh()
            return
        }
        val deleted = branchDeletionMessages.deleted(request.branchName)
        if (remote is GitViewResult.Failure) {
            LOG.warn("Deleting the remote branch failed in the Visual Git")
            errorToKeep = remote.message
            state.value = state.value.copy(branchDeletionInProgress = false, infoMessage = deleted, errorMessage = remote.message)
            refresh()
            return
        }
        val remoteBranch = request.remoteBranch
        val info = if (remote != null && remoteBranch != null) {
            branchDeletionMessages.deletedWithRemote(request.branchName, remoteBranch.label)
        } else {
            deleted
        }
        state.value = state.value.copy(branchDeletionInProgress = false, infoMessage = info, errorMessage = null)
        refresh()
    }

    private fun finishCancelledBranchDeletion(request: BranchDeletionRequest, localDeleted: Boolean) {
        val info = when {
            localDeleted && request.remoteBranch != null -> branchDeletionMessages.deletedRemoteCancelled(request.branchName)
            localDeleted -> branchDeletionMessages.deleted(request.branchName)
            else -> branchDeletionMessages.cancelled()
        }
        state.value = state.value.copy(branchDeletionInProgress = false, errorMessage = null, infoMessage = info)
        refresh()
    }

    /**
     * Deletes [target] on its remote as a cancellable background task; the local branches are untouched.
     */
    fun deleteRemoteBranch(target: RemoteBranchTarget) {
        if (state.value.remoteBranchDeletionInProgress) {
            LOG.info("User tried to delete a remote branch in the Visual Git while another deletion runs")
            return
        }
        if (state.value.branchRenameInProgress) {
            LOG.info("User tried to delete a remote branch in the Visual Git while a rename runs")
            return
        }
        LOG.info("User requested remote branch deletion in the Visual Git: remote=${target.remote}")
        state.value = state.value.copy(remoteBranchDeletionInProgress = true)
        coroutineScope.launch {
            try {
                runInBackground(remoteBranchDeletionMessages.progressTitle(target.label)) {
                    val result = dataSource.deleteRemoteBranch(remote = target.remote, branch = target.branch)
                    runOnEdt { finishRemoteBranchDeletion(target = target, result = result) }
                }
            } catch (exception: CancellationException) {
                LOG.info("User cancelled deleting a remote branch in the Visual Git")
                runOnEdt {
                    state.value = state.value.copy(
                        remoteBranchDeletionInProgress = false,
                        errorMessage = null,
                        infoMessage = remoteBranchDeletionMessages.cancelled()
                    )
                    refresh()
                }
                throw exception
            }
        }
    }

    private fun finishRemoteBranchDeletion(target: RemoteBranchTarget, result: GitViewResult<Unit>) {
        if (result is GitViewResult.Failure) {
            LOG.warn("Deleting a remote branch failed in the Visual Git")
            errorToKeep = result.message
            state.value = state.value.copy(
                remoteBranchDeletionInProgress = false,
                errorMessage = result.message,
                infoMessage = null
            )
            refresh()
            return
        }
        errorToKeep = null
        state.value = state.value.copy(
            remoteBranchDeletionInProgress = false,
            infoMessage = remoteBranchDeletionMessages.deleted(target.label),
            errorMessage = null
        )
        refresh()
    }

    /**
     * Creates a local branch, optionally checking it out, as a cancellable background task. A successful checkout
     * refreshes the IDE working tree before the view reloads.
     */
    fun createBranch(request: BranchCreationRequest) {
        if (state.value.branchCreationInProgress) {
            LOG.info("User tried to create a branch in the Visual Git while another creation runs")
            return
        }
        if (state.value.branchRenameInProgress) {
            LOG.info("User tried to create a branch in the Visual Git while a rename runs")
            return
        }
        LOG.info(
            "User created a branch in the Visual Git: checkout=${request.checkout}, startPointIsHead=${request.startPoint == "HEAD"}"
        )
        state.value = state.value.copy(branchCreationInProgress = true)
        coroutineScope.launch {
            try {
                runInBackground(branchCreationMessages.progressTitle(request.name)) {
                    val result = dataSource.createBranch(name = request.name, startPoint = request.startPoint, checkout = request.checkout)
                    runOnEdt { finishBranchCreation(request = request, result = result) }
                }
            } catch (exception: CancellationException) {
                LOG.info("User cancelled creating a branch in the Visual Git")
                runOnEdt {
                    state.value = state.value.copy(
                        branchCreationInProgress = false,
                        errorMessage = null,
                        infoMessage = branchCreationMessages.cancelled()
                    )
                    refresh()
                }
                throw exception
            }
        }
    }

    private fun finishBranchCreation(request: BranchCreationRequest, result: GitViewResult<Unit>) {
        if (result is GitViewResult.Failure) {
            LOG.warn("Creating a branch failed in the Visual Git: checkout=${request.checkout}")
            errorToKeep = result.message
            state.value = state.value.copy(branchCreationInProgress = false, errorMessage = result.message, infoMessage = null)
            refresh()
            return
        }
        val info = if (request.checkout) {
            branchCreationMessages.createdCheckedOut(request.name)
        } else {
            branchCreationMessages.created(request.name)
        }
        state.value = state.value.copy(branchCreationInProgress = false, infoMessage = info, errorMessage = null)
        if (request.checkout) {
            onWorkingTreeChanged()
        }
        refresh()
    }

    /**
     * Sets the upstream of a local branch as a cancellable background task. Only local git config changes; the
     * branch, remote refs and working tree are left alone.
     */
    fun setUpstream(target: BranchTrackTarget) {
        if (state.value.upstreamSetInProgress) {
            LOG.info("User tried to set a branch upstream in the Visual Git while another change runs")
            return
        }
        if (state.value.branchRenameInProgress) {
            LOG.info("User tried to set a branch upstream in the Visual Git while a rename runs")
            return
        }
        if (state.value.branchDeletionInProgress) {
            LOG.info("User tried to set a branch upstream in the Visual Git while a deletion runs")
            return
        }
        if (state.value.pullInProgress || state.value.pushInProgress) {
            LOG.info("User tried to set a branch upstream in the Visual Git while a pull or push runs")
            return
        }
        LOG.info("User set the upstream of a branch in the Visual Git: remote=${target.remote}")
        state.value = state.value.copy(upstreamSetInProgress = true)
        coroutineScope.launch {
            try {
                runInBackground(upstreamMessages.progressTitle(target.displayName)) {
                    val result = dataSource.setUpstream(
                        localBranch = target.localBranch,
                        remote = target.remote,
                        remoteBranch = target.remoteBranch
                    )
                    refreshGit4IdeaAfter(action = "setting an upstream")
                    runOnEdt { finishSetUpstream(target = target, result = result) }
                }
            } catch (exception: CancellationException) {
                LOG.info("User cancelled setting a branch upstream in the Visual Git")
                runOnEdt {
                    state.value = state.value.copy(
                        upstreamSetInProgress = false,
                        errorMessage = null,
                        infoMessage = upstreamMessages.cancelled()
                    )
                    refresh()
                }
                throw exception
            }
        }
    }

    private fun finishSetUpstream(target: BranchTrackTarget, result: GitViewResult<Unit>) {
        if (result is GitViewResult.Failure) {
            LOG.warn("Setting an upstream failed in the Visual Git")
            errorToKeep = result.message
            state.value = state.value.copy(
                upstreamSetInProgress = false,
                errorMessage = result.message,
                infoMessage = null
            )
            refresh()
            return
        }
        errorToKeep = null
        state.value = state.value.copy(
            upstreamSetInProgress = false,
            infoMessage = upstreamMessages.tracked(target.localBranch, target.displayName),
            errorMessage = null
        )
        refresh()
    }

    /**
     * Renames a local branch, and optionally its tracked remote branch, as one cancellable background task. The remote
     * steps run only after the local rename succeeded. Partial failures are kept and named; nothing is rolled back.
     */
    fun renameBranch(request: BranchRenameRequest) {
        val current = state.value
        if (current.branchRenameInProgress) {
            LOG.info("User tried to rename a branch in the Visual Git while another rename runs")
            return
        }
        if (current.squashInProgress || current.squashUndoInProgress) {
            LOG.info("User tried to rename a branch in the Visual Git while a squash runs")
            return
        }
        val ref = current.refs.firstOrNull { candidate ->
            candidate.kind == GitRefKind.LOCAL && candidate.shortName == request.oldName
        }
        if (ref == null) {
            LOG.info("User tried to rename a branch that is no longer listed in the Visual Git")
            return
        }
        if (!localBranchRenameEnabled(ref = ref, state = current)) {
            LOG.info("User tried to rename an unavailable local branch in the Visual Git")
            return
        }
        LOG.info(
            "User renamed a local branch in the Visual Git: remote=${request.remoteRename != null}, wasHead=${request.wasHead}"
        )
        state.value = current.copy(branchRenameInProgress = true)
        coroutineScope.launch {
            var localRenamed = false
            try {
                runInBackground(branchRenameMessages.progressTitle(request.oldName)) {
                    val local = dataSource.renameBranch(oldName = request.oldName, newName = request.newName)
                    localRenamed = local is GitViewResult.Success
                    val remoteTarget = request.remoteRename?.takeIf { localRenamed }
                    if (remoteTarget != null) {
                        currentCoroutineContext().ensureActive()
                    }
                    val remote = remoteTarget?.let { target ->
                        dataSource.renameRemoteBranch(
                            remote = target.remote,
                            oldBranch = target.oldBranch,
                            newBranch = target.newBranch,
                            localBranch = request.newName
                        )
                    }
                    runOnEdt { finishBranchRename(request = request, local = local, remote = remote) }
                }
            } catch (exception: CancellationException) {
                LOG.info("User cancelled renaming a branch in the Visual Git: localRenamed=$localRenamed")
                runOnEdt { finishCancelledBranchRename(request = request, localRenamed = localRenamed) }
                throw exception
            }
        }
    }

    private fun finishBranchRename(request: BranchRenameRequest, local: GitViewResult<Unit>, remote: GitViewResult<RemoteRenameOutcome>?) {
        if (local is GitViewResult.Failure) {
            LOG.warn("Renaming a local branch failed in the Visual Git")
            errorToKeep = local.message
            state.value = state.value.copy(
                branchRenameInProgress = false,
                errorMessage = local.message,
                infoMessage = null
            )
            refresh()
            return
        }
        val renamed = branchRenameMessages.renamed(request.oldName, request.newName)
        val remoteRename = request.remoteRename
        var reloadPullRequests = false
        if (remote == null || remoteRename == null) {
            errorToKeep = null
            state.value = state.value.copy(
                branchRenameInProgress = false,
                infoMessage = renamed,
                errorMessage = null
            )
        } else {
            when (remote) {
                is GitViewResult.Failure -> {
                    LOG.warn("Renaming the remote branch failed in the Visual Git")
                    val errorText = branchRenameMessages.remoteNotCopied(
                        request.newName,
                        remoteRename.oldLabel,
                        remote.message
                    )
                    errorToKeep = errorText
                    state.value = state.value.copy(
                        branchRenameInProgress = false,
                        infoMessage = renamed,
                        errorMessage = errorText
                    )
                }
                is GitViewResult.Success -> {
                    when (val outcome = remote.value) {
                        is RemoteRenameOutcome.NotCopied -> {
                            LOG.warn("Copying the renamed remote branch failed in the Visual Git")
                            val errorText = branchRenameMessages.remoteNotCopied(
                                request.newName,
                                remoteRename.oldLabel,
                                outcome.reason
                            )
                            errorToKeep = errorText
                            state.value = state.value.copy(
                                branchRenameInProgress = false,
                                infoMessage = renamed,
                                errorMessage = errorText
                            )
                        }
                        is RemoteRenameOutcome.OldKept -> {
                            LOG.warn("Deleting the old remote branch after a rename failed in the Visual Git")
                            val errorText = branchRenameMessages.remoteOldKept(
                                request.newName,
                                remoteRename.newLabel,
                                remoteRename.oldLabel,
                                outcome.reason
                            )
                            errorToKeep = errorText
                            reloadPullRequests = true
                            state.value = state.value.copy(
                                branchRenameInProgress = false,
                                infoMessage = renamed,
                                errorMessage = errorText
                            )
                        }
                        is RemoteRenameOutcome.UpstreamNotSet -> {
                            LOG.warn("Setting the upstream after a remote branch rename failed in the Visual Git")
                            val errorText = branchRenameMessages.remoteUpstreamNotSet(
                                request.newName,
                                remoteRename.newLabel,
                                outcome.reason
                            )
                            errorToKeep = errorText
                            reloadPullRequests = true
                            state.value = state.value.copy(
                                branchRenameInProgress = false,
                                infoMessage = branchRenameMessages.renamedWithRemote(
                                    request.oldName,
                                    request.newName,
                                    remoteRename.newLabel
                                ),
                                errorMessage = errorText
                            )
                        }
                        RemoteRenameOutcome.Renamed -> {
                            errorToKeep = null
                            reloadPullRequests = true
                            state.value = state.value.copy(
                                branchRenameInProgress = false,
                                infoMessage = branchRenameMessages.renamedWithRemote(
                                    request.oldName,
                                    request.newName,
                                    remoteRename.newLabel
                                ),
                                errorMessage = null
                            )
                        }
                    }
                }
            }
        }
        if (request.wasHead) {
            onWorkingTreeChanged()
        }
        if (reloadPullRequests) {
            reloadPullRequestsAfterRemoteRename()
        }
        refresh()
    }

    private fun finishCancelledBranchRename(request: BranchRenameRequest, localRenamed: Boolean) {
        val info = when {
            localRenamed && request.remoteRename != null -> {
                branchRenameMessages.renamedRemoteCancelled(request.oldName, request.newName)
            }
            localRenamed -> {
                branchRenameMessages.renamed(request.oldName, request.newName)
            }
            else -> {
                branchRenameMessages.cancelled()
            }
        }
        errorToKeep = null
        state.value = state.value.copy(branchRenameInProgress = false, errorMessage = null, infoMessage = info)
        refresh()
    }

    /** Reloads the Pull Requests section with fresh data when a remote rename changed its source branch names. */
    private fun reloadPullRequestsAfterRemoteRename() {
        if (state.value.pullRequests is SidebarPullRequestsState.Loaded) {
            loadPullRequests(refresh = PullRequestCacheRefresh.Force)
        }
    }

    /** Reads the messages and containing refs of [plan] for the Squash dialog. */
    suspend fun prepareSquash(plan: SquashPlan): SquashPreparation {
        val messages = coroutineScope {
            val loadedMessages = async {
                dataSource.loadCommitMessages(hashes = plan.commits.map { commit -> commit.hash })
            }
            val containingRefs = async {
                dataSource.loadRefsContaining(commitHash = plan.oldest.hash)
            }
            loadedMessages.await() to containingRefs.await()
        }
        val (loadedMessages, containingRefs) = messages
        if (loadedMessages is GitViewResult.Failure) {
            LOG.debug("Visual Git squash preparation could not read the commit messages")
            return SquashPreparation.Failed(message = loadedMessages.message)
        }
        if (containingRefs is GitViewResult.Failure) {
            LOG.debug("Visual Git squash preparation could not read the refs")
            return SquashPreparation.Failed(message = containingRefs.message)
        }
        val messageByHash = (loadedMessages as GitViewResult.Success).value
        val refs = (containingRefs as GitViewResult.Success).value
        val combined = combinedSquashMessage(
            messagesOldestFirst = plan.commits.reversed().map { commit ->
                messageByHash[commit.hash] ?: commit.subject
            }
        )
        val impact = squashRefImpact(
            containingRefs = refs.map { ref ->
                SquashContainingRef(
                    fullName = ref.fullName,
                    targetHash = ref.targetHash,
                    annotatedTag = ref.annotatedTag
                )
            },
            state = state.value,
            plan = plan,
            isBranchProtected = isBranchProtected
        )
        LOG.debug(
            "Visual Git squash prepared: blocking=${impact.blockingRefs.size}, tags=${impact.movableTags.size}, " +
                "remote=${impact.upstream != null}"
        )
        return SquashPreparation.Loaded(message = combined, impact = impact)
    }

    /**
     * Squashes the selected commits with the dialog's [request]. The local rewrite is compare-and-swapped; a requested
     * force push first verifies that the remote has nothing the local branch lacks, then uses the fetched hash as an
     * explicit lease. Cancellation leaves any completed local rewrite in place and offers Undo.
     */
    fun squashCommits(request: SquashRequest) {
        val current = state.value
        val availability = squashAvailability(state = current)
        val plan = (availability as? SquashAvailability.Ready)?.plan
        if (plan == null || plan.tipHash != request.plan.tipHash ||
            plan.commits.map { commit -> commit.hash } != request.plan.commits.map { commit -> commit.hash }
        ) {
            LOG.info("User tried to squash in the Visual Git after the selection changed")
            state.value = current.copy(infoMessage = squashMessages.selectionChanged())
            return
        }
        val forcePush = request.forcePush
        if (forcePush != null && (
                MainBranchChooser.isMainBranchName(branchName = forcePush.branch) ||
                    isBranchProtected(forcePush.branch)
            )
        ) {
            LOG.info("User tried to squash and force push a main or protected branch in the Visual Git")
            state.value = current.copy(infoMessage = squashMessages.selectionChanged())
            return
        }
        LOG.info(
            "User squashed commits in the Visual Git: count=${request.plan.commits.size}, " +
                "descendants=${request.plan.descendants.size}, forcePush=${forcePush != null}, " +
                "tags=${request.moveTags.size}"
        )
        state.value = current.copy(squashInProgress = true, squashUndo = null)
        coroutineScope.launch {
            var outcome = SquashRunOutcome()
            try {
                runInBackground(
                    squashMessages.progressTitle(request.plan.commits.size, request.plan.branch)
                ) {
                    var remoteTip: String? = null
                    if (forcePush != null) {
                        when (val tip = dataSource.fetchRemoteBranchTip(remote = forcePush.remote, branch = forcePush.branch)) {
                            is GitViewResult.Success -> {
                                if (tip.value == null) {
                                    outcome = outcome.copy(remoteGone = forcePush.label)
                                } else {
                                    remoteTip = tip.value
                                }
                            }
                            is GitViewResult.Failure -> {
                                outcome = outcome.copy(failure = tip.message)
                                return@runInBackground
                            }
                        }
                        if (remoteTip != null) {
                            when (val mergeBase = dataSource.loadMergeBase(first = remoteTip, second = request.plan.tipHash)) {
                                is GitViewResult.Success -> {
                                    if (mergeBase.value != remoteTip) {
                                        outcome = outcome.copy(remoteChanged = forcePush.label)
                                        return@runInBackground
                                    }
                                }
                                is GitViewResult.Failure -> {
                                    outcome = outcome.copy(failure = mergeBase.message)
                                    return@runInBackground
                                }
                            }
                        }
                    }
                    val squashResult = dataSource.squashCommits(
                        branch = request.plan.branch,
                        expectedTipHash = request.plan.tipHash,
                        newestHash = request.plan.newest.hash,
                        oldestHash = request.plan.oldest.hash,
                        baseHash = request.plan.baseHash,
                        message = request.message
                    )
                    if (squashResult is GitViewResult.Failure) {
                        outcome = outcome.copy(failure = squashResult.message)
                        return@runInBackground
                    }
                    val rewritten = (squashResult as GitViewResult.Success).value
                    outcome = outcome.copy(squash = rewritten)
                    if (request.moveTags.isNotEmpty()) {
                        val moved = mutableListOf<SquashMovedRef>()
                        val failures = mutableListOf<String>()
                        val refs = dataSource.loadRefsContaining(commitHash = request.plan.oldest.hash)
                        if (refs is GitViewResult.Failure) {
                            failures += request.moveTags
                        } else {
                            val containing = (refs as GitViewResult.Success).value
                            val updates = request.moveTags.mapNotNull { tag ->
                                val ref = containing.firstOrNull { candidate ->
                                    candidate.fullName == "refs/tags/$tag" && !candidate.annotatedTag
                                }
                                val newHash = ref?.let { rewritten.rewritten[it.targetHash] }
                                if (ref == null || newHash == null || newHash == ref.targetHash) {
                                    null
                                } else {
                                    GitRefUpdate(
                                        fullName = ref.fullName,
                                        newHash = newHash,
                                        expectedOldHash = ref.targetHash
                                    )
                                }
                            }
                            if (updates.isEmpty() && failures.isEmpty()) {
                                LOG.debug("Visual Git squash found no tag target to move")
                            }
                            if (updates.isNotEmpty()) {
                                when (val updated = dataSource.updateRefs(updates = updates, reason = "diffy: squash")) {
                                    is GitViewResult.Success -> {
                                        val byName = updates.associateBy { update -> update.fullName }
                                        for (result in updated.value) {
                                            val update = byName[result.fullName] ?: continue
                                            if (result.updated) {
                                                moved += SquashMovedRef(
                                                    fullName = update.fullName,
                                                    oldHash = update.expectedOldHash,
                                                    newHash = update.newHash
                                                )
                                            } else {
                                                failures += result.fullName.removePrefix("refs/tags/")
                                            }
                                        }
                                    }
                                    is GitViewResult.Failure -> {
                                        failures += updates.map { update -> update.fullName.removePrefix("refs/tags/") }
                                    }
                                }
                            }
                        }
                        outcome = outcome.copy(movedTags = moved, tagFailures = failures)
                    }
                    val target = forcePush
                    val lease = remoteTip
                    if (target != null && lease != null) {
                        currentCoroutineContext().ensureActive()
                        when (
                            val pushed = dataSource.forcePushWithLease(
                                remote = target.remote,
                                localBranch = request.plan.branch,
                                remoteBranch = target.branch,
                                expectedRemoteHash = lease,
                                isProtected = isBranchProtected(target.branch)
                            )
                        ) {
                            is GitViewResult.Success -> {
                                if (pushed.value.accepted) {
                                    outcome = outcome.copy(
                                        pushedTo = target,
                                        pushedHash = rewritten.newTipHash,
                                        previousRemoteHash = lease
                                    )
                                } else {
                                    outcome = outcome.copy(
                                        pushRejectedReason = pushed.value.summary.ifBlank { "rejected" }
                                    )
                                }
                            }
                            is GitViewResult.Failure -> {
                                outcome = outcome.copy(pushFailed = true)
                            }
                        }
                    }
                }
                refreshGit4IdeaAfter(action = "a squash")
                runOnEdt { finishSquash(request = request, outcome = outcome) }
            } catch (exception: CancellationException) {
                LOG.info("User cancelled squashing in the Visual Git")
                val cancelled = outcome
                runOnEdt { finishCancelledSquash(request = request, outcome = cancelled) }
                throw exception
            }
        }
    }

    private fun finishSquash(request: SquashRequest, outcome: SquashRunOutcome) {
        val squash = outcome.squash
        if (squash == null) {
            val message = when {
                outcome.remoteChanged != null -> squashMessages.remoteChanged(outcome.remoteChanged)
                outcome.failure != null -> squashMessages.failed(outcome.failure)
                else -> squashMessages.failed("")
            }
            LOG.warn("Squashing in the Visual Git failed")
            errorToKeep = message
            state.value = state.value.copy(
                squashInProgress = false,
                errorMessage = message,
                infoMessage = null
            )
            refresh()
            return
        }
        val count = request.plan.commits.size
        val shortHash = squash.squashCommitHash.take(GitLogCommit.SHORT_HASH_LENGTH)
        val previousShortHash = request.plan.tipHash.take(GitLogCommit.SHORT_HASH_LENGTH)
        val remoteLabel = outcome.pushedTo?.label ?: request.forcePush?.label
        var info = when {
            outcome.remoteGone != null -> {
                squashMessages.remoteGone(count, shortHash, outcome.remoteGone)
            }
            outcome.pushedTo != null && remoteLabel != null -> {
                squashMessages.squashedAndPushed(count, shortHash, remoteLabel)
            }
            else -> {
                squashMessages.squashed(count, shortHash)
            }
        }
        if (outcome.movedTags.isNotEmpty()) {
            info = "$info; ${squashMessages.tagsMoved(outcome.movedTags.size)}"
        }
        var error: String? = when {
            outcome.pushRejectedReason != null && remoteLabel != null -> {
                squashMessages.pushRejected(count, shortHash, remoteLabel, outcome.pushRejectedReason, previousShortHash)
            }
            outcome.pushFailed && remoteLabel != null -> {
                squashMessages.pushFailed(count, shortHash, remoteLabel, previousShortHash)
            }
            else -> {
                null
            }
        }
        if (outcome.tagFailures.isNotEmpty()) {
            val tagMessage = squashMessages.tagsFailed(outcome.tagFailures.joinToString(", "))
            error = listOfNotNull(error, tagMessage).joinToString("; ")
        }
        if (error != null) {
            LOG.warn("Squashing in the Visual Git finished with an error")
            errorToKeep = error
        }
        state.value = state.value.copy(
            squashInProgress = false,
            highlightedCommitHash = squash.squashCommitHash,
            commitSelectionAnchorHash = squash.squashCommitHash
        )
        clearCommitDetail()
        state.value = state.value.copy(
            infoMessage = info.takeIf { error == null },
            errorMessage = error
        )
        val bannerText = error ?: info
        state.value = state.value.copy(
            squashUndo = SquashUndo(
                branch = request.plan.branch,
                previousTipHash = squash.previousTipHash,
                newTipHash = squash.newTipHash,
                movedTags = outcome.movedTags,
                pushedTo = outcome.pushedTo,
                pushedHash = outcome.pushedHash,
                previousRemoteHash = outcome.previousRemoteHash,
                bannerText = bannerText
            )
        )
        refresh()
    }

    private fun finishCancelledSquash(request: SquashRequest, outcome: SquashRunOutcome) {
        val squash = outcome.squash
        if (squash == null) {
            state.value = state.value.copy(
                squashInProgress = false,
                infoMessage = squashMessages.cancelled(),
                errorMessage = null
            )
            refresh()
            return
        }
        val count = request.plan.commits.size
        val shortHash = squash.squashCommitHash.take(GitLogCommit.SHORT_HASH_LENGTH)
        val info = squashMessages.squashedPushCancelled(count, shortHash)
        state.value = state.value.copy(
            squashInProgress = false,
            highlightedCommitHash = squash.squashCommitHash,
            commitSelectionAnchorHash = squash.squashCommitHash
        )
        clearCommitDetail()
        state.value = state.value.copy(infoMessage = info, errorMessage = null)
        state.value = state.value.copy(
            squashUndo = SquashUndo(
                branch = request.plan.branch,
                previousTipHash = squash.previousTipHash,
                newTipHash = squash.newTipHash,
                movedTags = outcome.movedTags,
                pushedTo = null,
                pushedHash = null,
                previousRemoteHash = null,
                bannerText = info
            )
        )
        refresh()
    }

    /** Restores the branch tip (and moved tags) recorded by [SquashUndo], after the pane's confirmation. */
    fun undoSquash() {
        val current = state.value
        val undo = current.squashUndo
        val branchInfo = current.branchInfo
        if (undo == null || !squashUndoAvailable(state = current) || branchInfo?.head != undo.branch ||
            branchInfo.headHash != undo.newTipHash
        ) {
            LOG.info("User tried to undo a squash in the Visual Git after the branch moved")
            state.value = current.copy(squashUndo = null, infoMessage = squashMessages.undoUnavailable())
            return
        }
        LOG.info(
            "User undid a squash in the Visual Git: tags=${undo.movedTags.size}, remote=${undo.pushedTo != null}"
        )
        state.value = current.copy(squashUndoInProgress = true)
        coroutineScope.launch {
            var outcome = UndoRunOutcome()
            try {
                runInBackground(squashMessages.undoProgressTitle(undo.branch)) {
                    val branchUpdate = GitRefUpdate(
                        fullName = "refs/heads/${undo.branch}",
                        newHash = undo.previousTipHash,
                        expectedOldHash = undo.newTipHash
                    )
                    when (val updated = dataSource.updateRefs(updates = listOf(branchUpdate), reason = "diffy: undo squash")) {
                        is GitViewResult.Success -> {
                            val branchResult = updated.value.firstOrNull()
                            if (branchResult?.updated != true) {
                                outcome = outcome.copy(
                                    localFailure = branchResult?.reason?.ifBlank { "branch changed" } ?: "branch changed"
                                )
                                return@runInBackground
                            }
                        }
                        is GitViewResult.Failure -> {
                            outcome = outcome.copy(localFailure = updated.message)
                            return@runInBackground
                        }
                    }
                    if (undo.movedTags.isNotEmpty()) {
                        val tagUpdates = undo.movedTags.map { moved ->
                            GitRefUpdate(
                                fullName = moved.fullName,
                                newHash = moved.oldHash,
                                expectedOldHash = moved.newHash
                            )
                        }
                        val failedTags = when (
                            val updated = dataSource.updateRefs(updates = tagUpdates, reason = "diffy: undo squash")
                        ) {
                            is GitViewResult.Success -> {
                                updated.value.filter { result -> !result.updated }
                                    .map { result -> result.fullName.removePrefix("refs/tags/") }
                            }
                            is GitViewResult.Failure -> {
                                undo.movedTags.map { moved -> moved.fullName.removePrefix("refs/tags/") }
                            }
                        }
                        outcome = outcome.copy(tagFailures = failedTags)
                    }
                    val pushedTo = undo.pushedTo
                    val pushedHash = undo.pushedHash
                    if (pushedTo != null && pushedHash != null) {
                        currentCoroutineContext().ensureActive()
                        when (
                            val pushed = dataSource.forcePushWithLease(
                                remote = pushedTo.remote,
                                localBranch = undo.branch,
                                remoteBranch = pushedTo.branch,
                                expectedRemoteHash = pushedHash,
                                isProtected = isBranchProtected(pushedTo.branch)
                            )
                        ) {
                            is GitViewResult.Success -> {
                                if (pushed.value.accepted) {
                                    outcome = outcome.copy(pushedTo = pushedTo)
                                } else {
                                    outcome = outcome.copy(
                                        pushRejectedReason = pushed.value.summary.ifBlank { "rejected" }
                                    )
                                }
                            }
                            is GitViewResult.Failure -> {
                                outcome = outcome.copy(pushFailed = true)
                            }
                        }
                    }
                }
                refreshGit4IdeaAfter(action = "an undo squash")
                runOnEdt { finishUndoSquash(undo = undo, outcome = outcome) }
            } catch (exception: CancellationException) {
                LOG.info("User cancelled undoing a squash in the Visual Git")
                runOnEdt {
                    state.value = state.value.copy(
                        squashUndoInProgress = false,
                        infoMessage = squashMessages.undoFailed("cancelled"),
                        errorMessage = null
                    )
                    refresh()
                }
                throw exception
            }
        }
    }

    private fun finishUndoSquash(undo: SquashUndo, outcome: UndoRunOutcome) {
        state.value = state.value.copy(squashUndoInProgress = false, squashUndo = null)
        val previousShort = undo.previousTipHash.take(GitLogCommit.SHORT_HASH_LENGTH)
        var error = when {
            outcome.localFailure != null -> {
                squashMessages.undoFailed(outcome.localFailure)
            }
            outcome.pushRejectedReason != null && outcome.pushedTo == null -> {
                squashMessages.undoPushRejected(undo.pushedTo?.label ?: "", outcome.pushRejectedReason)
            }
            outcome.pushFailed -> {
                squashMessages.undoFailed("pushing to ${undo.pushedTo?.label.orEmpty()} failed")
            }
            else -> {
                null
            }
        }
        if (outcome.tagFailures.isNotEmpty()) {
            val tags = squashMessages.tagsFailed(outcome.tagFailures.joinToString(", "))
            error = listOfNotNull(error, tags).joinToString("; ")
        }
        val info = when {
            outcome.pushedTo != null -> {
                squashMessages.undoneWithRemote(undo.branch, previousShort, outcome.pushedTo.label)
            }
            else -> {
                squashMessages.undone(undo.branch, previousShort)
            }
        }
        if (error != null) {
            LOG.warn("Undoing a squash in the Visual Git finished with an error")
            errorToKeep = error
        }
        if (outcome.localFailure == null) {
            state.value = state.value.copy(
                highlightedCommitHash = undo.previousTipHash,
                commitSelectionAnchorHash = undo.previousTipHash
            )
            clearCommitDetail()
        }
        state.value = state.value.copy(
            infoMessage = info.takeIf { error == null },
            errorMessage = error
        )
        refresh()
    }

    /**
     * Creates a lightweight local tag at the captured commit and, when requested, pushes all local tags. The local tag
     * is kept even if the follow-up push fails or is cancelled.
     */
    fun createTag(request: TagCreationRequest) {
        val current = state.value
        if (!tagCreationAvailable(state = current)) {
            LOG.info(
                "Create Tag was ignored in the Visual Git: operation=${current.operationState}, " +
                    "tagCreationInProgress=${current.tagCreationInProgress}"
            )
            return
        }
        if (current.squashInProgress || current.squashUndoInProgress) {
            LOG.info("Create Tag was ignored in the Visual Git while a squash runs")
            return
        }
        if (request.pushAllTags && current.pushInProgress) {
            LOG.info("Create Tag with push was ignored because another push is running")
            state.value = current.copy(errorMessage = tagCreationMessages.pushAlreadyRunning(), infoMessage = null)
            return
        }
        if (request.pushAllTags && request.remote == null) {
            LOG.info("Create Tag with push was ignored because the repository has no remote")
            state.value = current.copy(errorMessage = tagCreationMessages.missingRemote(), infoMessage = null)
            return
        }
        LOG.info(
            "User confirmed tag creation in the Visual Git: targetKind=${request.target.kind}, " +
                "targetHash=${request.target.commitHash}, pushAllTags=${request.pushAllTags}, remote=${request.remote}"
        )
        errorToKeep = null
        state.value = current.copy(
            tagCreationInProgress = true,
            pushInProgress = current.pushInProgress || request.pushAllTags,
            errorMessage = null,
            infoMessage = null
        )
        coroutineScope.launch {
            var tagCreated = false
            try {
                runInBackground(tagCreationMessages.progressTitle(request.name)) {
                    val created = dataSource.createTag(name = request.name, commitHash = request.target.commitHash)
                    if (created is GitViewResult.Failure) {
                        runOnEdt { finishTagCreationFailed(request = request, message = created.message) }
                        return@runInBackground
                    }
                    tagCreated = true
                    if (!request.pushAllTags) {
                        runOnEdt { finishTagCreated(request = request) }
                        return@runInBackground
                    }
                    currentCoroutineContext().ensureActive()
                    val remote = requireNotNull(request.remote)
                    val pushed = dataSource.pushBranches(remote = remote, branches = emptyList(), pushAllTags = true)
                    runOnEdt { finishTagPush(request = request, result = pushed) }
                }
            } catch (exception: CancellationException) {
                LOG.info("User cancelled tag creation in the Visual Git: tagCreated=$tagCreated")
                runOnEdt { finishCancelledTagCreation(request = request, tagCreated = tagCreated) }
                throw exception
            }
        }
    }

    /**
     * Deletes a local tag, and the same tag on the remote when the request has one, as a cancellable background task.
     * The remote tag is only deleted when the local delete succeeded.
     */
    fun deleteTag(request: TagDeletionRequest) {
        if (state.value.tagDeletionInProgress) {
            LOG.info("User tried to delete a tag in the Visual Git while another deletion runs")
            return
        }
        if (state.value.squashInProgress || state.value.squashUndoInProgress) {
            LOG.info("User tried to delete a tag in the Visual Git while a squash runs")
            return
        }
        LOG.info("User deleted a tag in the Visual Git: deleteRemote=${request.remote != null}")
        errorToKeep = null
        state.value = state.value.copy(tagDeletionInProgress = true, errorMessage = null, infoMessage = null)
        coroutineScope.launch {
            var localDeleted = false
            try {
                runInBackground(tagDeletionMessages.progressTitle(request.name)) {
                    val local = dataSource.deleteLocalTag(name = request.name)
                    localDeleted = local is GitViewResult.Success
                    val remoteName = request.remote.takeIf { localDeleted }
                    if (remoteName != null) {
                        currentCoroutineContext().ensureActive()
                    }
                    val remote = remoteName?.let { target -> dataSource.deleteRemoteTag(remote = target, name = request.name) }
                    runOnEdt { finishTagDeletion(request = request, local = local, remote = remote) }
                }
            } catch (exception: CancellationException) {
                LOG.info("User cancelled deleting a tag in the Visual Git: localDeleted=$localDeleted")
                runOnEdt {
                    val info = if (localDeleted) tagDeletionMessages.deleted(request.name) else tagDeletionMessages.cancelled()
                    state.value = state.value.copy(tagDeletionInProgress = false, errorMessage = null, infoMessage = info)
                    refresh()
                }
                throw exception
            }
        }
    }

    private fun finishTagDeletion(request: TagDeletionRequest, local: GitViewResult<Unit>, remote: GitViewResult<Unit>?) {
        if (local is GitViewResult.Failure) {
            LOG.warn("Deleting a local tag failed in the Visual Git")
            errorToKeep = local.message
            state.value = state.value.copy(tagDeletionInProgress = false, errorMessage = local.message, infoMessage = null)
        } else if (remote is GitViewResult.Failure) {
            LOG.warn("Deleting the remote tag failed in the Visual Git")
            val errorText = tagDeletionMessages.remoteFailed(request.name, remote.message)
            errorToKeep = errorText
            state.value = state.value.copy(tagDeletionInProgress = false, errorMessage = errorText, infoMessage = null)
        } else {
            val remoteName = request.remote
            val info = if (remote != null && remoteName != null) {
                tagDeletionMessages.deletedWithRemote(request.name, remoteName)
            } else {
                tagDeletionMessages.deleted(request.name)
            }
            state.value = state.value.copy(tagDeletionInProgress = false, errorMessage = null, infoMessage = info)
        }
        refresh()
    }

    private fun finishTagCreationFailed(request: TagCreationRequest, message: String) {
        LOG.warn("Creating a tag failed in the Visual Git: targetKind=${request.target.kind}")
        val errorText = message.ifBlank { tagCreationMessages.creationFailed() }
        errorToKeep = errorText
        state.value = state.value.copy(
            tagCreationInProgress = false,
            pushInProgress = if (request.pushAllTags) false else state.value.pushInProgress,
            errorMessage = errorText,
            infoMessage = null
        )
        refresh()
    }

    private fun finishTagCreated(request: TagCreationRequest) {
        errorToKeep = null
        state.value = state.value.copy(
            tagCreationInProgress = false,
            pushInProgress = if (request.pushAllTags) false else state.value.pushInProgress,
            errorMessage = null,
            infoMessage = tagCreationMessages.created(request.name)
        )
        refresh()
    }

    private fun finishTagPush(request: TagCreationRequest, result: GitViewResult<GitPushOutcome>) {
        val remote = requireNotNull(request.remote)
        val failure = when (result) {
            is GitViewResult.Failure -> {
                result.message.ifBlank { tagCreationMessages.pushFailureReason() }
            }
            is GitViewResult.Success -> {
                if (result.value.tagsPushed == true) {
                    null
                } else {
                    tagCreationMessages.pushFailureReason()
                }
            }
        }
        if (failure != null) {
            LOG.warn("Pushing all tags after creating a tag failed in the Visual Git: remote=$remote")
            val errorText = tagCreationMessages.pushFailed(request.name, failure)
            errorToKeep = errorText
            state.value = state.value.copy(
                tagCreationInProgress = false,
                pushInProgress = false,
                errorMessage = errorText,
                infoMessage = null
            )
        } else {
            errorToKeep = null
            state.value = state.value.copy(
                tagCreationInProgress = false,
                pushInProgress = false,
                errorMessage = null,
                infoMessage = tagCreationMessages.createdAndPushed(request.name, remote)
            )
        }
        refresh()
    }

    private fun finishCancelledTagCreation(request: TagCreationRequest, tagCreated: Boolean) {
        errorToKeep = null
        val info = if (tagCreated) {
            tagCreationMessages.createdPushCancelled(request.name)
        } else {
            tagCreationMessages.cancelled()
        }
        state.value = state.value.copy(
            tagCreationInProgress = false,
            pushInProgress = if (request.pushAllTags) false else state.value.pushInProgress,
            errorMessage = null,
            infoMessage = info
        )
        refresh()
    }

    /**
     * Checks out an existing local branch in this view's repository after any required uncommitted-work confirmation.
     * A clean working tree checks out immediately. The confirmation callback decides dirty or unknown-status cases.
     */
    fun checkoutBranch(branchName: String) {
        runBranchCheckout(branchName = branchName) { dataSource.checkoutBranch(name = branchName) }
    }

    /**
     * Creates the local [branch] tracking `refs/remotes/<remote>/<branch>` and checks it out, after the same
     * uncommitted-work confirmation as a local checkout. A local branch that already has the name is checked out
     * through the repository pane instead.
     */
    fun checkoutRemoteBranch(remote: String, branch: String) {
        runBranchCheckout(branchName = branch) {
            dataSource.createBranch(
                name = branch,
                startPoint = "refs/remotes/$remote/$branch",
                checkout = true
            )
        }
    }

    private fun runBranchCheckout(branchName: String, checkout: suspend () -> GitViewResult<Unit>) {
        val current = state.value
        if (current.branchCheckoutInProgress) {
            LOG.info("User tried to check out a branch in the Visual Git while another checkout runs")
            return
        }
        if (current.worktreeDetachInProgress) {
            LOG.info("User tried to check out a branch in the Visual Git while a work tree detach runs")
            return
        }
        if (current.branchRenameInProgress) {
            LOG.info("User tried to check out a branch in the Visual Git while a rename runs")
            return
        }
        if (current.squashInProgress || current.squashUndoInProgress) {
            LOG.info("User tried to check out a branch in the Visual Git while a squash runs")
            return
        }
        val lastKnownStatus = current.statusEntries
        LOG.info("User requested branch checkout in the Visual Git")
        state.value = current.copy(branchCheckoutInProgress = true)
        coroutineScope.launch {
            try {
                val warningKind = checkoutWarningKind(lastKnownStatus = lastKnownStatus)
                if (warningKind != null) {
                    val confirmed = confirmCheckout(branchName, warningKind)
                    if (!confirmed) {
                        LOG.info("User cancelled branch checkout in the Visual Git: reason=$warningKind")
                        runOnEdt {
                            state.value = state.value.copy(branchCheckoutInProgress = false)
                        }
                        return@launch
                    }
                }
                runInBackground(branchCheckoutMessages.progressTitle(branchName)) {
                    val result = checkout()
                    runOnEdt { finishBranchCheckout(branchName = branchName, result = result) }
                }
            } catch (exception: CancellationException) {
                LOG.info("User cancelled checking out a branch in the Visual Git")
                runOnEdt {
                    state.value = state.value.copy(
                        branchCheckoutInProgress = false,
                        errorMessage = null,
                        infoMessage = branchCheckoutMessages.cancelled()
                    )
                    refresh()
                }
                throw exception
            }
        }
    }

    /** The confirmation required by the fresh status, or by the last known status when the fresh read failed. */
    private suspend fun checkoutWarningKind(lastKnownStatus: List<GitStatusEntry>): CheckoutWarningKind? {
        return when (val status = dataSource.loadStatus()) {
            is GitViewResult.Success -> {
                if (status.value.entries.isEmpty()) null else CheckoutWarningKind.UNCOMMITTED_CHANGES
            }
            is GitViewResult.Failure -> {
                LOG.debug("Visual Git could not read the working-tree status before checkout")
                if (lastKnownStatus.isEmpty()) {
                    CheckoutWarningKind.STATUS_UNAVAILABLE
                } else {
                    CheckoutWarningKind.UNCOMMITTED_CHANGES
                }
            }
        }
    }

    private fun finishBranchCheckout(branchName: String, result: GitViewResult<Unit>) {
        if (result is GitViewResult.Failure) {
            LOG.warn("Checking out a branch failed in the Visual Git")
            errorToKeep = result.message
            state.value = state.value.copy(
                branchCheckoutInProgress = false,
                errorMessage = result.message,
                infoMessage = null
            )
            refresh()
            return
        }
        errorToKeep = null
        state.value = state.value.copy(
            branchCheckoutInProgress = false,
            infoMessage = branchCheckoutMessages.checkedOut(branchName),
            errorMessage = null
        )
        onWorkingTreeChanged()
        refresh()
    }

    /**
     * Attaches the local branch of [request] to a new work tree and opens it in its own window, as a cancellable
     * background task. This window is moved off the branch first when the request asks for it. Every result is shown in
     * the message banner of this view.
     */
    fun attachBranchToWorktree(request: AttachWorktreeRequest) {
        if (state.value.worktreeAttachInProgress) {
            LOG.info("User tried to attach a branch to a work tree in the Visual Git while another attach runs")
            return
        }
        if (state.value.worktreeDetachInProgress) {
            LOG.info("User tried to attach a branch to a work tree in the Visual Git while a detach runs")
            return
        }
        if (state.value.branchRenameInProgress) {
            LOG.info("User tried to attach a branch to a work tree in the Visual Git while a rename runs")
            return
        }
        LOG.info(
            "User attached a branch to a work tree in the Visual Git: freeCurrent=${request.freeCurrentCheckout != null}, " +
                "detach=${request.freeCurrentCheckout == FreeCheckoutTarget.Detach}, " +
                "pruneFirst=${request.pruneFirst}, leftoverAction=${request.leftoverAction}"
        )
        state.value = state.value.copy(worktreeAttachInProgress = true)
        coroutineScope.launch {
            try {
                runInBackground(worktreeAttachMessages.progressTitle(request.branchName)) {
                    val outcome = runWorktreeAttach(request = request)
                    runOnEdt { finishWorktreeAttach(outcome = outcome) }
                }
            } catch (exception: CancellationException) {
                LOG.info("User cancelled attaching a branch to a work tree in the Visual Git")
                runOnEdt {
                    state.value = state.value.copy(
                        worktreeAttachInProgress = false,
                        errorMessage = null,
                        infoMessage = worktreeAttachMessages.cancelled()
                    )
                    refresh()
                }
                throw exception
            }
        }
    }

    private suspend fun runWorktreeAttach(request: AttachWorktreeRequest): WorktreeAttachOutcome {
        var workingTreeChanged = false

        fun failure(message: String): WorktreeAttachOutcome {
            return WorktreeAttachOutcome(infoMessage = null, errorMessage = message, workingTreeChanged = workingTreeChanged)
        }

        if (request.pruneFirst) {
            val pruned = dataSource.pruneWorktrees()
            if (pruned is GitViewResult.Failure) {
                LOG.warn("Pruning work trees failed before attaching a branch in the Visual Git")
                return failure(message = worktreeAttachMessages.failed(pruned.message))
            }
        }
        val freeTarget = request.freeCurrentCheckout
        if (freeTarget != null) {
            when (checkoutWarningKind(lastKnownStatus = emptyList())) {
                null -> {}
                CheckoutWarningKind.UNCOMMITTED_CHANGES -> {
                    LOG.info("Attaching a branch to a work tree was refused: this checkout has uncommitted work")
                    return failure(message = worktreeAttachMessages.dirty(request.branchName))
                }
                CheckoutWarningKind.STATUS_UNAVAILABLE -> {
                    LOG.info("Attaching a branch to a work tree was refused: the status could not be read")
                    return failure(message = worktreeAttachMessages.statusUnavailable())
                }
            }
            val moved = when (freeTarget) {
                is FreeCheckoutTarget.Branch -> dataSource.checkoutBranch(name = freeTarget.name)
                FreeCheckoutTarget.Detach -> dataSource.checkoutDetached()
            }
            if (moved is GitViewResult.Failure) {
                LOG.warn("Moving this window off the branch failed in the Visual Git")
                return failure(message = worktreeAttachMessages.failed(moved.message))
            }
            workingTreeChanged = true
        }

        var result = worktreeAttacher.addWorktree(request = request)
        if (result is BranchWorktreeAddResult.TrashUnavailable) {
            if (!confirmPermanentDelete(request.worktreeName)) {
                LOG.info("User declined permanent deletion of a leftover work tree folder in the Visual Git")
                return failure(message = worktreeAttachMessages.trashDeclined())
            }
            result = worktreeAttacher.addWorktree(
                request = request.copy(leftoverAction = LeftoverAction.DELETE_PERMANENTLY)
            )
        }
        return when (result) {
            is BranchWorktreeAddResult.Success -> {
                if (worktreeAttacher.openWorktreeWindow(
                        displayName = state.value.repository.displayName,
                        worktreePath = result.worktreePath
                    )
                ) {
                    WorktreeAttachOutcome(
                        infoMessage = attachedMessage(request = request),
                        errorMessage = null,
                        workingTreeChanged = workingTreeChanged
                    )
                } else {
                    LOG.warn("The work tree window could not be opened after attaching a branch in the Visual Git")
                    failure(message = worktreeAttachMessages.openWindowFailed(request.worktreeName))
                }
            }
            is BranchWorktreeAddResult.BranchCheckedOutElsewhere -> {
                failure(message = worktreeAttachMessages.branchCheckedOutElsewhere(request.branchName))
            }
            is BranchWorktreeAddResult.PathAlreadyExists -> {
                failure(message = worktreeAttachMessages.pathAlreadyExists(request.worktreeName))
            }
            is BranchWorktreeAddResult.LeftoverNotRemovable -> {
                failure(message = worktreeAttachMessages.leftoverNotRemovable(result.reason, request.worktreeName))
            }
            is BranchWorktreeAddResult.TrashUnavailable -> {
                failure(message = worktreeAttachMessages.trashDeclined())
            }
            is BranchWorktreeAddResult.Failed -> {
                LOG.warn("Adding a branch work tree failed in the Visual Git", result.cause)
                failure(message = worktreeAttachMessages.failed(GitCommandOutput.lastOutputLine(result.output).orEmpty()))
            }
        }
    }

    private fun attachedMessage(request: AttachWorktreeRequest): String {
        return when (val target = request.freeCurrentCheckout) {
            null -> {
                worktreeAttachMessages.attached(request.branchName, request.worktreeName)
            }
            is FreeCheckoutTarget.Branch -> {
                worktreeAttachMessages.attachedAfterSwitch(request.branchName, request.worktreeName, target.name)
            }
            FreeCheckoutTarget.Detach -> {
                worktreeAttachMessages.attachedAfterDetach(request.branchName, request.worktreeName)
            }
        }
    }

    private fun finishWorktreeAttach(outcome: WorktreeAttachOutcome) {
        errorToKeep = outcome.errorMessage
        state.value = state.value.copy(
            worktreeAttachInProgress = false,
            infoMessage = outcome.infoMessage,
            errorMessage = outcome.errorMessage
        )
        if (outcome.workingTreeChanged) {
            onWorkingTreeChanged()
        }
        refresh()
    }

    /** The result of one attach run: a banner text and whether this window's checkout moved. */
    private data class WorktreeAttachOutcome(val infoMessage: String?, val errorMessage: String?, val workingTreeChanged: Boolean)

    /**
     * Detaches the local branch of [request] from every linked work tree that holds it, as a cancellable background
     * task. Present work trees are stashed, unlocked when needed and removed without force; missing registrations are
     * pruned. When this window is one of those work trees, its project is closed first and the result is shown in a
     * balloon because this view no longer exists.
     */
    fun detachBranchFromWorktree(request: DetachWorktreeRequest) {
        val current = state.value
        if (current.worktreeDetachInProgress) {
            LOG.info("User tried to detach a branch from a work tree in the Visual Git while another detach runs")
            return
        }
        if (current.worktreeAttachInProgress || current.branchCheckoutInProgress || current.branchDeletionInProgress ||
            current.branchRenameInProgress
        ) {
            LOG.info("User tried to detach a branch from a work tree in the Visual Git while another branch operation runs")
            return
        }
        LOG.info(
            "User chose Detach from Work Tree in the Visual Git: worktrees=${request.worktrees.size}, " +
                "pruneOnly=${request.pruneOnly}, closesCurrentWindow=${request.closesCurrentWindow}"
        )
        state.value = current.copy(worktreeDetachInProgress = true)
        coroutineScope.launch {
            var outcomeReported = false
            try {
                if (request.closesCurrentWindow) {
                    // The project closes during this operation, so the pane's progress and scope may go away with it.
                    // The non-cancellable block still closes every window and removes every work tree.
                    val outcome = withContext(NonCancellable) {
                        runWorktreeDetach(request = request)
                    }
                    outcomeReported = true
                    finishWorktreeDetach(request = request, outcome = outcome)
                } else {
                    runInBackground(worktreeDetachMessages.progressTitle(request.branchName)) {
                        val outcome = runWorktreeDetach(request = request)
                        outcomeReported = true
                        finishWorktreeDetach(request = request, outcome = outcome)
                    }
                }
            } catch (exception: CancellationException) {
                LOG.info("User cancelled detaching a branch from a work tree in the Visual Git")
                if (!outcomeReported) {
                    finishCancelledWorktreeDetach()
                }
                throw exception
            }
        }
    }

    private suspend fun runWorktreeDetach(request: DetachWorktreeRequest): WorktreeDetachOutcome {
        val missing = request.worktrees.filter { worktree -> worktree.isMissing }
        for (worktree in missing.filter { worktree -> worktree.isGitLocked }) {
            val unlocked = worktreeAttacher.unlockWorktree(
                sourceCheckoutRoot = request.sourceCheckoutRoot,
                worktreePath = worktree.path
            )
            if (unlocked is WorktreeRemovalResult.Failed) {
                LOG.warn("Unlocking a missing work tree failed in the Visual Git")
                return detachFailure(detail = unlocked.output)
            }
        }
        if (request.pruneOnly) {
            return when (val pruned = dataSource.pruneWorktrees()) {
                is GitViewResult.Success -> {
                    WorktreeDetachOutcome(
                        infoMessage = worktreeDetachMessages.pruned(request.branchName),
                        errorMessage = null
                    )
                }
                is GitViewResult.Failure -> {
                    LOG.warn("Pruning the stale work tree registration failed in the Visual Git")
                    detachFailure(detail = pruned.message)
                }
            }
        }

        val present = request.worktrees.filter { worktree -> !worktree.isMissing }
        val ordered = if (request.closesCurrentWindow) {
            present.sortedByDescending { worktree -> sameWorktreePath(worktree.path, request.currentWorktreePath) }
        } else {
            present
        }

        // Prepare every work tree before closing any window: after this window closes, git still runs in the main checkout.
        for (worktree in ordered.filter { worktree -> worktree.isGitLocked }) {
            currentCoroutineContext().ensureActive()
            val unlocked = worktreeAttacher.unlockWorktree(
                sourceCheckoutRoot = request.sourceCheckoutRoot,
                worktreePath = worktree.path
            )
            if (unlocked is WorktreeRemovalResult.Failed) {
                LOG.warn("Unlocking a work tree before detaching it failed in the Visual Git")
                return detachFailure(detail = unlocked.output)
            }
        }
        var stashed = false
        for (worktree in ordered) {
            currentCoroutineContext().ensureActive()
            when (
                val outcome = worktreeAttacher.stashWorktreeChanges(
                    worktreePath = worktree.path,
                    message = request.stashMessage
                )
            ) {
                StashOutcome.Stashed -> {
                    stashed = true
                }
                StashOutcome.NothingToStash -> {}
                is StashOutcome.Failed -> {
                    LOG.warn("Stashing a work tree before detaching it failed in the Visual Git")
                    return detachFailure(detail = outcome.output)
                }
            }
        }

        for (worktree in ordered) {
            currentCoroutineContext().ensureActive()
            val result = worktreeAttacher.removeBranchWorktree(
                sourceCheckoutRoot = request.sourceCheckoutRoot,
                worktreePath = worktree.path,
                workTreeDirectory = request.workTreeDirectory,
                closeWindow = request.closesCurrentWindow && sameWorktreePath(
                    first = worktree.path,
                    second = request.currentWorktreePath
                )
            )
            if (result is WorktreeRemovalResult.Failed) {
                LOG.warn("Removing a work tree while detaching a branch failed in the Visual Git")
                return detachFailure(detail = result.output)
            }
        }

        val names = ordered.joinToString(separator = ", ") { worktree -> worktreeDisplayName(location = worktree) }
        val message = if (stashed) {
            worktreeDetachMessages.detachedWithStash(request.branchName, names)
        } else {
            worktreeDetachMessages.detached(request.branchName, names)
        }
        return WorktreeDetachOutcome(infoMessage = message, errorMessage = null)
    }

    private fun detachFailure(detail: String): WorktreeDetachOutcome {
        val lastLine = GitCommandOutput.lastOutputLine(combinedOutput = detail).orEmpty()
        return WorktreeDetachOutcome(
            infoMessage = null,
            errorMessage = worktreeDetachMessages.failed(lastLine)
        )
    }

    private fun finishWorktreeDetach(request: DetachWorktreeRequest, outcome: WorktreeDetachOutcome) {
        if (isProjectDisposed()) {
            notifyWorktreeDetachOutcome(outcome = outcome)
            return
        }
        runOnEdt {
            if (isProjectDisposed()) {
                notifyWorktreeDetachOutcome(outcome = outcome)
                return@runOnEdt
            }
            errorToKeep = outcome.errorMessage
            state.value = state.value.copy(
                worktreeDetachInProgress = false,
                infoMessage = outcome.infoMessage,
                errorMessage = outcome.errorMessage
            )
            refresh()
        }
    }

    private fun finishCancelledWorktreeDetach() {
        runOnEdt {
            if (isProjectDisposed()) {
                return@runOnEdt
            }
            state.value = state.value.copy(
                worktreeDetachInProgress = false,
                errorMessage = null,
                infoMessage = worktreeDetachMessages.cancelled()
            )
            refresh()
        }
    }

    private fun notifyWorktreeDetachOutcome(outcome: WorktreeDetachOutcome) {
        val message = outcome.errorMessage ?: outcome.infoMessage ?: return
        notifyWorktreeDetach(
            worktreeDetachMessages.notificationTitle(),
            message,
            outcome.errorMessage != null
        )
    }

    /** The result of one detach run: the banner or balloon text. */
    private data class WorktreeDetachOutcome(val infoMessage: String?, val errorMessage: String?)

    /**
     * Stashes only the checked files with the optional [request] message as one entry. The pathspec is re-checked
     * against the selection before git runs; if it changed, nothing is stashed and the user is asked to click again.
     * Git records the entry as `On <branch>: <message>` (or `WIP on <branch>: ...` for a blank message), so the branch
     * name is prepended by git itself; the user's text is passed through unchanged.
     */
    fun createStash(request: StashRequest) {
        val before = state.value
        if (before.stashInProgress) {
            LOG.info("User tried to stash in the Visual Git while another stash runs")
            return
        }
        if (before.squashInProgress || before.squashUndoInProgress) {
            LOG.info("User tried to stash in the Visual Git while a squash runs")
            return
        }
        if (!stashAvailable(state = before)) {
            LOG.info("Stash was requested in the Visual Git while unavailable")
            return
        }
        if (request.paths.toSet() != stashPaths(state = before).toSet()) {
            LOG.info("The checked files changed before the stash ran in the Visual Git")
            state.value = before.copy(errorMessage = stashCreationMessages.selectionChanged(), infoMessage = null)
            return
        }
        val branch = before.branchInfo?.head
        val fileCount = pendingFileSelection(state = before).stashable.size
        LOG.info(
            "User stashed selected files in the Visual Git: branch=$branch, count=${request.paths.size}, " +
                "hasMessage=${request.message.isNotBlank()}"
        )
        state.value = before.copy(stashInProgress = true)
        coroutineScope.launch {
            val result = dataSource.stash(message = request.message.trim(), paths = request.paths)
            runOnEdt { finishStashCreation(branch = branch, fileCount = fileCount, result = result) }
        }
    }

    private fun finishStashCreation(branch: String?, fileCount: Int, result: GitViewResult<Unit>) {
        when (result) {
            is GitViewResult.Success -> {
                // Git ran, so the working tree and the stash list both changed.
                onWorkingTreeChanged()
                val message = stashCreationMessages.stashed(branch, fileCount)
                errorToKeep = null
                state.value = state.value.copy(stashInProgress = false, infoMessage = message, errorMessage = null)
            }
            is GitViewResult.Failure -> {
                LOG.warn("Stashing changes failed in the Visual Git")
                errorToKeep = result.message
                state.value = state.value.copy(stashInProgress = false, errorMessage = result.message, infoMessage = null)
            }
        }
        refresh()
    }

    /**
     * Applies a stash: checks that its selector still points at the stash the user clicked, applies it, and, when asked,
     * drops it afterwards. The drop only runs when the apply succeeded.
     */
    fun applyStash(request: StashApplyRequest) {
        if (state.value.stashApplyInProgress) {
            LOG.info("User tried to apply a stash in the Visual Git while another apply runs")
            return
        }
        if (state.value.squashInProgress || state.value.squashUndoInProgress) {
            LOG.info("User tried to apply a stash in the Visual Git while a squash runs")
            return
        }
        if (state.value.rebaseBackupRollbackInProgress) {
            LOG.info("User tried to apply a stash in the Visual Git while a rebase backup rollback runs")
            return
        }
        LOG.info("User applied a stash in the Visual Git: selector=${request.selector}, deleteAfterApplying=${request.deleteAfterApplying}")
        state.value = state.value.copy(stashApplyInProgress = true)
        coroutineScope.launch {
            val outcome = runStashApply(request = request)
            runOnEdt { finishStashApply(request = request, outcome = outcome) }
        }
    }

    private suspend fun runStashApply(request: StashApplyRequest): StashApplyOutcome {
        if (!selectorStillMatches(selector = request.selector, hash = request.hash)) {
            return StashApplyOutcome.Moved
        }
        val applied = dataSource.applyStash(selector = request.selector)
        if (applied is GitViewResult.Failure) {
            return StashApplyOutcome.ApplyFailed(message = applied.message)
        }
        if (!request.deleteAfterApplying) {
            return StashApplyOutcome.Applied
        }
        if (!selectorStillMatches(selector = request.selector, hash = request.hash)) {
            LOG.debug("The stash moved between apply and drop; skipping the drop")
            return StashApplyOutcome.AppliedDropSkipped
        }
        return when (val dropped = dataSource.dropStash(selector = request.selector)) {
            is GitViewResult.Success -> StashApplyOutcome.AppliedAndDropped
            is GitViewResult.Failure -> StashApplyOutcome.AppliedDropFailed(message = dropped.message)
        }
    }

    /** True only when the selector resolves to the stash commit the user clicked. */
    private suspend fun selectorStillMatches(selector: String, hash: String): Boolean {
        val resolved = dataSource.resolveStash(selector = selector)
        return resolved is GitViewResult.Success && resolved.value == hash
    }

    private fun finishStashApply(request: StashApplyRequest, outcome: StashApplyOutcome) {
        if (outcome is StashApplyOutcome.Moved) {
            LOG.info("The stash moved before it could be applied in the Visual Git: selector=${request.selector}")
            val message = stashMessages.stashChanged()
            errorToKeep = message
            state.value = state.value.copy(stashApplyInProgress = false, errorMessage = message, infoMessage = null)
            refresh()
            return
        }
        // Git ran, so files may have changed even when the apply failed with conflicts.
        onWorkingTreeChanged()
        val applied = stashMessages.applied(request.message)
        val (info, error) = when (outcome) {
            is StashApplyOutcome.ApplyFailed -> {
                LOG.warn("Applying a stash failed in the Visual Git: deleteAfterApplying=${request.deleteAfterApplying}")
                null to outcome.message
            }
            StashApplyOutcome.Applied -> {
                applied to null
            }
            StashApplyOutcome.AppliedAndDropped -> {
                stashMessages.appliedAndDeleted(request.message) to null
            }
            StashApplyOutcome.AppliedDropSkipped -> {
                LOG.info("The stash was applied but not deleted because the stash list changed: selector=${request.selector}")
                null to stashMessages.appliedNotDeleted(request.message)
            }
            is StashApplyOutcome.AppliedDropFailed -> {
                LOG.warn("Deleting a stash after applying it failed in the Visual Git")
                applied to outcome.message
            }
            StashApplyOutcome.Moved -> {
                null to null
            }
        }
        errorToKeep = error
        state.value = state.value.copy(stashApplyInProgress = false, infoMessage = info, errorMessage = error)
        refresh()
    }

    /**
     * Deletes a stash entry: checks that its selector still points at the stash the user clicked, then drops it.
     * The working tree is untouched, so only the stash list refreshes.
     */
    fun deleteStash(request: StashDeletionRequest) {
        if (state.value.stashDeletionInProgress) {
            LOG.info("User tried to delete a stash in the Visual Git while another delete runs")
            return
        }
        LOG.info("User deleted a stash in the Visual Git: selector=${request.selector}")
        state.value = state.value.copy(stashDeletionInProgress = true)
        coroutineScope.launch {
            val outcome = runStashDeletion(request = request)
            runOnEdt { finishStashDeletion(request = request, outcome = outcome) }
        }
    }

    private suspend fun runStashDeletion(request: StashDeletionRequest): StashDeletionOutcome {
        if (!selectorStillMatches(selector = request.selector, hash = request.hash)) {
            return StashDeletionOutcome.Moved
        }
        return when (val dropped = dataSource.dropStash(selector = request.selector)) {
            is GitViewResult.Success -> StashDeletionOutcome.Deleted
            is GitViewResult.Failure -> StashDeletionOutcome.DeleteFailed(message = dropped.message)
        }
    }

    private fun finishStashDeletion(request: StashDeletionRequest, outcome: StashDeletionOutcome) {
        val (info, error) = when (outcome) {
            StashDeletionOutcome.Moved -> {
                LOG.info("The stash moved before it could be deleted in the Visual Git: selector=${request.selector}")
                null to stashDeletionMessages.stashChanged()
            }
            StashDeletionOutcome.Deleted -> {
                stashDeletionMessages.deleted(request.message) to null
            }
            is StashDeletionOutcome.DeleteFailed -> {
                LOG.warn("Deleting a stash failed in the Visual Git")
                null to outcome.message
            }
        }
        errorToKeep = error
        state.value = state.value.copy(stashDeletionInProgress = false, infoMessage = info, errorMessage = error)
        refresh()
    }

    /** Highlights the Rebase Backups row [entry]. */
    fun selectRebaseBackup(entry: RebaseBackupEntry) {
        LOG.info("User selected a rebase backup in the Visual Git: pr=${entry.pullRequestId}")
        state.value = state.value.copy(selectedRebaseBackupRef = entry.headRef)
    }

    /** Tells why "Rollback to this backup" cannot run for [entry] right now. */
    fun showRebaseBackupUnavailable(entry: RebaseBackupEntry, availability: RebaseBackupRollbackAvailability) {
        LOG.info("Rollback to a rebase backup is unavailable in the Visual Git: pr=${entry.pullRequestId}, reason=$availability")
        val message = when (availability) {
            RebaseBackupRollbackAvailability.AVAILABLE -> return
            RebaseBackupRollbackAvailability.BUSY -> rebaseBackupMessages.busy()
            RebaseBackupRollbackAvailability.OPERATION_IN_PROGRESS -> rebaseBackupMessages.operationInProgress()
            RebaseBackupRollbackAvailability.WRONG_CHECKOUT -> rebaseBackupMessages.wrongCheckout(entry.pullRequestId)
            RebaseBackupRollbackAvailability.UNCOMMITTED_CHANGES -> rebaseBackupMessages.uncommittedChanges()
        }
        state.value = state.value.copy(infoMessage = message, errorMessage = null)
    }

    /**
     * Rolls the current work tree back to [request]: saves the current commit as a new backup, runs `git reset --hard`
     * and restores the backup's uncommitted changes. The pane checks availability first, and this repeats the checks
     * before touching git.
     */
    fun rollbackToRebaseBackup(request: RebaseBackupRollbackRequest) {
        val current = state.value
        val entry = current.rebaseBackups.firstOrNull { backup -> backup.headRef == request.headRef }
        if (entry == null) {
            LOG.info("The rebase backup to roll back to is no longer listed: pr=${request.pullRequestId}")
            val message = rebaseBackupMessages.backupChanged()
            errorToKeep = message
            state.value = current.copy(errorMessage = message, infoMessage = null)
            refresh()
            return
        }
        val availability = rebaseBackupRollbackAvailability(
            state = current,
            entry = entry,
            operationState = operationState()
        )
        if (availability != RebaseBackupRollbackAvailability.AVAILABLE) {
            showRebaseBackupUnavailable(entry = entry, availability = availability)
            return
        }
        LOG.info(
            "User rolled back to a rebase backup in the Visual Git: pr=${request.pullRequestId}, " +
                "withUncommittedChanges=${request.wipRef != null}"
        )
        state.value = current.copy(rebaseBackupRollbackInProgress = true)
        coroutineScope.launch {
            val outcome = runRebaseBackupRollback(request = request)
            runOnEdt { finishRebaseBackupRollback(request = request, outcome = outcome) }
        }
    }

    private suspend fun runRebaseBackupRollback(request: RebaseBackupRollbackRequest): RebaseBackupRollbackOutcome {
        var outcome: RebaseBackupRollbackOutcome = RebaseBackupRollbackOutcome.Changed
        runInBackground(rebaseBackupMessages.progressTitle(request.label)) {
            outcome = rollBack(request = request)
        }
        return outcome
    }

    private suspend fun rollBack(request: RebaseBackupRollbackRequest): RebaseBackupRollbackOutcome {
        val status = dataSource.loadStatus()
        if (status !is GitViewResult.Success || hasUncommittedTrackedChanges(entries = status.value.entries)) {
            LOG.info("Rollback to a rebase backup refused: the work tree has uncommitted changes")
            return RebaseBackupRollbackOutcome.UncommittedChanges
        }
        if (!backupRefsStillMatch(request = request)) {
            LOG.info("Rollback to a rebase backup stopped: the backup changed")
            return RebaseBackupRollbackOutcome.Changed
        }
        val safety = when (val created = dataSource.createRebaseBackup(pullRequestId = request.pullRequestId)) {
            is GitViewResult.Success -> {
                created.value
            }
            is GitViewResult.Failure -> {
                LOG.warn("Could not save the current commit before rolling back a rebase backup")
                return RebaseBackupRollbackOutcome.SafetyBackupFailed(message = created.message)
            }
        }
        val reset = dataSource.resetHard(commitHash = request.headHash)
        if (reset is GitViewResult.Failure) {
            LOG.warn("Could not reset to a rebase backup")
            return RebaseBackupRollbackOutcome.ResetFailed(message = reset.message, safetyRef = safety.headRef)
        }
        val wipRef = request.wipRef
        val wipHash = request.wipHash
        if (wipRef == null || wipHash == null) {
            return RebaseBackupRollbackOutcome.RolledBack(safetyRef = safety.headRef)
        }
        return when (val applied = dataSource.applyStashCommit(commitHash = wipHash)) {
            is GitViewResult.Success -> {
                RebaseBackupRollbackOutcome.RolledBack(safetyRef = safety.headRef)
            }
            is GitViewResult.Failure -> {
                LOG.warn("The rollback restored the commit but not its uncommitted changes")
                RebaseBackupRollbackOutcome.RolledBackWipFailed(
                    message = applied.message,
                    safetyRef = safety.headRef,
                    wipRef = wipRef
                )
            }
        }
    }

    private suspend fun backupRefsStillMatch(request: RebaseBackupRollbackRequest): Boolean {
        val head = dataSource.resolveRebaseBackupRef(ref = request.headRef)
        if (head !is GitViewResult.Success || head.value != request.headHash) {
            return false
        }
        val wipRef = request.wipRef ?: return true
        val wip = dataSource.resolveRebaseBackupRef(ref = wipRef)
        return wip is GitViewResult.Success && wip.value == request.wipHash
    }

    private fun finishRebaseBackupRollback(request: RebaseBackupRollbackRequest, outcome: RebaseBackupRollbackOutcome) {
        val resetRan = outcome is RebaseBackupRollbackOutcome.ResetFailed ||
            outcome is RebaseBackupRollbackOutcome.RolledBackWipFailed ||
            outcome is RebaseBackupRollbackOutcome.RolledBack
        if (resetRan) {
            onWorkingTreeChanged()
        }
        val (info, error) = when (outcome) {
            RebaseBackupRollbackOutcome.Changed -> {
                val message = rebaseBackupMessages.backupChanged()
                null to message
            }
            RebaseBackupRollbackOutcome.UncommittedChanges -> {
                null to rebaseBackupMessages.uncommittedChanges()
            }
            is RebaseBackupRollbackOutcome.SafetyBackupFailed -> {
                null to rebaseBackupMessages.safetyBackupFailed(outcome.message)
            }
            is RebaseBackupRollbackOutcome.ResetFailed -> {
                null to rebaseBackupMessages.resetFailed(outcome.message, outcome.safetyRef)
            }
            is RebaseBackupRollbackOutcome.RolledBackWipFailed -> {
                null to rebaseBackupMessages.rolledBackWipFailed(
                    request.label,
                    outcome.wipRef,
                    outcome.message,
                    outcome.safetyRef
                )
            }
            is RebaseBackupRollbackOutcome.RolledBack -> {
                rebaseBackupMessages.rolledBack(request.label, outcome.safetyRef) to null
            }
        }
        errorToKeep = error
        state.value = state.value.copy(
            rebaseBackupRollbackInProgress = false,
            infoMessage = info,
            errorMessage = error,
            squashUndo = if (resetRan) null else state.value.squashUndo
        )
        refresh()
    }

    /**
     * Asks the shared prune service to remove backups of merged or declined pull requests. The returned source
     * branches of open pull requests let "Rollback to this backup" work on the branch outside the PR work tree.
     */
    private fun reconcileRebaseBackupsIfNeeded() {
        val current = state.value
        if (current.rebaseBackups.isEmpty() || !current.repository.hasBitbucketRemote ||
            current.rebaseBackupRollbackInProgress || rebaseBackupReconcileJob?.isActive == true
        ) {
            return
        }
        val backups = current.rebaseBackups
        rebaseBackupReconcileJob = coroutineScope.launch {
            val outcome = try {
                rebaseBackupReconciler.reconcile(backups = backups)
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                LOG.warn("Visual Git could not prune rebase backups", exception)
                RebaseBackupPruneOutcome.EMPTY
            }
            runOnEdt { applyRebaseBackupPrune(outcome = outcome) }
        }
    }

    private fun applyRebaseBackupPrune(outcome: RebaseBackupPruneOutcome) {
        if (outcome.openSourceBranches.isNotEmpty()) {
            state.value = state.value.copy(
                rebaseBackupSourceBranches = outcome.openSourceBranches
            )
        }
        if (outcome.deletedPullRequestIds.isNotEmpty()) {
            refresh()
        }
    }

    private fun changeStaging(entries: List<GitStatusEntry>, unstage: Boolean) {
        val before = state.value
        val changedPaths = entries.map { entry -> entry.path }.toSet()
        val optimistic = before.statusEntries.map { entry ->
            if (entry.path in changedPaths) optimisticEntry(entry = entry, unstage = unstage) else entry
        }
        state.value = before.copy(statusEntries = optimistic, stagingInProgress = true)
        val paths = entries.flatMap { entry -> listOfNotNull(entry.path, entry.originalPath.takeIf { unstage }) }.distinct()
        val isInitial = before.branchInfo?.isInitial == true
        coroutineScope.launch {
            val result = if (unstage) {
                dataSource.unstage(paths = paths, isInitialRepository = isInitial)
            } else {
                dataSource.stage(paths = paths)
            }
            runOnEdt {
                state.value = state.value.copy(stagingInProgress = false)
                if (result is GitViewResult.Failure) {
                    LOG.warn("Changing the staged files failed in the Visual Git: count=${paths.size}")
                    state.value = state.value.copy(statusEntries = before.statusEntries, errorMessage = result.message)
                }
                refresh()
            }
        }
    }

    /** Stages one hunk of [path] from the hunk panel. Nothing is written when the file changed since the hunks loaded. */
    fun stageHunk(path: String, hunk: GitDiffHunk) {
        if (loadedHunksForWrite(path = path, action = "Stage hunk") == null) {
            return
        }
        LOG.info("User clicked Stage hunk in the Visual Git: lines=${hunk.lines.size}")
        state.value = state.value.copy(stagingInProgress = true)
        coroutineScope.launch {
            val result = runHunkWrite(action = "Stage hunk") { dataSource.stageHunk(path = path, hunk = hunk) }
            runOnEdt { finishHunkWrite(action = "Stage hunk", result = result) }
        }
    }

    /** Removes one hunk of [path] from the index. Nothing is written when the file changed since the hunks loaded. */
    fun unstageHunk(path: String, hunk: GitDiffHunk) {
        loadedHunksForWrite(path = path, action = "Unstage hunk") ?: return
        val entry = state.value.statusEntries.firstOrNull { candidate -> candidate.path == path }
        LOG.info("User clicked Unstage hunk in the Visual Git: lines=${hunk.lines.size}")
        state.value = state.value.copy(stagingInProgress = true)
        coroutineScope.launch {
            val result = runHunkWrite(action = "Unstage hunk") {
                dataSource.unstageHunk(path = path, originalPath = entry?.originalPath, hunk = hunk)
            }
            runOnEdt { finishHunkWrite(action = "Unstage hunk", result = result) }
        }
    }

    /**
     * Restores the working tree lines of one hunk of [path] from the index. The diff is re-read first so a stale hunk
     * is not applied to changed lines.
     */
    fun discardHunk(path: String, hunk: GitDiffHunk) {
        if (loadedHunksForWrite(path = path, action = "Discard hunk") == null) {
            return
        }
        LOG.info("User clicked Discard hunk in the Visual Git: lines=${hunk.lines.size}")
        state.value = state.value.copy(stagingInProgress = true)
        coroutineScope.launch {
            val result = runHunkWrite(action = "Discard hunk") {
                when (val diff = dataSource.loadFileDiff(path = path, originalPath = null, staged = false)) {
                    is GitViewResult.Failure -> {
                        diff
                    }
                    is GitViewResult.Success -> {
                        if (hunk in diff.value.hunks) {
                            discardHunkInWorkingTree(path, hunk)
                        } else {
                            GitViewResult.Success(value = HunkWriteOutcome.Changed)
                        }
                    }
                }
            }
            runOnEdt {
                if (result is GitViewResult.Success && result.value == HunkWriteOutcome.Applied) {
                    onWorkingTreeChanged()
                }
                finishHunkWrite(action = "Discard hunk", result = result)
            }
        }
    }

    /** Stages the whole [path] from the hunk panel's file-level action. */
    fun stageFile(path: String) {
        val current = state.value
        val entry = current.statusEntries.firstOrNull { candidate -> candidate.path == path }
        if (entry == null || !pendingFileActionsEnabled(state = current)) {
            LOG.info("Stage file was requested in the Visual Git hunk panel while another write runs")
            return
        }
        LOG.info("User clicked Stage file in the Visual Git hunk panel")
        changeStaging(entries = listOf(entry), unstage = false)
    }

    /** Unstages the whole [path] from the hunk panel's file-level action. */
    fun unstageFile(path: String) {
        val current = state.value
        val entry = current.statusEntries.firstOrNull { candidate -> candidate.path == path }
        if (entry == null || !pendingFileActionsEnabled(state = current)) {
            LOG.info("Unstage file was requested in the Visual Git hunk panel while another write runs")
            return
        }
        LOG.info("User clicked Unstage file in the Visual Git hunk panel")
        changeStaging(entries = listOf(entry), unstage = true)
    }

    /** Returns the loaded hunks of [path] when a hunk action may start, otherwise null. */
    private fun loadedHunksForWrite(path: String, action: String): FileHunksState.Loaded? {
        val loaded = state.value.fileHunks as? FileHunksState.Loaded
        if (!hunkActionsEnabled(state = state.value) || loaded?.path != path) {
            LOG.info("$action was requested in the Visual Git while the hunks were not ready")
            return null
        }
        return loaded
    }

    /** Runs one hunk write, turning an unexpected exception into a failure so the buttons never stay disabled. */
    private suspend fun runHunkWrite(action: String, block: suspend () -> GitViewResult<HunkWriteOutcome>): GitViewResult<HunkWriteOutcome> {
        return try {
            block()
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            LOG.warn("$action failed in the Visual Git", exception)
            GitViewResult.Failure(message = exception.message.orEmpty())
        }
    }

    /** Applies the result of one hunk write. [HunkWriteOutcome.Applied] shows no message (decision 12). */
    private fun finishHunkWrite(action: String, result: GitViewResult<HunkWriteOutcome>) {
        when (result) {
            is GitViewResult.Success -> {
                when (result.value) {
                    HunkWriteOutcome.Applied -> {
                        state.value = state.value.copy(stagingInProgress = false, infoMessage = null, errorMessage = null)
                    }
                    HunkWriteOutcome.Changed -> {
                        LOG.info("$action did not run because the file changed in the Visual Git")
                        state.value = state.value.copy(
                            stagingInProgress = false,
                            infoMessage = hunkMessages.changed(),
                            errorMessage = null
                        )
                    }
                }
            }
            is GitViewResult.Failure -> {
                LOG.warn("$action failed in the Visual Git")
                errorToKeep = result.message
                state.value = state.value.copy(
                    stagingInProgress = false,
                    infoMessage = null,
                    errorMessage = result.message
                )
            }
        }
        refresh()
    }

    private fun optimisticEntry(entry: GitStatusEntry, unstage: Boolean): GitStatusEntry {
        return if (unstage) {
            if (entry.indexStatus == GitStatusEntry.ADDED) {
                entry.copy(indexStatus = '?', workTreeStatus = '?', isUntracked = true)
            } else {
                entry.copy(indexStatus = GitStatusEntry.UNCHANGED, workTreeStatus = entry.indexStatus)
            }
        } else {
            val indexStatus = when {
                entry.isUntracked -> GitStatusEntry.ADDED
                entry.workTreeStatus != GitStatusEntry.UNCHANGED -> entry.workTreeStatus
                else -> entry.indexStatus
            }
            entry.copy(indexStatus = indexStatus, workTreeStatus = GitStatusEntry.UNCHANGED, isUntracked = false)
        }
    }

    private fun refresh(resetCommits: Boolean) {
        val refreshGeneration = generation.incrementAndGet()
        val before = state.value
        state.value = before.copy(loading = true, isStale = false)
        val limit = if (resetCommits) pageSize else maxOf(pageSize, before.commits.size)
        val scope = before.historyScope
        val order = before.historyOrder
        coroutineScope.launch {
            val remoteNames = (dataSource.loadRemoteNames() as? GitViewResult.Success)?.value ?: before.remoteNames
            val remoteUrls = async { dataSource.loadRemoteUrls() }
            val remotePushUrls = async { dataSource.loadRemotePushUrls() }
            val refs = async { dataSource.loadRefs(remoteNames = remoteNames) }
            val stashes = async { dataSource.loadStashes() }
            val rebaseBackups = async { dataSource.loadRebaseBackups() }
            val status = async { dataSource.loadStatus() }
            val worktrees = async { dataSource.loadWorktrees() }
            val commitAuthor = async { dataSource.loadCommitAuthor() }
            val commits = async { dataSource.loadCommits(scope = scope, order = order, limit = limit, skip = 0, remoteNames = remoteNames) }
            val trunkHistory = async { loadTrunkHistory(scope = scope, refs = refs.await(), previousRefs = before.refs) }
            val unpushed = async { dataSource.loadUnpushedHashes(remoteNames = remoteNames, limit = UNPUSHED_HASHES_LIMIT) }
            val remoteOnly = async {
                if (scope.includeRemotes) {
                    dataSource.loadRemoteOnlyHashes(remoteNames = remoteNames, limit = REMOTE_ONLY_HASHES_LIMIT)
                } else {
                    GitViewResult.Success(value = emptySet())
                }
            }
            val loaded = RefreshResult(
                remoteNames = remoteNames,
                remoteUrls = remoteUrls.await(),
                remotePushUrls = remotePushUrls.await(),
                refs = refs.await(),
                stashes = stashes.await(),
                rebaseBackups = rebaseBackups.await(),
                status = status.await(),
                worktrees = worktrees.await(),
                commitAuthor = commitAuthor.await(),
                commits = commits.await(),
                trunkHistory = trunkHistory.await(),
                unpushedHashes = unpushed.await(),
                remoteOnlyHashes = remoteOnly.await(),
                operation = operationState(),
                limit = limit
            )
            runOnEdt {
                if (refreshGeneration == generation.get()) {
                    apply(result = loaded)
                } else {
                    LOG.debug("Dropping a stale Visual Git refresh")
                }
            }
        }
    }

    /** The history of `main` / `master` for the scopes that do not list every main branch tip; empty for the others. */
    private suspend fun loadTrunkHistory(
        scope: HistoryScope,
        refs: GitViewResult<List<GitRefEntry>>,
        previousRefs: List<GitRefEntry>
    ): GitViewResult<Set<String>> {
        if (!needsTrunkHistory(scope = scope)) {
            return GitViewResult.Success(value = emptySet())
        }
        val knownRefs = (refs as? GitViewResult.Success)?.value ?: previousRefs
        val refNames = GraphTrunk.trunkRefs(refs = knownRefs).map { ref -> ref.fullName }
        return dataSource.loadFirstParentHistory(refNames = refNames, limit = TRUNK_HISTORY_LIMIT)
    }

    private class RefreshResult(
        val remoteNames: List<String>,
        val remoteUrls: GitViewResult<Map<String, List<String>>>,
        val remotePushUrls: GitViewResult<Map<String, String>>,
        val refs: GitViewResult<List<GitRefEntry>>,
        val stashes: GitViewResult<List<GitStashEntry>>,
        val rebaseBackups: GitViewResult<List<RebaseBackupEntry>>,
        val status: GitViewResult<GitStatusSnapshot>,
        val worktrees: GitViewResult<List<WorktreeEntry>>,
        val commitAuthor: GitViewResult<GitCommitAuthor>,
        val commits: GitViewResult<List<GitLogCommit>>,
        val trunkHistory: GitViewResult<Set<String>>,
        val unpushedHashes: GitViewResult<Set<String>>,
        val remoteOnlyHashes: GitViewResult<Set<String>>,
        val operation: GitOperationState,
        val limit: Int
    )

    private fun resolveAuthorAvatars(commits: List<GitLogCommit>) {
        if (!state.value.repository.hasBitbucketRemote) {
            return
        }
        val pending = commits
            .map { commit -> GitViewAuthor(name = commit.authorName, email = commit.authorEmail) }
            .distinct()
            .filter { author -> lookedUpAuthors.add(author) }
        if (pending.isEmpty()) {
            return
        }
        val workspace = state.value.repository.workspace
        val gitUserEmail = state.value.commitAuthor?.email
        coroutineScope.launch {
            try {
                val found = authorAvatars.match(
                    workspace = workspace,
                    gitUserEmail = gitUserEmail,
                    authors = pending
                )
                runOnEdt {
                    state.value = state.value.copy(authorMatches = state.value.authorMatches + found)
                }
                authorAvatars.prefetch(
                    urls = found.values.map { match -> match.avatarUrl }.distinct(),
                    onLoaded = { runOnEdt { bumpAvatarRevision() } }
                )
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                LOG.warn("Visual Git could not match commit authors to Bitbucket avatars", exception)
                runOnEdt {
                    lookedUpAuthors.removeAll(pending)
                }
            }
        }
    }

    private fun bumpAvatarRevision() {
        state.value = state.value.copy(authorAvatarRevision = state.value.authorAvatarRevision + 1)
    }

    private fun apply(result: RefreshResult) {
        lookedUpAuthors.retainAll(state.value.authorMatches.keys)
        val before = state.value
        val status = (result.status as? GitViewResult.Success)?.value
        val isInitial = status?.branch?.isInitial == true
        val rebaseBackups = rebaseBackups(result = result, before = before)
        // `git log HEAD` fails in a repository without commits; that is not an error for the view.
        val commitsResult = if (isInitial) GitViewResult.Success(value = emptyList()) else result.commits
        val failures = listOf(result.refs, result.stashes, result.status, result.worktrees, commitsResult)
            .filterIsInstance<GitViewResult.Failure>()
        if (failures.isNotEmpty()) {
            LOG.warn("Visual Git refresh failed for ${failures.size} of 5 reads")
        }

        if (result.commitAuthor is GitViewResult.Failure) {
            LOG.debug("Visual Git could not read the commit author")
        }
        val worktrees = (result.worktrees as? GitViewResult.Success)?.value ?: before.worktrees
        val root = before.repository.root
        val entries = status?.entries ?: before.statusEntries
        val newCommits = (commitsResult as? GitViewResult.Success)?.value
        val remoteUrls = (result.remoteUrls as? GitViewResult.Success)?.value
        val remoteProvider = remoteUrls?.let { urls -> GitRemoteProviders.sectionProvider(remoteUrls = urls) } ?: before.remoteProvider
        if (remoteUrls != null) {
            LOG.debug("Visual Git remotes: withUrl=${remoteUrls.size}, provider=$remoteProvider")
        }
        var next = before.copy(
            loading = false,
            errorMessage = failures.firstOrNull()?.message ?: errorToKeep,
            commitAuthor = (result.commitAuthor as? GitViewResult.Success)?.value ?: before.commitAuthor,
            remoteNames = result.remoteNames,
            remoteProvider = remoteProvider,
            remotePushUrls = (result.remotePushUrls as? GitViewResult.Success)?.value ?: before.remotePushUrls,
            refs = (result.refs as? GitViewResult.Success)?.value ?: before.refs,
            stashes = (result.stashes as? GitViewResult.Success)?.value ?: before.stashes,
            rebaseBackups = rebaseBackups,
            selectedRebaseBackupRef = before.selectedRebaseBackupRef
                ?.takeIf { selected -> rebaseBackups.any { backup -> backup.headRef == selected } },
            branchInfo = status?.branch ?: before.branchInfo,
            operationState = result.operation,
            worktrees = worktrees,
            collapsedWorktreePaths = stillListedPaths(collapsed = before.collapsedWorktreePaths, worktrees = worktrees),
            branchWorktreeStates = BranchWorktreeIndicator.branchWorktreeStates(currentWorktreeRoot = root, worktrees = worktrees),
            currentWorktree = BranchWorktreeIndicator.currentWorktreeInfo(currentWorktreeRoot = root, worktrees = worktrees),
            statusEntries = entries,
            selectedStatusPath = before.selectedStatusPath?.takeIf { path -> entries.any { entry -> entry.path == path } }
                ?: entries.firstOrNull()?.path
        )
        if (result.unpushedHashes is GitViewResult.Failure) {
            // Not a refresh failure: the graph still works, only the hollow nodes may be out of date.
            LOG.warn("Visual Git could not read the unpushed commits; hollow nodes may be out of date")
        }
        next = next.copy(unpushedHashes = (result.unpushedHashes as? GitViewResult.Success)?.value ?: before.unpushedHashes)
        if (result.remoteOnlyHashes is GitViewResult.Failure) {
            // Not a refresh failure: the graph still works, only the remote-only lane dashes may be out of date.
            LOG.warn("Visual Git could not read the remote-only commits; lane dashes may be out of date")
        }
        val remoteOnlyHashes = (result.remoteOnlyHashes as? GitViewResult.Success)?.value ?: before.remoteOnlyHashes
        next = next.copy(remoteOnlyHashes = remoteOnlyHashes)
        val trunk = GraphTrunk(
            tipHashes = GraphTrunk.trunkRefs(refs = next.refs).map { ref -> ref.targetHash }.toSet(),
            historyHashes = (result.trunkHistory as? GitViewResult.Success)?.value ?: emptySet()
        )
        if (result.trunkHistory is GitViewResult.Failure) {
            // Not a refresh failure: the graph still works, only the merge glyphs and the lane 0 pinning may be less complete.
            LOG.warn("Visual Git could not read the main branch history; merge glyphs may be incomplete")
        }
        val reservesTrunkLane = reservesTrunkLane(scope = before.historyScope, trunk = trunk)
        LOG.debug("Visual Git trunk: tips=${trunk.tipHashes.size}, history=${trunk.historyHashes.size}")
        val commitsChanged = newCommits != null && newCommits != before.commits
        val trunkChanged = trunk != layoutTrunk || reservesTrunkLane != layoutReservesTrunkLane
        val headHash = next.branchInfo?.headHash
        val headChanged = headHash != layoutHeadHash
        val remoteOnlyChanged = remoteOnlyHashes != layoutRemoteOnlyHashes
        if (commitsChanged || trunkChanged || headChanged || remoteOnlyChanged) {
            val commitsToLayOut = if (commitsChanged) newCommits.orEmpty() else before.commits
            layoutState = GraphLayoutState(
                trunk = trunk,
                reserveTrunkLane = reservesTrunkLane,
                headHash = headHash,
                remoteOnlyHashes = remoteOnlyHashes
            )
            layoutTrunk = trunk
            layoutReservesTrunkLane = reservesTrunkLane
            layoutHeadHash = headHash
            layoutRemoteOnlyHashes = remoteOnlyHashes
            val graphRows = layoutState.append(commits = commitsToLayOut)
            LOG.debug("Visual Git layout rebuilt: headLead=${layoutState.headLead?.lane}")
            next = next.copy(graphRows = graphRows, graphHeadLead = layoutState.headLead)
        }
        if (commitsChanged) {
            // Keeping the same list instance when nothing changed keeps the table's scroll position and graph colors.
            next = next.copy(
                commits = newCommits,
                canLoadMore = newCommits.size >= result.limit,
                highlightedCommitHash = before.highlightedCommitHash?.takeIf { hash -> newCommits.any { commit -> commit.hash == hash } },
                commitSelectionAnchorHash = before.commitSelectionAnchorHash
                    ?.takeIf { hash -> newCommits.any { commit -> commit.hash == hash } }
                    ?: before.highlightedCommitHash?.takeIf { hash -> newCommits.any { commit -> commit.hash == hash } }
            )
        }
        if (next.highlightedCommitHash == null && next.commitDetail != CommitDetailState.None) {
            detailJob?.cancel()
            detailJob = null
            next = next.copy(commitDetail = CommitDetailState.None, selectedCommitFilePath = null)
        }
        if (!next.workingTreeSelected && next.highlightedCommitHash == null && entries.isNotEmpty()) {
            LOG.debug("Visual Git selected the Uncommitted changes row automatically")
            next = next.copy(workingTreeSelected = true)
        }
        errorToKeep = null
        val squashUndo = next.squashUndo
        if (squashUndo != null &&
            (next.branchInfo?.head != squashUndo.branch || next.branchInfo.headHash != squashUndo.newTipHash)
        ) {
            next = next.copy(squashUndo = null)
        }
        LOG.debug(
            "Visual Git refreshed: commits=${next.commits.size}, refs=${next.refs.size}, pending=${entries.size}, unpushed=${next.unpushedHashes.size}, remoteOnly=${next.remoteOnlyHashes.size}, worktrees=${worktrees.size}"
        )
        state.value = next
        loadHunks(keepCurrent = true)
        resolveAuthorAvatars(commits = next.commits)
        reconcileRebaseBackupsIfNeeded()
    }

    /** The parsed backups of a successful read, or the previous list when the read failed (that is not a refresh error). */
    private fun rebaseBackups(result: RefreshResult, before: GitViewUiState): List<RebaseBackupEntry> {
        return when (val backups = result.rebaseBackups) {
            is GitViewResult.Success -> {
                backups.value
            }
            is GitViewResult.Failure -> {
                LOG.debug("Visual Git could not list rebase backups")
                before.rebaseBackups
            }
        }
    }

    /**
     * Lane 0 is only reserved for the main line when it can appear in the list: with every ref listed the tips are
     * enough, otherwise the first-parent read must have found main line commits (an orphan branch never reaches them).
     */
    private fun reservesTrunkLane(scope: HistoryScope, trunk: GraphTrunk): Boolean {
        return if (needsTrunkHistory(scope = scope)) trunk.historyHashes.isNotEmpty() else trunk.tipHashes.isNotEmpty()
    }

    private fun loadPages(targetHash: String?, maxPages: Int) {
        val loadGeneration = generation.get()
        val before = state.value
        state.value = before.copy(loadingMore = true, infoMessage = null)
        coroutineScope.launch {
            val fetched = ArrayList<GitLogCommit>()
            var exhausted = false
            var failure: GitViewResult.Failure? = null
            var pages = 0
            while (pages < maxPages && !exhausted && (targetHash == null || fetched.none { commit -> commit.hash == targetHash })) {
                val result = dataSource.loadCommits(
                    scope = before.historyScope,
                    order = before.historyOrder,
                    limit = pageSize,
                    skip = before.commits.size + fetched.size,
                    remoteNames = before.remoteNames
                )
                pages++
                when (result) {
                    is GitViewResult.Success -> {
                        fetched += result.value
                        exhausted = result.value.size < pageSize
                    }
                    is GitViewResult.Failure -> {
                        failure = result
                        break
                    }
                }
            }
            runOnEdt {
                if (loadGeneration != generation.get()) {
                    state.value = state.value.copy(loadingMore = false)
                    return@runOnEdt
                }
                val current = state.value
                val found = targetHash != null && fetched.any { commit -> commit.hash == targetHash }
                if (failure != null) {
                    LOG.warn("Loading more commits failed in the Visual Git")
                }
                state.value = current.copy(
                    loadingMore = false,
                    commits = current.commits + fetched,
                    graphRows = current.graphRows + layoutState.append(commits = fetched),
                    canLoadMore = !exhausted && failure == null,
                    highlightedCommitHash = if (found) targetHash else current.highlightedCommitHash,
                    commitSelectionAnchorHash = if (found) targetHash else current.commitSelectionAnchorHash,
                    workingTreeSelected = if (found) false else current.workingTreeSelected,
                    errorMessage = failure?.message ?: current.errorMessage,
                    infoMessage = if (targetHash != null && !found) jumpTargetNotLoadedMessage() else null
                )
                if (found) {
                    clearHunks()
                    loadCommitDetail(hash = targetHash)
                }
                resolveAuthorAvatars(commits = fetched)
            }
        }
    }

    /** Drops the collapsed paths whose worktree is gone; an empty list (not loaded) keeps them all. */
    private fun stillListedPaths(collapsed: Set<String>, worktrees: List<WorktreeEntry>): Set<String> {
        if (worktrees.isEmpty()) {
            return collapsed
        }
        return collapsed.intersect(worktrees.map { entry -> entry.path.toString() }.toSet())
    }

    companion object {
        private val LOG = logger<GitViewViewModel>()
        const val DEFAULT_PAGE_SIZE = 500
        const val MAX_JUMP_PAGES = 10
        const val DETAIL_CACHE_SIZE = 30

        // Cap for the first-parent read; beyond it the lane flag carries the main line on its own.
        const val TRUNK_HISTORY_LIMIT = 10_000

        // Cap for the unpushed read; commits beyond it are drawn as pushed.
        const val UNPUSHED_HASHES_LIMIT = 10_000

        // Cap for the remote-only read; commits beyond it are drawn with solid lanes.
        const val REMOTE_ONLY_HASHES_LIMIT = 10_000
        val DEFAULT_DEBOUNCE: Duration = 300.milliseconds
        val DEFAULT_OPEN_FEEDBACK_DURATION: Duration = 5.seconds
        val DEFAULT_COMMIT_MESSAGE_GENERATION_TIMEOUT: Duration = 20.seconds

        /** The staged diff sent to Kiro is cut to this size; the file list is always complete. */
        const val COMMIT_MESSAGE_MAX_DIFF_BYTES = 48 * 1024
    }
}

/**
 * True when the listed history may not contain the `main` / `master` tips, so their first-parent history is read.
 * With remote branches listed, every local and remote-tracking main branch tip is in the walk, so decorations and
 * lanes are exact there.
 */
internal fun needsTrunkHistory(scope: HistoryScope): Boolean {
    return !scope.includeRemotes
}