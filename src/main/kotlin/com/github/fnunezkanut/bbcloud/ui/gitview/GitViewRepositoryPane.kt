package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposePanel
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.auth.DiffyAccessTokenProvider
import com.github.fnunezkanut.bbcloud.bitbucket.BitbucketRepositoryUrls
import com.github.fnunezkanut.bbcloud.bitbucket.DiffyOpenPullRequestService
import com.github.fnunezkanut.bbcloud.bitbucket.OkHttpBitbucketPullRequestClient
import com.github.fnunezkanut.bbcloud.cache.DiffyPullRequestCache
import com.github.fnunezkanut.bbcloud.config.DiffyConfigurationService
import com.github.fnunezkanut.bbcloud.git.CommitMessageParser
import com.github.fnunezkanut.bbcloud.git.DiffyRebaseBackupPruneService
import com.github.fnunezkanut.bbcloud.git.LastCommitMessageReader
import com.github.fnunezkanut.bbcloud.git.LeftoverRefusal
import com.github.fnunezkanut.bbcloud.git.PlatformGitCommandRunner
import com.github.fnunezkanut.bbcloud.git.RebaseBackupEntry
import com.github.fnunezkanut.bbcloud.git.view.BranchMergeState
import com.github.fnunezkanut.bbcloud.git.view.GitCliGitViewDataSource
import com.github.fnunezkanut.bbcloud.git.view.GitDiffHunk
import com.github.fnunezkanut.bbcloud.git.view.GitLogCommit
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefKind
import com.github.fnunezkanut.bbcloud.git.view.GitStashEntry
import com.github.fnunezkanut.bbcloud.git.view.GitViewResult
import com.github.fnunezkanut.bbcloud.git.view.HunkWriteOutcome
import com.github.fnunezkanut.bbcloud.git.view.PlatformGitViewProcessRunner
import com.github.fnunezkanut.bbcloud.git.view.WorktreeLocation
import com.github.fnunezkanut.bbcloud.git.view.hunkDiscardEdit
import com.github.fnunezkanut.bbcloud.git.view.isRemoteHead
import com.github.fnunezkanut.bbcloud.git.view.remoteBranchName
import com.github.fnunezkanut.bbcloud.kiro.DiffyKiroCliStatusService
import com.github.fnunezkanut.bbcloud.kiro.KiroCliLoginStatus
import com.github.fnunezkanut.bbcloud.kiro.KiroCliMinimumVersion
import com.github.fnunezkanut.bbcloud.project.BranchWorktreeLayout
import com.github.fnunezkanut.bbcloud.project.LocalRepositoryProjectOpener
import com.github.fnunezkanut.bbcloud.settings.DiffySettings
import com.github.fnunezkanut.bbcloud.settings.DiffyToolsConfigurable
import com.github.fnunezkanut.bbcloud.ui.pullrequest.create.DiffyNewPullRequestEditorOpener
import com.github.fnunezkanut.bbcloud.ui.pullrequest.create.NewPullRequestContext
import com.github.fnunezkanut.bbcloud.ui.worktree.PullRequestWorktreeOpener
import com.github.fnunezkanut.bbcloud.ui.worktree.PullRequestWorktreeRemovalLauncher
import com.github.fnunezkanut.bbcloud.ui.worktree.RemovalConfirmation
import com.intellij.dvcs.repo.Repository
import com.intellij.ide.actions.RevealFileAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.WriteIntentReadAction
import com.intellij.openapi.application.edtWriteAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.MessageDialogBuilder
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.ui.popup.PopupStep
import com.intellij.openapi.ui.popup.util.BaseListPopupStep
import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.vcs.changes.ChangeListListener
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.IdeFocusManager
import com.intellij.platform.ide.progress.TaskCancellation
import com.intellij.platform.ide.progress.withBackgroundProgress
import com.intellij.ui.OnePixelSplitter
import com.intellij.util.ui.JBUI
import git4idea.config.GitSharedSettings
import git4idea.repo.GitRepository
import git4idea.repo.GitRepositoryChangeListener
import git4idea.repo.GitRepositoryManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import org.jetbrains.jewel.bridge.compose
import java.awt.BorderLayout
import java.awt.CardLayout
import java.awt.Dimension
import java.awt.KeyboardFocusManager
import java.awt.datatransfer.StringSelection
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.SwingUtilities
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.ceil
import kotlin.time.Clock

/**
 * A host whose preferred size is exactly the last size assigned to it. Swing never asks [content] to measure itself,
 * which keeps Compose's unconstrained preferred-size measurement out of Swing layout passes.
 */
internal fun measuredSizeHost(initialHeight: Int, content: JComponent): JPanel {
    return JPanel(BorderLayout()).apply {
        isOpaque = false
        preferredSize = Dimension(0, initialHeight)
        minimumSize = JBUI.emptySize()
        add(content, BorderLayout.CENTER)
    }
}

/**
 * Everything Visual Git shows for one fixed git repository: the Compose header on top, the history (options bar and
 * commit table) at the top right. The bottom right shows the pending files across the full width (double-click a
 * file to open its diff), with a resizable commit panel below them while there are pending files, but only while the
 * Uncommitted changes row is selected. While a commit is selected it shows the files of the commit with its details
 * (message, hash, parents, author, date and labels) below them. When neither view has content, the bottom area is
 * hidden and the history takes the whole table area. It owns the [GitViewViewModel] and refreshes it on git and change
 * list events (debounced, and deferred while the tab is hidden).
 * The pane starts an unattended fetch after its local refresh, and later editor open/focus calls use the same
 * coalesced fetch path. [DiffyGitViewFileEditor] builds a new pane when the user switches repository and
 * disposes the old one. The sidebar composition is created here for [GitViewSidebarToolWindowController] and is never
 * laid out inside the tab.
 */
internal class GitViewRepositoryPane(private val project: Project, val repository: GitViewRepository, repositoryChoices: () -> GitViewRepositoryChoices) :
    Disposable {
    private val coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val userHome: Path = Path.of(System.getProperty("user.home"))

    private val dataSource = GitCliGitViewDataSource(
        project = project,
        root = repository.root,
        processRunner = PlatformGitViewProcessRunner(),
        writeRunner = PlatformGitCommandRunner()
    )

    private val settings = DiffySettings.getInstance()

    private val configurationService by lazy { DiffyConfigurationService.getInstance() }

    private val openPullRequestService by lazy {
        DiffyOpenPullRequestService(
            accessTokenProvider = ApplicationManager.getApplication().service<DiffyAccessTokenProvider>(),
            pullRequestClient = OkHttpBitbucketPullRequestClient(),
            configurationService = configurationService,
            pullRequestCache = DiffyPullRequestCache.getInstance()
        )
    }

    private val authorAvatars: GitViewAuthorAvatarSource = if (repository.hasBitbucketRemote) {
        PlatformGitViewAuthorAvatarSource(
            coroutineScope = coroutineScope,
            currentUserAvatarUrl = { loadCurrentUserAvatarUrl() }
        )
    } else {
        NoGitViewAuthorAvatars
    }

    private val pullRequestSource: GitViewPullRequestSource = if (repository.hasBitbucketRemote) {
        PlatformGitViewPullRequestSource(
            configurationService = { configurationService },
            openPullRequestService = { openPullRequestService }
        )
    } else {
        NoGitViewPullRequests
    }

    private val rebaseBackupReconciler: GitViewRebaseBackupReconciler = if (repository.hasBitbucketRemote) {
        GitViewRebaseBackupReconciler { backups ->
            DiffyRebaseBackupPruneService.getInstance().reconcile(root = repository.root, backups = backups)
        }
    } else {
        NoGitViewRebaseBackupReconciler
    }

    private val mainBranchResolver = GitViewMainBranchResolver(
        repository = repository,
        dataSource = dataSource,
        pullRequestSource = pullRequestSource
    )

    private val branchComparisonRunner = GitViewBranchComparisonRunner(
        project = project,
        dataSource = dataSource,
        mainBranchResolver = mainBranchResolver,
        opener = GitViewCompareWithMainOpener(project = project, root = repository.root)
    )

    private val worktreeAttacher: GitViewWorktreeAttacher = PlatformGitViewWorktreeAttacher(
        configurationService = { configurationService }
    )

    private val hunkMessages = GitViewHunkMessages(
        changed = { DiffyBundle.message("gitView.hunks.changed") },
        notSupported = { DiffyBundle.message("gitView.hunks.notSupported") }
    )

    private val viewModel = GitViewViewModel(
        repository = repository,
        dataSource = dataSource,
        coroutineScope = coroutineScope,
        runOnEdt = { block -> ApplicationManager.getApplication().invokeLater(block) },
        operationState = { readOperationState() },
        jumpTargetNotLoadedMessage = { DiffyBundle.message("gitView.jump.notLoaded") },
        commitMessages = GitViewCommitMessages(
            committed = { count -> DiffyBundle.message("gitView.commit.done", count) },
            committedAndPushed = { count, target -> DiffyBundle.message("gitView.commit.doneAndPushed", count, target) }
        ),
        commitMessageGenerator = KiroGitViewCommitMessageGenerator(scope = coroutineScope),
        commitMessageGenerationMessages = GitViewCommitMessageGenerationMessages(
            timedOut = { seconds -> DiffyBundle.message("gitView.commit.kiro.timedOut", seconds) },
            failed = { DiffyBundle.message("gitView.commit.kiro.failed") },
            notLoggedIn = { DiffyBundle.message("gitView.commit.kiro.notLoggedIn") }
        ),
        commitAuthorMessages = GitViewCommitAuthorMessages(
            overridden = { DiffyBundle.message("gitView.commit.author.done.overridden") },
            inherited = { DiffyBundle.message("gitView.commit.author.done.inherited") }
        ),
        branchDeletionMessages = GitViewBranchDeletionMessages(
            progressTitle = { name -> DiffyBundle.message("gitView.branch.delete.progress", name) },
            deleted = { name -> DiffyBundle.message("gitView.branch.delete.done", name) },
            deletedWithRemote = { name, remote -> DiffyBundle.message("gitView.branch.delete.doneWithRemote", name, remote) },
            cancelled = { DiffyBundle.message("gitView.branch.delete.cancelled") },
            deletedRemoteCancelled = { name -> DiffyBundle.message("gitView.branch.delete.remoteCancelled", name) }
        ),
        remoteBranchDeletionMessages = GitViewRemoteBranchDeletionMessages(
            progressTitle = { name -> DiffyBundle.message("gitView.remoteBranch.delete.progress", name) },
            deleted = { name -> DiffyBundle.message("gitView.remoteBranch.delete.done", name) },
            cancelled = { DiffyBundle.message("gitView.remoteBranch.delete.cancelled") }
        ),
        branchCreationMessages = GitViewBranchCreationMessages(
            progressTitle = { name -> DiffyBundle.message("gitView.branch.new.progress", name) },
            created = { name -> DiffyBundle.message("gitView.branch.new.done", name) },
            createdCheckedOut = { name -> DiffyBundle.message("gitView.branch.new.doneCheckedOut", name) },
            cancelled = { DiffyBundle.message("gitView.branch.new.cancelled") }
        ),
        upstreamMessages = GitViewUpstreamMessages(
            progressTitle = { remoteRef -> DiffyBundle.message("gitView.branch.track.progress", remoteRef) },
            tracked = { localBranch, remoteRef -> DiffyBundle.message("gitView.branch.track.done", localBranch, remoteRef) },
            cancelled = { DiffyBundle.message("gitView.branch.track.cancelled") }
        ),
        branchRenameMessages = GitViewBranchRenameMessages(
            progressTitle = { name -> DiffyBundle.message("gitView.branch.rename.progress", name) },
            renamed = { oldName, newName -> DiffyBundle.message("gitView.branch.rename.done", oldName, newName) },
            renamedWithRemote = { oldName, newName, remoteLabel ->
                DiffyBundle.message("gitView.branch.rename.doneWithRemote", oldName, newName, remoteLabel)
            },
            remoteNotCopied = { newName, remoteLabel, reason ->
                DiffyBundle.message("gitView.branch.rename.remoteNotCopied", newName, remoteLabel, reason)
            },
            remoteOldKept = { newName, newRemoteLabel, oldRemoteLabel, reason ->
                DiffyBundle.message(
                    "gitView.branch.rename.remoteOldKept",
                    newName,
                    newRemoteLabel,
                    oldRemoteLabel,
                    reason
                )
            },
            remoteUpstreamNotSet = { newName, remoteLabel, reason ->
                DiffyBundle.message("gitView.branch.rename.remoteUpstreamNotSet", newName, remoteLabel, reason)
            },
            renamedRemoteCancelled = { oldName, newName ->
                DiffyBundle.message("gitView.branch.rename.remoteCancelled", oldName, newName)
            },
            cancelled = { DiffyBundle.message("gitView.branch.rename.cancelled") }
        ),
        tagCreationMessages = GitViewTagCreationMessages(
            progressTitle = { name -> DiffyBundle.message("gitView.tag.progress", name) },
            created = { name -> DiffyBundle.message("gitView.tag.done", name) },
            createdAndPushed = { name, remote -> DiffyBundle.message("gitView.tag.doneAndPushed", name, remote) },
            pushFailed = { name, reason -> DiffyBundle.message("gitView.tag.pushFailed", name, reason) },
            pushFailureReason = { DiffyBundle.message("gitView.tag.pushFailed.reason") },
            creationFailed = { DiffyBundle.message("gitView.tag.failed") },
            pushAlreadyRunning = { DiffyBundle.message("gitView.tag.pushInProgress") },
            missingRemote = { DiffyBundle.message("gitView.tag.noRemote") },
            cancelled = { DiffyBundle.message("gitView.tag.cancelled") },
            createdPushCancelled = { name -> DiffyBundle.message("gitView.tag.pushCancelled", name) }
        ),
        tagDeletionMessages = GitViewTagDeletionMessages(
            progressTitle = { name -> DiffyBundle.message("gitView.tag.delete.progress", name) },
            deleted = { name -> DiffyBundle.message("gitView.tag.delete.done", name) },
            deletedWithRemote = { name, remote -> DiffyBundle.message("gitView.tag.delete.doneWithRemote", name, remote) },
            remoteFailed = { name, reason -> DiffyBundle.message("gitView.tag.delete.remoteFailed", name, reason) },
            cancelled = { DiffyBundle.message("gitView.tag.delete.cancelled") }
        ),
        squashMessages = GitViewSquashMessages(
            progressTitle = { count, branch -> DiffyBundle.message("gitView.squash.progress", count, branch) },
            squashed = { count, shortHash -> DiffyBundle.message("gitView.squash.done", count, shortHash) },
            squashedAndPushed = { count, shortHash, remote ->
                DiffyBundle.message("gitView.squash.doneAndPushed", count, shortHash, remote)
            },
            tagsMoved = { count -> DiffyBundle.message("gitView.squash.tagsMoved", count) },
            tagsFailed = { names -> DiffyBundle.message("gitView.squash.tagsFailed", names) },
            remoteChanged = { remote -> DiffyBundle.message("gitView.squash.remoteChanged", remote) },
            remoteGone = { count, shortHash, remote ->
                DiffyBundle.message("gitView.squash.remoteGone", count, shortHash, remote)
            },
            pushRejected = { count, shortHash, remote, reason, previous ->
                DiffyBundle.message("gitView.squash.pushRejected", count, shortHash, remote, reason, previous)
            },
            pushFailed = { count, shortHash, remote, previous ->
                DiffyBundle.message("gitView.squash.pushFailed", count, shortHash, remote, previous)
            },
            failed = { reason -> DiffyBundle.message("gitView.squash.failed", reason) },
            cancelled = { DiffyBundle.message("gitView.squash.cancelled") },
            squashedPushCancelled = { count, shortHash ->
                DiffyBundle.message("gitView.squash.pushCancelled", count, shortHash)
            },
            selectionChanged = { DiffyBundle.message("gitView.squash.selectionChanged") },
            undoProgressTitle = { branch -> DiffyBundle.message("gitView.squash.undo.progress", branch) },
            undone = { branch, previous -> DiffyBundle.message("gitView.squash.undo.done", branch, previous) },
            undoneWithRemote = { branch, previous, remote ->
                DiffyBundle.message("gitView.squash.undo.doneWithRemote", branch, previous, remote)
            },
            undoFailed = { reason -> DiffyBundle.message("gitView.squash.undo.failed", reason) },
            undoPushRejected = { remote, reason ->
                DiffyBundle.message("gitView.squash.undo.pushRejected", remote, reason)
            },
            undoUnavailable = { DiffyBundle.message("gitView.squash.undo.unavailable") }
        ),
        isBranchProtected = { branch -> GitSharedSettings.getInstance(project).isBranchProtected(branch) },
        branchCheckoutMessages = GitViewBranchCheckoutMessages(
            progressTitle = { name -> DiffyBundle.message("gitView.branch.checkout.progress", name) },
            checkedOut = { name -> DiffyBundle.message("gitView.branch.checkout.done", name) },
            cancelled = { DiffyBundle.message("gitView.branch.checkout.cancelled") }
        ),
        confirmCheckout = { targetBranch, warningKind ->
            withContext(Dispatchers.EDT) {
                GitViewBranchCheckoutDialog.confirmCheckout(
                    project = project,
                    targetBranch = targetBranch,
                    warningKind = warningKind
                )
            }
        },
        worktreeAttacher = worktreeAttacher,
        worktreeAttachMessages = GitViewWorktreeAttachMessages(
            progressTitle = { name -> DiffyBundle.message("gitView.worktree.attach.progress", name) },
            attached = { branch, worktree -> DiffyBundle.message("gitView.worktree.attach.done", branch, worktree) },
            attachedAfterSwitch = { branch, worktree, switchedTo ->
                DiffyBundle.message("gitView.worktree.attach.doneAfterSwitch", branch, worktree, switchedTo)
            },
            attachedAfterDetach = { branch, worktree ->
                DiffyBundle.message("gitView.worktree.attach.doneAfterDetach", branch, worktree)
            },
            dirty = { branch -> DiffyBundle.message("gitView.worktree.attach.dirty.message", branch) },
            statusUnavailable = { DiffyBundle.message("gitView.worktree.attach.statusUnavailable") },
            branchCheckedOutElsewhere = { branch -> DiffyBundle.message("gitView.worktree.attach.checkedOutElsewhere", branch) },
            pathAlreadyExists = { worktree -> DiffyBundle.message("gitView.worktree.attach.pathExists", worktree) },
            leftoverNotRemovable = { reason, worktree ->
                val key = when (reason) {
                    LeftoverRefusal.REPOSITORY -> "gitView.worktree.attach.notRemovable.repository"
                    LeftoverRefusal.SYMBOLIC_LINK -> "gitView.worktree.attach.notRemovable.symbolicLink"
                    LeftoverRefusal.OPEN_IN_IDE -> "gitView.worktree.attach.notRemovable.openInIde"
                }
                DiffyBundle.message(key, worktree)
            },
            trashDeclined = { DiffyBundle.message("gitView.worktree.attach.trashDeclined") },
            openWindowFailed = { worktree -> DiffyBundle.message("gitView.worktree.attach.openFailed", worktree) },
            failed = { detail -> DiffyBundle.message("gitView.worktree.attach.failed", detail) },
            cancelled = { DiffyBundle.message("gitView.worktree.attach.cancelled") }
        ),
        worktreeDetachMessages = GitViewWorktreeDetachMessages(
            progressTitle = { name -> DiffyBundle.message("gitView.worktree.detach.progress", name) },
            detached = { branch, worktrees -> DiffyBundle.message("gitView.worktree.detach.done", branch, worktrees) },
            detachedWithStash = { branch, worktrees ->
                DiffyBundle.message("gitView.worktree.detach.doneWithStash", branch, worktrees)
            },
            pruned = { branch -> DiffyBundle.message("gitView.worktree.detach.donePruned", branch) },
            failed = { detail -> DiffyBundle.message("gitView.worktree.detach.failed", detail) },
            cancelled = { DiffyBundle.message("gitView.worktree.detach.cancelled") },
            notificationTitle = { DiffyBundle.message("gitView.worktree.detach.notification.title") }
        ),
        isProjectDisposed = { project.isDisposed || !project.isOpen },
        notifyWorktreeDetach = ::showWorktreeDetachNotification,
        confirmPermanentDelete = { worktreeName ->
            withContext(Dispatchers.EDT) {
                GitViewAttachWorktreeMessages.confirmPermanentDeleteAfterTrashFailure(
                    project = project,
                    worktreeName = worktreeName
                )
            }
        },
        stashMessages = GitViewStashMessages(
            applied = { name -> DiffyBundle.message("gitView.stash.apply.done", name) },
            appliedAndDeleted = { name -> DiffyBundle.message("gitView.stash.apply.doneAndDeleted", name) },
            appliedNotDeleted = { name -> DiffyBundle.message("gitView.stash.apply.notDeleted", name) },
            stashChanged = { DiffyBundle.message("gitView.stash.apply.changed") }
        ),
        stashCreationMessages = GitViewStashCreationMessages(
            stashed = { branch, fileCount ->
                if (branch == null) {
                    DiffyBundle.message("gitView.stash.create.doneNoBranch", fileCount)
                } else {
                    DiffyBundle.message("gitView.stash.create.done", fileCount, branch)
                }
            },
            selectionChanged = { DiffyBundle.message("gitView.stash.create.selectionChanged") }
        ),
        stashDeletionMessages = GitViewStashDeletionMessages(
            deleted = { name -> DiffyBundle.message("gitView.stash.delete.done", name) },
            stashChanged = { DiffyBundle.message("gitView.stash.delete.changed") }
        ),
        pushMessages = GitViewPushMessages(
            progressTitle = { remote -> DiffyBundle.message("gitView.push.progress", remote) },
            pushed = { remote, count -> DiffyBundle.message("gitView.push.done", remote, count) },
            pushedWithTags = { remote, count -> DiffyBundle.message("gitView.push.doneWithTags", remote, count) },
            tagsPushed = { remote -> DiffyBundle.message("gitView.push.tagsDone", remote) },
            upToDate = { remote -> DiffyBundle.message("gitView.push.upToDate", remote) },
            rejected = { branches -> DiffyBundle.message("gitView.push.rejected", branches) },
            trackingFailed = { branches -> DiffyBundle.message("gitView.push.trackingFailed", branches) },
            tagsFailed = { DiffyBundle.message("gitView.push.tagsFailed") },
            failed = { DiffyBundle.message("gitView.push.failed") },
            cancelled = { DiffyBundle.message("gitView.push.cancelled") }
        ),
        pullMessages = GitViewPullMessages(
            progressTitle = { remote, branch -> DiffyBundle.message("gitView.pull.progress", remote, branch) },
            pulled = { remote, branch -> DiffyBundle.message("gitView.pull.done", remote, branch) },
            upToDate = { remote, branch -> DiffyBundle.message("gitView.pull.upToDate", remote, branch) },
            failed = { DiffyBundle.message("gitView.pull.failed") },
            cancelled = { DiffyBundle.message("gitView.pull.cancelled") },
            untrackedHint = { remoteRef -> DiffyBundle.message("gitView.toolbar.pull.untracked.hint", remoteRef) }
        ),
        onWorkingTreeChanged = ::refreshWorkingTree,
        deleteNewFiles = ::deleteNewFiles,
        pendingFileMessages = GitViewPendingFileMessages(
            discarded = { count -> DiffyBundle.message("gitView.files.discard.done", count) },
            removed = { count -> DiffyBundle.message("gitView.files.remove.done", count) },
            refused = { count -> DiffyBundle.message("gitView.files.remove.refused", count) },
            removeFailed = { path, reason -> DiffyBundle.message("gitView.files.remove.failed", path, reason) }
        ),
        hunkMessages = hunkMessages,
        discardHunkInWorkingTree = ::discardHunkInDocument,
        runInBackground = { title, block -> withBackgroundProgress(project, title, TaskCancellation.cancellable()) { block() } },
        initialShowRemoteBranches = settings.visualGitShowRemoteBranches,
        onShowRemoteBranchesChanged = { show -> settings.visualGitShowRemoteBranches = show },
        initialShowCommitHashes = settings.visualGitShowCommitHashes,
        onShowCommitHashesChanged = { show -> settings.visualGitShowCommitHashes = show },
        initialUseAncestorOrdering = settings.visualGitUseAncestorOrdering,
        onUseAncestorOrderingChanged = { enabled -> settings.visualGitUseAncestorOrdering = enabled },
        initialCommitTableLayout = GitViewCommitTableLayout(
            graphWidthDp = settings.visualGitGraphColumnWidthDp,
            dateWidthDp = settings.visualGitCommitDateColumnWidthDp,
            authorWidthDp = settings.visualGitCommitAuthorColumnWidthDp,
            commitWidthDp = settings.visualGitCommitHashColumnWidthDp,
            descriptionWidthDp = settings.visualGitCommitDescriptionColumnWidthDp
        ).sanitized(),
        onCommitTableLayoutChanged = { layout ->
            settings.visualGitGraphColumnWidthDp = layout.graphWidthDp
            settings.visualGitCommitDateColumnWidthDp = layout.dateWidthDp
            settings.visualGitCommitAuthorColumnWidthDp = layout.authorWidthDp
            settings.visualGitCommitHashColumnWidthDp = layout.commitWidthDp
            settings.visualGitCommitDescriptionColumnWidthDp = layout.descriptionWidthDp
        },
        copyToClipboard = { text -> CopyPasteManager.getInstance().setContents(StringSelection(text)) },
        authorAvatars = authorAvatars,
        pullRequestSource = pullRequestSource,
        rebaseBackupReconciler = rebaseBackupReconciler,
        rebaseBackupMessages = GitViewRebaseBackupMessages(
            progressTitle = { label -> DiffyBundle.message("gitView.rebaseBackup.rollback.progress", label) },
            rolledBack = { label, safetyRef -> DiffyBundle.message("gitView.rebaseBackup.rollback.done", label, safetyRef) },
            rolledBackWipFailed = { label, wipRef, reason, safetyRef ->
                DiffyBundle.message("gitView.rebaseBackup.rollback.wipFailed", label, wipRef, reason, safetyRef)
            },
            resetFailed = { reason, safetyRef ->
                DiffyBundle.message("gitView.rebaseBackup.rollback.resetFailed", reason, safetyRef)
            },
            safetyBackupFailed = { reason -> DiffyBundle.message("gitView.rebaseBackup.rollback.safetyFailed", reason) },
            backupChanged = { DiffyBundle.message("gitView.rebaseBackup.rollback.changed") },
            uncommittedChanges = { DiffyBundle.message("gitView.rebaseBackup.rollback.uncommitted") },
            wrongCheckout = { id -> DiffyBundle.message("gitView.rebaseBackup.rollback.wrongCheckout", id) },
            operationInProgress = { DiffyBundle.message("gitView.rebaseBackup.rollback.operationInProgress") },
            busy = { DiffyBundle.message("gitView.rebaseBackup.rollback.busy") }
        ),
        openSettings = {
            if (project.isDisposed) {
                LOG.info("Cannot open Diffy settings from Visual Git: the project is disposed")
            } else {
                DiffyToolsConfigurable.open(project = project)
            }
        },
        onRemoteRefsFetched = ::refreshRepositoryAfterFetch
    )

    private val pullRequestWorktreeRemovalLauncher = PullRequestWorktreeRemovalLauncher(
        project = project,
        configurationService = configurationService,
        coroutineScope = coroutineScope,
        worktreeOpener = PullRequestWorktreeOpener.getInstance(),
        isPruneInProgress = { viewModel.state.value.pruneInProgress }
    )

    private val composePanels = mutableListOf<ComposePanel>()

    private val platformActions: GitViewPlatformActions = GitViewPlatformActions(project = project, repository = repository, contextComponent = { headerHost })

    private val screenActions: GitViewScreenActions = GitViewScreenActions(
        available = platformActions.available,
        onPlatformAction = platformActions::invoke,
        onPushClicked = ::openPushDialog,
        onPullClicked = ::onPullClicked,
        onWorktreePillClicked = ::showWorktreePopup,
        onOpenFile = ::openFile,
        onShowDiff = ::showDiff,
        onStageHunkRequested = ::stageHunk,
        onUnstageHunkRequested = ::unstageHunk,
        onDiscardHunkRequested = ::confirmDiscardHunk,
        onDiscardRequested = ::confirmDiscard,
        onRemoveRequested = ::confirmRemove,
        onShowCommitDiff = ::showCommitDiff,
        onDeleteBranchRequested = ::confirmDeleteBranch,
        onRenameBranchRequested = ::openRenameBranchDialog,
        onNewBranchRequested = ::openNewBranchDialog,
        onCreateTagRequested = ::openCreateTagDialog,
        onDeleteTagRequested = ::confirmDeleteTag,
        onCreatePullRequestRequested = ::openCreatePullRequest,
        onCompareWithMainRequested = ::compareWithMain,
        onAttachWorktreeRequested = ::attachToWorktree,
        onDetachWorktreeRequested = ::detachFromWorktree,
        onLocalBranchCheckout = ::checkoutLocalBranch,
        onRemoteBranchCheckout = ::checkoutRemoteBranch,
        onRemoteBranchDeleteRequested = ::confirmDeleteRemoteBranch,
        onStashClicked = ::confirmApplyStash,
        onStashDeleteRequested = ::confirmDeleteStash,
        onRebaseBackupSelect = viewModel::selectRebaseBackup,
        onRebaseBackupOpen = { entry -> confirmRollbackToRebaseBackup(entry = entry, trigger = "double-click") },
        onRebaseBackupRollback = { entry -> confirmRollbackToRebaseBackup(entry = entry, trigger = "context menu") },
        onStashRequested = ::openStashDialog,
        onCommitAuthorSettingsRequested = ::openCommitAuthorDialog,
        onOpenWorktreeDirectory = ::openWorktreeDirectory,
        onRemovePullRequestWorktreeRequested = ::removePullRequestWorktree,
        onCleanupWorktrees = ::cleanupWorktrees,
        onSquashClicked = ::openSquashDialog,
        onUndoSquashClicked = ::confirmUndoSquash,
        repositoryChoices = repositoryChoices
    )

    private val worktreeCleanupLauncher = GitViewWorktreeCleanupLauncher(
        project = project,
        coroutineScope = coroutineScope,
        repository = repository,
        stateProvider = { viewModel.state.value },
        workTreeDirectory = { configurationService.workTreeDirectoryOrNull()?.let { directory -> Path.of(directory) } },
        confirm = { count, warningLines ->
            confirmWorktreeCleanup(project = project, count = count, warningLines = warningLines)
        },
        onFinished = {
            viewModel.refresh()
            refreshWorkingTree()
        }
    )

    /** The header size that Compose last laid out, in Swing units; 0 until the first layout. */
    private var headerContentWidth = 0
    private var headerContentHeight = 0

    /**
     * The header takes the size its Compose content reports at the real width. The host keeps an explicit preferred
     * size instead of asking the Compose panel for its own: Compose measures itself in that call, and Swing can make
     * it while a Compose layout pass is still active (for example while the project closes).
     */
    private val headerHost: JComponent = createHeaderHost()

    /** The sidebar composition, detached from the tab and hosted by [GitViewSidebarToolWindowController]. */
    private val sidebarHost: JComponent =
        composeHost(disposeOnRemove = false) { GitViewSidebarPane(viewModel = viewModel, actions = screenActions, userHome = userHome) }
    private val historyHost: JComponent = composeHost { GitViewHistoryPane(viewModel = viewModel, actions = screenActions) }
    private val filesHost: JComponent = composeHost(disposeOnRemove = false) {
        GitViewFilesPane(viewModel = viewModel, actions = screenActions)
    }

    private val hunksHost: JComponent = composeHost(disposeOnRemove = false) {
        GitViewHunksPane(viewModel = viewModel, actions = screenActions)
    }.apply {
        isVisible = false
    }

    private val filesSplitter = OnePixelSplitter(false, HUNK_SPLITTER_KEY, DEFAULT_HUNK_PROPORTION).apply {
        firstComponent = filesHost
        secondComponent = hunksHost
        setHonorComponentsMinimumSize(true)
    }

    private val commitHost: JComponent = composeHost(minimumHeight = COMMIT_PANEL_MIN_HEIGHT, disposeOnRemove = false) {
        GitViewCommitPane(viewModel = viewModel, actions = screenActions)
    }.apply { isVisible = false }

    private val commitSplitter = OnePixelSplitter(true, COMMIT_SPLITTER_KEY, DEFAULT_COMMIT_PROPORTION).apply {
        firstComponent = filesSplitter
        secondComponent = commitHost
        setHonorComponentsMinimumSize(true)
    }

    private val commitFilesHost: JComponent = composeHost(disposeOnRemove = false) {
        GitViewCommitFilesPane(viewModel = viewModel, actions = screenActions)
    }

    private val commitDetailHost: JComponent = composeHost(minimumHeight = COMMIT_DETAIL_MIN_HEIGHT, disposeOnRemove = false) {
        GitViewCommitDetailPane(viewModel = viewModel)
    }

    private val commitDetailSplitter = OnePixelSplitter(true, COMMIT_DETAIL_SPLITTER_KEY, DEFAULT_COMMIT_DETAIL_PROPORTION).apply {
        firstComponent = commitFilesHost
        secondComponent = commitDetailHost
        setHonorComponentsMinimumSize(true)
    }

    private val commitSelectionHost: JComponent = composeHost(disposeOnRemove = false) {
        GitViewCommitSelectionPane(viewModel = viewModel)
    }

    private val bottomCards = CardLayout()

    private var shownCard: String? = null

    /**
     * The bottom right area: the changes view while the Uncommitted changes row is selected with pending files, the
     * commit detail while one commit is selected, the multi-selection summary while a range is selected, and hidden
     * otherwise so the history takes the whole table area.
     */
    private val bottomHost: JComponent = object : JPanel(bottomCards) {
        override fun getPreferredSize(): Dimension {
            return JBUI.emptySize()
        }

        override fun getMinimumSize(): Dimension {
            return when (shownCard) {
                CHANGES_CARD -> commitSplitter.minimumSize
                COMMIT_DETAIL_CARD -> commitDetailSplitter.minimumSize
                COMMIT_SELECTION_CARD -> commitSelectionHost.minimumSize
                else -> JBUI.emptySize()
            }
        }
    }.apply {
        isOpaque = false
        isVisible = false
        add(commitSplitter, CHANGES_CARD)
        add(commitDetailSplitter, COMMIT_DETAIL_CARD)
        add(commitSelectionHost, COMMIT_SELECTION_CARD)
    }

    private val tableSplitter = OnePixelSplitter(true, TABLE_SPLITTER_KEY, DEFAULT_TABLE_PROPORTION).apply {
        firstComponent = historyHost
        secondComponent = bottomHost
    }

    private val root: JComponent = JPanel(BorderLayout()).apply {
        add(headerHost, BorderLayout.NORTH)
        add(tableSplitter, BorderLayout.CENTER)
    }

    val component: JComponent
        get() {
            return root
        }

    val sidebarComponent: JComponent
        get() {
            return sidebarHost
        }

    val preferredFocusedComponent: JComponent
        get() {
            return historyHost
        }

    /**
     * Wraps one Compose panel in a host that fills the available area. The host reports an empty preferred and minimum
     * size, so the splitter gives it the whole cell and the lazy lists inside never measure against unbounded height.
     */
    @OptIn(ExperimentalComposeUiApi::class)
    private fun composeHost(minimumHeight: Int? = null, disposeOnRemove: Boolean = true, content: @Composable () -> Unit): JComponent {
        val component = compose(
            config = {
                composePanels.add(this)
                isDisposeOnRemove = disposeOnRemove
            },
            content = content
        )
        val host = object : JPanel(BorderLayout()) {
            override fun getPreferredSize(): Dimension {
                return JBUI.emptySize()
            }

            override fun getMinimumSize(): Dimension {
                return if (minimumHeight != null) JBUI.size(0, minimumHeight) else JBUI.emptySize()
            }
        }
        host.isOpaque = false
        host.add(component, BorderLayout.CENTER)
        return host
    }

    private fun createHeaderHost(): JComponent {
        val initialHeight = JBUI.scale(INITIAL_HEADER_HEIGHT)
        val component = compose(
            config = {
                composePanels.add(this)
                // Swing may ask this panel for its preferred or minimum size during a layout pass. Specific values
                // make ComposeContainer.actualizeSize return without measuring content.
                preferredSize = Dimension(0, initialHeight)
                minimumSize = JBUI.emptySize()
            }
        ) {
            val density = LocalDensity.current.density
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .wrapContentHeight(align = Alignment.Top, unbounded = true)
            ) {
                // Measure the child inside the unbounded wrapper so onSizeChanged reports the natural content height
                // even when the host currently gives the wrapper less room.
                Box(
                    modifier = Modifier.onSizeChanged { size ->
                        onHeaderMeasured(
                            width = ceil(size.width / density).toInt(),
                            height = ceil(size.height / density).toInt()
                        )
                    }
                ) {
                    GitViewHeader(viewModel = viewModel, actions = screenActions)
                }
            }
        }
        return measuredSizeHost(initialHeight = initialHeight, content = component)
    }

    private fun onHeaderMeasured(width: Int, height: Int) {
        if (width == headerContentWidth && height == headerContentHeight) {
            return
        }
        LOG.debug("Visual Git header size changed from ${headerContentWidth}x$headerContentHeight to ${width}x$height")
        headerContentWidth = width
        headerContentHeight = height
        headerHost.preferredSize = Dimension(width, height)
        headerHost.revalidate()
        root.revalidate()
        root.repaint()
    }

    init {
        val connection = project.messageBus.connect(this)
        connection.subscribe(
            GitRepository.GIT_REPO_CHANGE,
            GitRepositoryChangeListener { changed ->
                if (changed.root.toNioPath() == repository.root) {
                    viewModel.requestRefresh(reason = "repository changed")
                }
            }
        )
        connection.subscribe(
            ChangeListListener.TOPIC,
            object : ChangeListListener {
                override fun changeListUpdateDone() {
                    viewModel.requestRefresh(reason = "change lists updated")
                }
            }
        )
        coroutineScope.launch(Dispatchers.EDT) {
            snapshotFlow { commitPanelVisible(state = viewModel.state.value) }
                .distinctUntilChanged()
                .collect { visible ->
                    LOG.debug("Visual Git commit panel visible=$visible")
                    commitHost.isVisible = visible
                    commitSplitter.revalidate()
                    commitSplitter.repaint()
                }
        }
        coroutineScope.launch(Dispatchers.EDT) {
            DiffyRebaseBackupPruneService.getInstance().prunedEvents.collect {
                viewModel.requestRefresh(reason = "rebase backups pruned")
            }
        }
        coroutineScope.launch(Dispatchers.EDT) {
            snapshotFlow { hunkPanelVisible(state = viewModel.state.value) }
                .distinctUntilChanged()
                .collect { visible ->
                    LOG.debug("Visual Git hunk panel visible=$visible")
                    hunksHost.isVisible = visible
                    filesSplitter.revalidate()
                    filesSplitter.repaint()
                }
        }
        coroutineScope.launch(Dispatchers.EDT) {
            snapshotFlow { bottomCardFor(state = viewModel.state.value) }
                .distinctUntilChanged()
                .collect { card ->
                    LOG.debug("Visual Git bottom area card=$card")
                    if (card == null) {
                        moveFocusOutOfChangesView()
                        shownCard = null
                        bottomHost.isVisible = false
                    } else {
                        shownCard = card
                        bottomCards.show(bottomHost, card)
                        bottomHost.isVisible = true
                    }
                    bottomHost.revalidate()
                    bottomHost.repaint()
                    tableSplitter.revalidate()
                    tableSplitter.repaint()
                }
        }
        val kiroStatus = DiffyKiroCliStatusService.getInstance()
        kiroStatus.isConfigured()
        kiroStatus.refreshLogin()
        coroutineScope.launch(Dispatchers.EDT) {
            combine(kiroStatus.status, kiroStatus.login) { status, login ->
                KiroCliMinimumVersion.isSupported(status = status) && login is KiroCliLoginStatus.LoggedIn
            }
                .distinctUntilChanged()
                .collect { available -> viewModel.setKiroCommitMessageAvailable(available = available) }
        }
        LOG.debug("Created the Visual Git layout")
        viewModel.refresh()
        viewModel.fetchOnOpen()
        val openRequests = DiffyGitViewEditorOpener.getInstance(project)
        if (openRequests.consumeCommitViewRequest()) {
            showCommitView()
        }
        if (openRequests.consumePushRequest()) {
            openPush()
        }
    }

    private fun bottomCardFor(state: GitViewUiState): String? {
        if (!bottomAreaVisible(state = state)) {
            return null
        }
        return when {
            changesViewVisible(state = state) -> CHANGES_CARD
            multiCommitSelectionVisible(state = state) -> COMMIT_SELECTION_CARD
            commitDetailVisible(state = state) -> COMMIT_DETAIL_CARD
            else -> null
        }
    }

    /** Keeps the keyboard focus from staying on a component of the hidden changes or commit detail view. */
    private fun moveFocusOutOfChangesView() {
        val owner = KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner ?: return
        if (SwingUtilities.isDescendingFrom(owner, commitSplitter) || SwingUtilities.isDescendingFrom(owner, commitDetailSplitter)) {
            IdeFocusManager.getInstance(project).requestFocus(historyHost, true)
        }
    }

    fun reload() {
        viewModel.refresh()
    }

    /** Shows the commit view for a request from outside Visual Git, such as the orange bar of a pull request work tree. */
    fun showCommitView() {
        viewModel.showCommitView()
    }

    /**
     * Opens the native Push dialog for a request from outside Visual Git. The first refresh loads the refs, so the
     * dialog opens once [GitViewUiState.loading] is false; a failed refresh also clears it, and the dialog then
     * reports that no remote is available.
     */
    fun openPush() {
        coroutineScope.launch(Dispatchers.EDT) {
            snapshotFlow { !viewModel.state.value.loading }.first { loaded -> loaded }
            openPushDialog()
        }
    }

    /** Starts the coalesced background fetch for an open/focus event. */
    fun fetchOnOpen() {
        viewModel.fetchOnOpen()
    }

    /** Tells the pane whether its tab is the visible one. A hidden pane defers its refreshes. */
    fun setTabSelected(selected: Boolean) {
        if (!selected) {
            viewModel.setTabSelected(selected = false)
            return
        }
        // A stale view refreshes at once; otherwise refresh anyway, because worktrees added in a terminal do not
        // always raise a git4idea repository event.
        val wasStale = viewModel.state.value.isStale
        viewModel.setTabSelected(selected = true)
        // A login made in a terminal shows "Generate commit message with Kiro"; the service throttles the check.
        DiffyKiroCliStatusService.getInstance().refreshLogin()
        if (!wasStale) {
            viewModel.requestRefresh(reason = "tab selected")
        }
    }

    private fun readOperationState(): GitOperationState {
        val gitRepository = GitRepositoryManager.getInstance(project).repositories
            .firstOrNull { candidate -> candidate.root.toNioPath() == repository.root } ?: return GitOperationState.NONE
        return when (gitRepository.state) {
            Repository.State.REBASING -> GitOperationState.REBASING
            Repository.State.MERGING -> GitOperationState.MERGING
            Repository.State.GRAFTING -> GitOperationState.CHERRY_PICKING
            Repository.State.REVERTING -> GitOperationState.REVERTING
            else -> GitOperationState.NONE
        }
    }

    private fun openFile(path: String) {
        LOG.info("User opened a pending file from Visual Git")
        val virtualFile = LocalFileSystem.getInstance().findFileByNioFile(repository.root.resolve(path)) ?: return
        OpenFileDescriptor(project, virtualFile).navigate(true)
    }

    /**
     * Removes every linked work tree of this repository after one confirmation. The main work tree is kept; the work
     * tree of this window is removed last and its window closes. Work trees with uncommitted changes are listed in
     * the confirmation warning.
     */
    private fun cleanupWorktrees() {
        if (project.isDisposed) {
            LOG.info("Cannot clean up work trees: the project is disposed")
            return
        }
        val state = viewModel.state.value
        if (state.pruneInProgress || state.worktreeAttachInProgress || state.worktreeDetachInProgress) {
            LOG.info("Cannot clean up work trees: another work tree operation is running")
            showCleanupNotification(
                message = DiffyBundle.message("gitView.worktree.cleanup.busy"),
                type = NotificationType.WARNING
            )
            return
        }
        val targets = cleanupWorktreeTargets(state = state)
        LOG.info("User chose Cleanup All Work Trees in Visual Git: worktrees=${targets.size}")
        worktreeCleanupLauncher.start(targets = targets)
    }

    private fun showCleanupNotification(message: String, type: NotificationType) {
        NotificationGroupManager.getInstance()
            .getNotificationGroup(NOTIFICATION_GROUP_ID)
            .createNotification(
                title = DiffyBundle.message("gitView.worktree.cleanup.notification.title"),
                content = message,
                type = type
            ).notify(project)
    }

    private fun showWorktreeRemovalNotification(message: String, type: NotificationType) {
        NotificationGroupManager.getInstance()
            .getNotificationGroup(NOTIFICATION_GROUP_ID)
            .createNotification(
                title = "",
                content = message,
                type = type
            ).notify(project)
    }

    /** Opens an existing checkout or worktree directory in the operating system file manager. */
    private fun openWorktreeDirectory(path: Path) {
        if (!RevealFileAction.isDirectoryOpenSupported()) {
            LOG.info("Cannot open a worktree directory: the system file manager is not supported")
            return
        }
        if (!Files.isDirectory(path)) {
            LOG.info("Cannot open a worktree directory: it no longer exists")
            return
        }
        LOG.info("User opened a Visual Git worktree directory in the system file manager")
        RevealFileAction.openDirectory(path)
    }

    /** Starts the shared PR work tree removal for a Visual Git sidebar row. */
    private fun removePullRequestWorktree(node: LocalWorktreeNode) {
        if (project.isDisposed) {
            LOG.info("Cannot remove a Visual Git PR work tree: the project is disposed")
            return
        }
        val state = viewModel.state.value
        if (!pullRequestWorktreeRemovalEnabled(state = state)) {
            LOG.info("Remove PR Work Tree was requested in Visual Git while another operation runs")
            showWorktreeRemovalNotification(
                message = DiffyBundle.message("worktree.removePullRequest.busy"),
                type = NotificationType.WARNING
            )
            return
        }
        val prNumber = node.location.pullRequestId ?: return
        LOG.info("User chose Remove PR Work Tree in Visual Git: pr=$prNumber")
        pullRequestWorktreeRemovalLauncher.remove(
            sourceCheckoutRoot = removalSourceCheckoutRoot(state = state, repositoryRoot = repository.root),
            worktreePath = node.location.path,
            prNumber = prNumber,
            confirmation = RemovalConfirmation.ALWAYS,
            onFinished = {
                viewModel.refresh()
                refreshWorkingTree()
            }
        )
    }

    /** Saves the affected documents, asks for confirmation, then discards the checked files through the view model. */
    private fun confirmDiscard(paths: List<String>, skippedNewFiles: Int) {
        if (paths.isEmpty()) {
            LOG.info("Discard was requested in the Visual Git without files")
            return
        }
        val state = viewModel.state.value
        val pathsToSave = (paths + state.statusEntries.filter { entry -> entry.path in paths }.mapNotNull { entry -> entry.originalPath }).distinct()
        savePendingDocuments(paths = pathsToSave)
        if (GitViewPendingFileDialogs.confirmDiscard(project = project, paths = paths, skippedNewFiles = skippedNewFiles)) {
            viewModel.discardChanges(paths = paths)
        }
    }

    /** Saves the documents of [paths] before a hunk action reads or writes the file. Runs on the EDT. */
    private fun savePendingDocuments(paths: List<String>) {
        val documentManager = FileDocumentManager.getInstance()
        // Compose click callbacks run on the EDT without write intent, which FileDocumentManager.saveDocument requires.
        WriteIntentReadAction.run {
            for (path in paths) {
                val file = LocalFileSystem.getInstance().findFileByNioFile(repository.root.resolve(path)) ?: continue
                documentManager.getCachedDocument(file)?.let { document -> documentManager.saveDocument(document) }
            }
        }
    }

    /** Saves the file, then stages one hunk through the view model. */
    private fun stageHunk(path: String, hunk: GitDiffHunk) {
        val originalPath = viewModel.state.value.statusEntries.firstOrNull { entry -> entry.path == path }?.originalPath
        savePendingDocuments(paths = listOfNotNull(path, originalPath))
        viewModel.stageHunk(path = path, hunk = hunk)
    }

    /** Saves the file, then unstages one hunk through the view model. */
    private fun unstageHunk(path: String, hunk: GitDiffHunk) {
        val originalPath = viewModel.state.value.statusEntries.firstOrNull { entry -> entry.path == path }?.originalPath
        savePendingDocuments(paths = listOfNotNull(path, originalPath))
        viewModel.unstageHunk(path = path, hunk = hunk)
    }

    /** Saves the file, asks for confirmation, then discards the hunk's working tree lines through the view model. */
    private fun confirmDiscardHunk(path: String, hunk: GitDiffHunk) {
        val state = viewModel.state.value
        val originalPath = state.statusEntries.firstOrNull { entry -> entry.path == path }?.originalPath
        savePendingDocuments(paths = listOfNotNull(path, originalPath))
        val range = hunkTitleRange(hunk = hunk)
        val loaded = state.fileHunks as? FileHunksState.Loaded
        val number = loaded?.unstaged?.hunks?.indexOf(hunk)?.takeIf { index -> index >= 0 }?.plus(1) ?: 1
        val title = DiffyBundle.message("gitView.hunks.title", number, range.first, range.last)
        if (GitViewPendingFileDialogs.confirmDiscardHunk(project = project, path = path, title = title)) {
            viewModel.discardHunk(path = path, hunk = hunk)
        }
    }

    /**
     * Discards one hunk from the working tree file by editing its document in an undoable write command and saving it.
     * Called off the EDT. The document edit keeps the IDE's line separators and encoding; the hunk is re-checked against
     * the document, so a changed file returns [HunkWriteOutcome.Changed] without writing.
     */
    private suspend fun discardHunkInDocument(path: String, hunk: GitDiffHunk): GitViewResult<HunkWriteOutcome> {
        return try {
            val root = repository.root.toAbsolutePath().normalize()
            val target = try {
                root.resolve(path).normalize()
            } catch (exception: Exception) {
                LOG.warn("Discard hunk received an invalid path", exception)
                return GitViewResult.Failure(message = "Invalid path")
            }
            if (!target.startsWith(root) || Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS)) {
                LOG.warn("Discard hunk refused a path outside the repository or a directory")
                return GitViewResult.Failure(message = "Refused unsafe path")
            }
            val file = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(target)
            if (file == null || !file.isValid || file.isDirectory || file.fileType.isBinary) {
                LOG.info("Discard hunk is not supported for the selected file")
                return GitViewResult.Failure(message = hunkMessages.notSupported())
            }
            withContext(Dispatchers.EDT) { editHunkDocument(file = file, hunk = hunk) }
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            LOG.warn("Discarding a hunk in the Visual Git failed", exception)
            GitViewResult.Failure(message = exception.message.orEmpty())
        }
    }

    private fun editHunkDocument(file: VirtualFile, hunk: GitDiffHunk): GitViewResult<HunkWriteOutcome> {
        return try {
            val documentManager = FileDocumentManager.getInstance()
            val document = documentManager.getDocument(file)
            if (document == null) {
                LOG.info("Discard hunk could not get a document for the selected file")
                return GitViewResult.Failure(message = hunkMessages.notSupported())
            }
            val charset = file.charset
            val edit = hunkDiscardEdit(text = document.immutableCharSequence, hunk = hunk) { raw ->
                String(raw.toByteArray(Charsets.ISO_8859_1), charset)
            }
            if (edit == null) {
                LOG.info("Discard hunk found changed lines in the selected file")
                return GitViewResult.Success(value = HunkWriteOutcome.Changed)
            }
            WriteCommandAction.runWriteCommandAction(
                project,
                DiffyBundle.message("gitView.hunks.discard.command"),
                null,
                Runnable { document.replaceString(edit.startOffset, edit.endOffset, edit.replacement) }
            )
            WriteIntentReadAction.run { documentManager.saveDocument(document) }
            GitViewResult.Success(value = HunkWriteOutcome.Applied)
        } catch (exception: Exception) {
            LOG.warn("Discarding a hunk in the Visual Git failed", exception)
            GitViewResult.Failure(message = exception.message.orEmpty())
        }
    }

    /** Asks for confirmation, then removes the checked new files through the view model. */
    private fun confirmRemove(paths: List<String>, keptFiles: Int) {
        if (paths.isEmpty()) {
            LOG.info("Delete was requested in the Visual Git without files")
            return
        }
        if (GitViewPendingFileDialogs.confirmRemove(project = project, paths = paths, keptFiles = keptFiles)) {
            viewModel.removeNewFiles(paths = paths)
        }
    }

    /**
     * Deletes new files through the VFS so Local History keeps a copy. Paths are relative to the repository root;
     * traversal outside the root and directories are refused. A missing file is already deleted. Called off the EDT.
     */
    private suspend fun deleteNewFiles(paths: List<String>): Map<String, String> {
        val root = repository.root.toAbsolutePath().normalize()
        val failures = mutableMapOf<String, String>()
        for (relativePath in paths) {
            val target = try {
                root.resolve(relativePath).normalize()
            } catch (exception: Exception) {
                failures[relativePath] = "Invalid path"
                continue
            }
            if (!target.startsWith(root) || Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS)) {
                failures[relativePath] = "Refused unsafe path"
                continue
            }
            val file = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(target) ?: continue
            try {
                edtWriteAction { file.delete(this@GitViewRepositoryPane) }
            } catch (exception: IOException) {
                LOG.debug("Could not delete a new Visual Git file: ${exception.javaClass.simpleName}")
                failures[relativePath] = exception.message ?: "I/O error"
            }
        }
        return failures
    }

    private fun showDiff(path: String) {
        LOG.info("User double-clicked a pending file in Visual Git to open its diff")
        val opened = GitViewChangeDiffOpener.open(
            project = project,
            root = repository.root,
            entries = viewModel.state.value.statusEntries,
            selectedPath = path
        )
        if (!opened) {
            LOG.info("The IDE has no diff for the pending file, opening the file instead")
            openFile(path = path)
        }
    }

    private fun showCommitDiff(path: String) {
        LOG.info("User opened the diff of a commit file in Visual Git")
        val state = viewModel.state.value
        val commit = selectedCommit(state = state) ?: return
        val detail = state.commitDetail as? CommitDetailState.Loaded ?: return
        val opened = GitViewCommitDiffOpener.open(
            project = project,
            root = repository.root,
            commit = commit,
            files = detail.detail.files,
            selectedPath = path
        )
        if (!opened) {
            LOG.info("The commit file has no diff to show")
        }
    }

    /** Pulls the current branch directly when the target is clear, otherwise opens the IntelliJ Pull dialog. */
    private fun onPullClicked() {
        val state = viewModel.state.value
        when (val decision = pullDecision(state = state)) {
            is GitViewPullDecision.Pull -> {
                LOG.info(
                    "User clicked Pull in the Visual Git: pulling the current branch directly, " +
                        "tracked=${decision.target.tracked}"
                )
                viewModel.pull(target = decision.target)
            }
            is GitViewPullDecision.AskUser -> {
                openPlatformPullDialog(reason = decision.reason)
            }
            GitViewPullDecision.Busy -> {
                LOG.info("User clicked Pull in the Visual Git while a push or pull runs")
            }
        }
    }

    /** Opens the platform Pull dialog, after refreshing Git4Idea's cached refs so its default branch is not stale. */
    private fun openPlatformPullDialog(reason: GitViewPullAskReason) {
        LOG.info("User clicked Pull in the Visual Git: opening the Pull dialog, reason=$reason")
        if (GitViewPlatformAction.PULL !in platformActions.available) {
            platformActions.invoke(GitViewPlatformAction.PULL)
            return
        }
        coroutineScope.launch {
            refreshRepositoryAfterFetch()
            withContext(Dispatchers.EDT) {
                if (!project.isDisposed) {
                    platformActions.invoke(GitViewPlatformAction.PULL)
                }
            }
        }
    }

    /** Opens the native Push dialog with the data of the last refresh and runs the confirmed request. */
    private fun openPushDialog() {
        val state = viewModel.state.value
        val plan = pushPlan(refs = state.refs, remoteNames = state.remoteNames)
        if (plan == null) {
            LOG.info("User clicked Push in the Visual Git but no remote is available")
            return
        }
        LOG.info(
            "User clicked Push in the Visual Git: remote=${plan.remote}, branches=${plan.rows.size}, " +
                "preselected=${plan.rows.count { row -> row.selectedByDefault }}"
        )
        val displayUrls = state.remotePushUrls.mapValues { (_, url) -> remoteUrlForDisplay(url = url) }
        val dialog = GitViewPushDialog(
            project = project,
            refs = state.refs,
            remoteNames = state.remoteNames,
            remoteUrls = displayUrls,
            initialPlan = plan
        )
        val request = dialog.showAndGetRequest() ?: return
        viewModel.push(request = request)
    }

    /** Opens the Diffy New Branch dialog for HEAD (toolbar) or for [startRef] (right-click), then runs the confirmed request. */
    private fun openNewBranchDialog(startRef: GitRefEntry?) {
        val state = viewModel.state.value
        if (state.branchCreationInProgress) {
            LOG.info("New Branch was requested while another branch creation runs")
            return
        }
        if (!branchCreationAvailable(state = state)) {
            LOG.info(
                "New Branch was requested while unavailable: operation=${state.operationState}, " +
                    "hasHead=${state.branchInfo?.headHash != null}, initial=${state.branchInfo?.isInitial}"
            )
            return
        }
        LOG.info("User opened the New Branch dialog in the Visual Git: fromBranch=${startRef != null}")
        val head = branchHeadContext(state = state)
        val dialog = GitViewNewBranchDialog(
            project = project,
            head = head,
            refs = state.refs,
            commits = state.commits,
            initialStart = startRef
        )
        val request = dialog.showAndGetRequest() ?: return
        viewModel.createBranch(request = request)
    }

    /** Opens the Diffy Rename Branch dialog for [ref], then runs the confirmed local and optional remote rename. */
    private fun openRenameBranchDialog(ref: GitRefEntry) {
        val state = viewModel.state.value
        if (!localBranchRenameEnabled(ref = ref, state = state)) {
            LOG.info(
                "Rename Branch was requested while unavailable: operation=${state.operationState}, " +
                    "branchRenameInProgress=${state.branchRenameInProgress}, isHead=${ref.isHead}"
            )
            return
        }
        val remoteSource = renameRemoteSource(ref = ref, refs = state.refs)
        LOG.info(
            "User opened the Rename Branch dialog in the Visual Git: " +
                "isHead=${ref.isHead}, hasRemote=${remoteSource != null}"
        )
        val existingLocalNames = state.refs
            .filter { candidate -> candidate.kind == GitRefKind.LOCAL }
            .map { candidate -> candidate.shortName }
            .toSet()
        val dialog = GitViewRenameBranchDialog(
            project = project,
            ref = ref,
            existingLocalNames = existingLocalNames,
            remoteBranchNames = remoteBranchNames(refs = state.refs),
            remoteSource = remoteSource,
            remoteBranchesOnSource = remoteSource
                ?.let { source -> remoteBranchNamesOn(remote = source.remote, refs = state.refs) }
                .orEmpty(),
            caseSensitiveFileSystem = SystemInfo.isFileSystemCaseSensitive,
            pullRequestCheck = {
                remoteSource
                    ?.let { source -> viewModel.renamePullRequestCheck(source = source) }
                    ?: RenamePullRequestCheck.NotApplicable
            }
        )
        val request = dialog.showAndGetRequest() ?: return
        viewModel.renameBranch(request = request)
    }

    /** Opens the Diffy Create Tag dialog for the captured commit or local-branch target, then runs the confirmed request. */
    private fun openSquashDialog() {
        val availability = squashAvailability(state = viewModel.state.value)
        if (availability !is SquashAvailability.Ready) {
            LOG.info("Squash was requested in the Visual Git while unavailable: ${availability.javaClass.simpleName}")
            return
        }
        val plan = availability.plan
        LOG.info(
            "User opened the Squash dialog in the Visual Git: count=${plan.commits.size}, " +
                "descendants=${plan.descendants.size}"
        )
        val dialog = GitViewSquashDialog(
            project = project,
            plan = plan,
            prepare = { viewModel.prepareSquash(plan = plan) }
        )
        val request = dialog.showAndGetRequest() ?: return
        viewModel.squashCommits(request = request)
    }

    /** Confirms Undo squash, then asks the view model to restore the previous branch tip, tags and remote. */
    private fun confirmUndoSquash() {
        val undo = viewModel.state.value.squashUndo
        if (undo == null) {
            LOG.info("Undo squash was clicked in the Visual Git without an available squash")
            return
        }
        LOG.info(
            "User clicked Undo squash in the Visual Git: tags=${undo.movedTags.size}, " +
                "remote=${undo.pushedTo != null}"
        )
        val remote = undo.pushedTo
        val message = if (remote != null) {
            DiffyBundle.message(
                "gitView.squash.undo.confirm.messageWithRemote",
                undo.branch,
                remote.label
            )
        } else {
            DiffyBundle.message("gitView.squash.undo.confirm.message", undo.branch)
        }
        val confirmed = MessageDialogBuilder.yesNo(
            title = DiffyBundle.message("gitView.squash.undo.confirm.title"),
            message = message
        ).ask(project)
        if (!confirmed) {
            LOG.info("User cancelled Undo squash in the Visual Git")
            return
        }
        LOG.info("User confirmed Undo squash in the Visual Git")
        viewModel.undoSquash()
    }

    private fun openCreateTagDialog(target: GitTagTarget) {
        val state = viewModel.state.value
        if (!tagCreationAvailable(state = state)) {
            LOG.info(
                "Create Tag was requested while unavailable: operation=${state.operationState}, " +
                    "tagCreationInProgress=${state.tagCreationInProgress}"
            )
            return
        }
        val currentHead = state.refs.firstOrNull { ref -> ref.kind == GitRefKind.LOCAL && ref.isHead }
        val remote = pushRemote(remoteNames = state.remoteNames, currentUpstreamRemote = currentHead?.upstreamRemote)
        LOG.info(
            "User opened the Create Tag dialog in the Visual Git: targetKind=${target.kind}, " +
                "targetHash=${target.commitHash}, hasRemote=${remote != null}"
        )
        val dialog = GitViewCreateTagDialog(
            project = project,
            target = target,
            existingTagNames = localTagNames(refs = state.refs),
            remote = remote,
            pushInProgress = state.pushInProgress
        )
        val request = dialog.showAndGetRequest() ?: return
        viewModel.createTag(request = request)
    }

    /** Opens the Diffy Stash dialog for the checked files, then runs the confirmed request. */
    private fun openStashDialog() {
        val state = viewModel.state.value
        if (!stashAvailable(state = state)) {
            LOG.info("Stash was requested in the Visual Git while unavailable")
            return
        }
        val paths = stashPaths(state = state)
        val fileCount = pendingFileSelection(state = state).stashable.size
        LOG.info("User opened the Stash dialog in the Visual Git: count=$fileCount")
        val dialog = GitViewStashDialog(project = project, paths = paths, fileCount = fileCount)
        val request = dialog.showAndGetRequest() ?: return
        viewModel.createStash(request = request)
    }

    /** Opens the commit author dialog, then writes or removes this repository's author config. */
    private fun openCommitAuthorDialog() {
        val state = viewModel.state.value
        if (!commitAuthorSettingsAvailable(state = state)) {
            LOG.info("The commit author dialog was requested in the Visual Git while unavailable")
            return
        }
        LOG.info(
            "User opened the commit author dialog in the Visual Git: " +
                "override=${state.commitAuthor?.repositoryOverride == true}"
        )
        val dialog = GitViewCommitAuthorDialog(project = project, loadSettings = viewModel::loadCommitAuthorSettings)
        val request = dialog.showAndGetRequest() ?: return
        viewModel.updateCommitAuthor(request = request)
    }

    /**
     * Handles a local branch checkout request (double click or Checkout in a context menu): checkout when free, a
     * no-op for the current branch, or a lock warning.
     */
    private fun checkoutLocalBranch(ref: GitRefEntry, trigger: LocalBranchCheckoutTrigger) {
        if (project.isDisposed) {
            LOG.info("Cannot check out a Visual Git branch: the project is disposed")
            return
        }
        val state = viewModel.state.value
        if (localBranchCheckoutBlockedByOperation(state = state)) {
            LOG.info(
                "Visual Git local branch checkout ignored while an operation is in progress: " +
                    "operation=${state.operationState}, trigger=$trigger"
            )
            return
        }
        when (val decision = branchCheckoutDecision(ref = ref, states = state.branchWorktreeStates)) {
            is BranchCheckoutDecision.Checkout -> {
                LOG.info("User requested a local branch checkout in the Visual Git: trigger=$trigger")
                viewModel.checkoutBranch(branchName = decision.branchName)
            }
            BranchCheckoutDecision.AlreadyCheckedOutHere -> {
                LOG.debug(
                    "Visual Git local branch checkout ignored: the branch is already checked out here, " +
                        "trigger=$trigger"
                )
            }
            is BranchCheckoutDecision.LockedByOtherWorktree -> {
                LOG.info(
                    "Visual Git local branch checkout blocked by another worktree: " +
                        "worktrees=${decision.worktrees.size}, trigger=$trigger"
                )
                GitViewBranchCheckoutDialog.showLocked(
                    project = project,
                    branchName = decision.branchName,
                    locations = decision.worktrees
                )
            }
        }
    }

    /**
     * Handles Checkout on a remote branch: switch to an existing same-named local branch when there is one, otherwise
     * create a local branch from the remote-tracking ref and check it out.
     */
    private fun checkoutRemoteBranch(ref: GitRefEntry) {
        if (project.isDisposed) {
            LOG.info("Cannot check out a remote Visual Git branch: the project is disposed")
            return
        }
        if (ref.kind != GitRefKind.REMOTE || ref.remote == null || isRemoteHead(ref = ref)) {
            LOG.info("Checkout was requested for a Visual Git entry that is not a remote branch")
            return
        }
        val branchName = remoteBranchName(ref = ref)
        val local = viewModel.state.value.refs.firstOrNull { candidate ->
            candidate.kind == GitRefKind.LOCAL && candidate.shortName == branchName
        }
        if (local != null) {
            LOG.info("User chose Checkout on a remote branch that has a local branch")
            checkoutLocalBranch(ref = local, trigger = LocalBranchCheckoutTrigger.REMOTE_BRANCH_MENU)
            return
        }
        LOG.info("User chose Checkout on a remote branch in the Visual Git")
        viewModel.checkoutRemoteBranch(remote = ref.remote, branch = branchName)
    }

    private fun branchHeadContext(state: GitViewUiState): BranchHeadContext {
        val info = state.branchInfo
        val headCommit = info?.headHash?.let { hash -> state.commits.firstOrNull { commit -> commit.hash == hash } }
        return BranchHeadContext(
            branchName = info?.head,
            headHash = info?.headHash,
            shortHash = headCommit?.shortHash ?: info?.headHash?.take(GitLogCommit.SHORT_HASH_LENGTH),
            subject = headCommit?.subject,
            isDetached = info?.isDetached == true
        )
    }

    /** Reads whether [ref] is merged, asks for confirmation, then deletes it (and its remote branch when chosen) through the view model. */
    private fun confirmDeleteBranch(ref: GitRefEntry) {
        val state = viewModel.state.value
        if (!branchDeletable(ref = ref, worktrees = state.worktrees)) {
            LOG.info("Delete Branch was requested for a branch that cannot be deleted")
            return
        }
        // Captured now: after `git branch -d` the branch's upstream config is gone.
        val remoteBranch = remoteBranchToDelete(ref = ref, refs = state.refs)
        val pruneFirst = needsWorktreePrune(ref = ref, worktrees = state.worktrees)
        val mergeTarget = mergeCheckTarget(ref = ref, refs = state.refs)
        LOG.info("User chose Delete Branch in the Visual Git sidebar: hasRemoteBranch=${remoteBranch != null}, pruneFirst=$pruneFirst")
        coroutineScope.launch {
            val mergeState = dataSource.loadBranchMergeState(branch = ref.shortName, target = mergeTarget)
            LOG.debug("Visual Git branch merge state: $mergeState")
            ApplicationManager.getApplication().invokeLater {
                showDeleteBranchDialog(ref = ref, remoteBranch = remoteBranch, pruneFirst = pruneFirst, mergeState = mergeState)
            }
        }
    }

    /** Asks for confirmation, then deletes the remote branch through the view model. Local branches are untouched. */
    private fun confirmDeleteRemoteBranch(ref: GitRefEntry) {
        if (viewModel.state.value.remoteBranchDeletionInProgress) {
            LOG.info("Delete remote branch was requested while another remote deletion runs")
            return
        }
        if (ref.kind != GitRefKind.REMOTE || ref.remote == null || isRemoteHead(ref = ref)) {
            LOG.info("Delete remote branch was requested for a Visual Git entry that is not a remote branch")
            return
        }
        val target = RemoteBranchTarget(remote = ref.remote, branch = remoteBranchName(ref = ref))
        LOG.info("User chose Delete Remote Branch in the Visual Git: remote=${target.remote}")
        val confirmed = MessageDialogBuilder.yesNo(
            title = DiffyBundle.message("gitView.remoteBranch.delete.dialog.title"),
            message = DiffyBundle.message("gitView.remoteBranch.delete.confirm", target.label, target.remote)
        )
            .yesText(DiffyBundle.message("gitView.sidebar.remoteBranch.delete"))
            .noText(Messages.getCancelButton())
            .asWarning()
            .ask(project)
        if (!confirmed) {
            LOG.info("User cancelled the Delete Remote Branch dialog in the Visual Git")
            return
        }
        viewModel.deleteRemoteBranch(target = target)
    }

    /**
     * Compares a branch tip or a commit with the main branch. The result opens in the Branch Comparison tool window,
     * which shows the files on the left and the first file's diff in the editor.
     */
    private fun compareWithMain(target: CompareWithMainTarget, mode: CompareWithMainMode) {
        LOG.info("User chose Compare with main in Visual Git: kind=${target.kind}, mode=$mode")
        coroutineScope.launch {
            branchComparisonRunner.compare(target = target, mode = mode)
        }
    }

    /**
     * Opens the existing new-pull-request form for the repository of this pane with the right-clicked local or remote
     * branch as the source. The title and description start from that branch's tip commit, as they do from the current
     * checkout. A remote branch uses its remote-tracking ref, so the prefill is not read from a same-named local branch.
     */
    private fun openCreatePullRequest(ref: GitRefEntry) {
        val workspace = repository.workspace
        val repoSlug = repository.repoSlug
        val organizationUrl = configurationService.organizationUrlOrNull()
        if (workspace == null || repoSlug == null || organizationUrl == null) {
            LOG.info(
                "Create Pull Request was requested in the Visual Git without a Bitbucket repository or organization"
            )
            return
        }
        val repositoryWebUrl = BitbucketRepositoryUrls.repositoryWebUrlForWorkspace(workspace = workspace, repoSlug = repoSlug)
        if (repositoryWebUrl == null) {
            LOG.info("Create Pull Request was requested in the Visual Git with an invalid repository URL")
            return
        }
        val remote = ref.kind == GitRefKind.REMOTE
        if (remote && ref.remote != repository.remoteName) {
            LOG.info("Create Pull Request was requested for a remote that is not the repository's Bitbucket remote")
            return
        }
        val branchName = if (remote) remoteBranchName(ref = ref) else ref.shortName
        val commitRef = if (remote) ref.fullName else ref.shortName
        val currentLocalBranch = viewModel.state.value.branchInfo
            ?.takeIf { info -> !info.isDetached }
            ?.head
        LOG.info("User opened Create Pull Request from the Visual Git: remote=$remote")
        coroutineScope.launch {
            val lastCommit = withContext(Dispatchers.IO) {
                LastCommitMessageReader.readLastCommitMessageForBranch(worktreePath = repository.root, branchName = commitRef)
            }
            val prefill = lastCommit?.let { message -> CommitMessageParser.parse(rawMessage = message) }
            ApplicationManager.getApplication().invokeLater {
                if (project.isDisposed) {
                    return@invokeLater
                }
                project.service<DiffyNewPullRequestEditorOpener>().open(
                    NewPullRequestContext(
                        organizationUrl = organizationUrl,
                        workspace = workspace,
                        repositorySlug = repoSlug,
                        repositoryWebUrl = repositoryWebUrl,
                        currentLocalBranch = currentLocalBranch,
                        prefilledTitle = prefill?.title.orEmpty(),
                        prefilledDescription = prefill?.description.orEmpty(),
                        worktreePath = repository.root.toString(),
                        initialSourceBranch = branchName
                    )
                )
            }
        }
    }

    /** Asks for confirmation, then deletes the tag locally and on the remote through the view model. */
    private fun confirmDeleteTag(ref: GitRefEntry) {
        val state = viewModel.state.value
        val remote = pushRemote(remoteNames = state.remoteNames, currentUpstreamRemote = null)
        LOG.info("User chose Delete Tag in the Visual Git sidebar: hasRemote=${remote != null}")
        val message = if (remote == null) {
            DiffyBundle.message("gitView.tag.delete.confirm.localOnly", ref.shortName)
        } else {
            DiffyBundle.message("gitView.tag.delete.confirm", ref.shortName, remote)
        }
        val confirmed = MessageDialogBuilder.yesNo(title = DiffyBundle.message("gitView.tag.delete.dialog.title"), message = message)
            .yesText(DiffyBundle.message("gitView.sidebar.tag.delete"))
            .noText(Messages.getCancelButton())
            .asWarning()
            .ask(project)
        if (!confirmed) {
            LOG.info("User cancelled the Delete Tag dialog in the Visual Git")
            return
        }
        viewModel.deleteTag(request = TagDeletionRequest(name = ref.shortName, remote = remote))
    }

    private fun showDeleteBranchDialog(ref: GitRefEntry, remoteBranch: RemoteBranchTarget?, pruneFirst: Boolean, mergeState: BranchMergeState) {
        val dialog = GitViewDeleteBranchDialog(project = project, branchName = ref.shortName, remoteBranch = remoteBranch, mergeState = mergeState)
        val choice = dialog.showAndGetChoice() ?: return
        viewModel.deleteBranch(
            request = BranchDeletionRequest(
                branchName = ref.shortName,
                force = choice.force,
                remoteBranch = remoteBranch.takeIf { choice.deleteRemote },
                pruneWorktreesFirst = pruneFirst
            )
        )
    }

    /** Asks for confirmation, then applies the stash and optionally deletes it through the view model. */
    private fun confirmApplyStash(stash: GitStashEntry) {
        if (viewModel.state.value.stashApplyInProgress) {
            LOG.info("Apply Stash was requested while another apply runs")
            return
        }
        val operation = readOperationState()
        LOG.info("User clicked a stash in the Visual Git sidebar: selector=${stash.selector}, operationState=$operation")
        val message = stashDisplayMessage(entry = stash)
        val dialog = GitViewApplyStashDialog(project = project, stashMessage = message, operationState = operation)
        val choice = dialog.showAndGetChoice() ?: return
        viewModel.applyStash(
            request = StashApplyRequest(
                selector = stash.selector,
                hash = stash.hash,
                message = message,
                deleteAfterApplying = choice.deleteAfterApplying
            )
        )
    }

    /**
     * Confirms "Rollback to this backup" (double-click or the context menu) and hands the request to the view model.
     * The view model repeats every availability check before it touches git.
     */
    private fun confirmRollbackToRebaseBackup(entry: RebaseBackupEntry, trigger: String) {
        if (viewModel.state.value.rebaseBackupRollbackInProgress) {
            LOG.info("Rollback to a rebase backup ignored: another rollback runs ($trigger)")
            return
        }
        viewModel.selectRebaseBackup(entry = entry)
        val availability = rebaseBackupRollbackAvailability(
            state = viewModel.state.value,
            entry = entry,
            operationState = readOperationState()
        )
        LOG.info("User asked to roll back to a rebase backup ($trigger): pr=${entry.pullRequestId}, availability=$availability")
        if (availability != RebaseBackupRollbackAvailability.AVAILABLE) {
            viewModel.showRebaseBackupUnavailable(entry = entry, availability = availability)
            return
        }
        val branch = viewModel.state.value.branchInfo?.head
            ?: DiffyBundle.message("gitView.rebaseBackup.rollback.dialog.detached")
        val date = GitViewDateFormatter().format(
            instant = entry.createdAt,
            now = Clock.System.now(),
            timeZone = TimeZone.currentSystemDefault()
        )
        val messageKey = if (entry.wipRef == null) {
            "gitView.rebaseBackup.rollback.dialog.message"
        } else {
            "gitView.rebaseBackup.rollback.dialog.messageWithWip"
        }
        val message = DiffyBundle.message(
            messageKey,
            branch,
            entry.headHash.take(GitLogCommit.SHORT_HASH_LENGTH),
            date
        )
        val confirmed = MessageDialogBuilder.yesNo(
            title = DiffyBundle.message("gitView.rebaseBackup.rollback.dialog.title"),
            message = message
        )
            .yesText(DiffyBundle.message("gitView.rebaseBackup.rollback.dialog.confirm"))
            .noText(Messages.getCancelButton())
            .asWarning()
            .ask(project)
        if (!confirmed) {
            LOG.info("User cancelled the rollback to a rebase backup: pr=${entry.pullRequestId}")
            return
        }
        // Saving unsaved editors turns them into tracked changes, which the view model refuses: rollback needs a clean tree.
        WriteIntentReadAction.run { FileDocumentManager.getInstance().saveAllDocuments() }
        val label = rebaseBackupLabel(
            entry = entry,
            formattedDate = date
        )
        viewModel.rollbackToRebaseBackup(
            request = RebaseBackupRollbackRequest(
                pullRequestId = entry.pullRequestId,
                headRef = entry.headRef,
                headHash = entry.headHash,
                wipRef = entry.wipRef,
                wipHash = entry.wipHash,
                label = label
            )
        )
    }

    /** Asks for confirmation, then deletes the stash through the view model. */
    private fun confirmDeleteStash(stash: GitStashEntry) {
        if (viewModel.state.value.stashDeletionInProgress) {
            LOG.info("Delete Stash was requested while another delete runs")
            return
        }
        val message = stashDisplayMessage(entry = stash)
        LOG.info("User chose Delete Stash in the Visual Git sidebar: selector=${stash.selector}")
        val confirmed = MessageDialogBuilder.yesNo(
            title = DiffyBundle.message("gitView.stash.delete.dialog.title"),
            message = DiffyBundle.message("gitView.stash.delete.confirm", message)
        )
            .yesText(DiffyBundle.message("gitView.sidebar.stash.delete"))
            .noText(Messages.getCancelButton())
            .asWarning()
            .ask(project)
        if (!confirmed) {
            LOG.info("User cancelled the Delete Stash dialog in the Visual Git")
            return
        }
        viewModel.deleteStash(
            request = StashDeletionRequest(
                selector = stash.selector,
                hash = stash.hash,
                message = message
            )
        )
    }

    private suspend fun loadCurrentUserAvatarUrl(): String? {
        val organizationUrl = configurationService.organizationUrlOrNull()
        if (organizationUrl == null) {
            LOG.debug("Visual Git skipped the signed-in avatar lookup: no Bitbucket workspace is configured")
            return null
        }
        return openPullRequestService.currentUserAvatarUrl(
            projectBasePath = repository.root.toString(),
            organizationUrl = organizationUrl
        )
    }

    /**
     * Refreshes Git4Idea's cached refs after the background fetch or a toolbar pull/push. Called off the EDT; the
     * working tree files did not change, so no VFS refresh is needed.
     */
    private suspend fun refreshRepositoryAfterFetch() {
        if (project.isDisposed) {
            return
        }
        val virtualFile = LocalFileSystem.getInstance().findFileByNioFile(repository.root)
        if (virtualFile == null) {
            LOG.debug("Visual Git could not find the repository root to refresh Git4Idea")
            return
        }
        GitRepositoryManager.getInstance(project).getRepositoryForRootQuick(virtualFile)?.update()
        LOG.debug("Visual Git refreshed Git4Idea's cached refs")
    }

    /**
     * Tells the IDE that git changed the working tree: reloads the git4idea repository state and the files on disk.
     * Called on the EDT; the work runs in the background because [GitRepository.update] must not run on the EDT.
     */
    private fun refreshWorkingTree() {
        coroutineScope.launch {
            val virtualFile = LocalFileSystem.getInstance().findFileByNioFile(repository.root)
            if (virtualFile == null) {
                LOG.debug("Visual Git could not find the repository root to refresh after a working tree write")
                return@launch
            }
            GitRepositoryManager.getInstance(project).getRepositoryForRootQuick(virtualFile)?.update()
            VfsUtil.markDirtyAndRefresh(true, true, false, virtualFile)
            LOG.debug("Visual Git refreshed the working tree after a working tree write")
        }
    }

    /**
     * Attaches the right-clicked local branch to a new linked work tree in its own window. It explains a missing projects
     * directory, offers to open a work tree that already holds the branch, asks for the work tree name, and then hands the
     * confirmed request to the view model.
     */
    private fun attachToWorktree(ref: GitRefEntry) {
        if (project.isDisposed) {
            LOG.info("Cannot attach a Visual Git branch to a work tree: the project is disposed")
            return
        }
        val state = viewModel.state.value
        if (!worktreeAttachEnabled(ref = ref, state = state)) {
            LOG.info("Attach to Work Tree was requested in the Visual Git while unavailable: operation=${state.operationState}")
            return
        }
        LOG.info("User chose Attach to Work Tree in the Visual Git")
        val workTreeDirectory = worktreeAttacher.workTreeDirectory()
        if (workTreeDirectory == null) {
            if (GitViewAttachWorktreeMessages.showProjectsDirectoryMissing(project = project)) {
                DiffyToolsConfigurable.open(project = project)
            }
            return
        }
        val decision = attachWorktreeDecision(
            ref = ref,
            states = state.branchWorktreeStates,
            currentWorktree = state.currentWorktree
        )
        when (decision) {
            is AttachWorktreeDecision.OpenExisting -> {
                openExistingWorktreeForBranch(decision = decision)
                return
            }
            AttachWorktreeDecision.PullRequestWorktreeBranch -> {
                LOG.info("Attach to Work Tree ignored: this is the pull request branch of a pull request work tree")
                return
            }
            is AttachWorktreeDecision.FreeCurrentCheckoutThenCreate -> {
                if (state.statusEntries.isNotEmpty()) {
                    LOG.info("Attach to Work Tree refused: this checkout has uncommitted work")
                    GitViewAttachWorktreeMessages.showDirty(project = project, branchName = decision.branchName)
                    return
                }
            }
            is AttachWorktreeDecision.Create,
            is AttachWorktreeDecision.PruneThenCreate -> {}
        }
        val sourceCheckoutRoot = state.currentWorktree?.mainWorktreePath
            ?: state.worktrees.firstOrNull { entry -> !entry.isBare }?.path
            ?: repository.root
        val repoSlug = repository.repoSlug ?: BranchWorktreeLayout.fallbackRepoSlug(mainWorktreePath = sourceCheckoutRoot)
        val freeTarget = if (decision is AttachWorktreeDecision.FreeCurrentCheckoutThenCreate) {
            freeCheckoutTarget(branchName = ref.shortName, refs = state.refs, states = state.branchWorktreeStates)
        } else {
            null
        }
        val registeredPaths = state.worktrees.map { entry -> entry.path }
        val suggestedName = BranchWorktreeLayout.suggestedName(
            branchName = ref.shortName,
            repoSlug = repoSlug,
            workTreeDirectory = workTreeDirectory,
            registeredWorktreePaths = registeredPaths,
            folderState = { path -> BranchWorktreeLayout.leftoverFolder(path = path) },
            isRepositoryFolder = { path -> Files.isDirectory(path.resolve(".git"), LinkOption.NOFOLLOW_LINKS) }
        )
        val suggestedTarget = BranchWorktreeLayout.worktreePath(
            workTreeDirectory = workTreeDirectory,
            repoSlug = repoSlug,
            name = suggestedName
        )
        coroutineScope.launch {
            val trashAvailable = worktreeAttacher.canMoveToTrash(path = suggestedTarget)
            withContext(Dispatchers.EDT) {
                if (project.isDisposed) {
                    LOG.info("Attach to Work Tree stopped: the project was disposed")
                    return@withContext
                }
                val trashByPath = mapOf(suggestedTarget to trashAvailable)
                val dialog = GitViewAttachWorktreeDialog(
                    project = project,
                    branchName = ref.shortName,
                    repoSlug = repoSlug,
                    workTreeDirectory = workTreeDirectory,
                    registeredWorktreePaths = registeredPaths,
                    freeCurrentCheckout = freeTarget,
                    initialName = suggestedName,
                    trashAvailableFor = { path -> trashByPath[path] ?: false },
                    userHome = userHome
                )
                val chosen = dialog.showAndGetResult() ?: return@withContext
                viewModel.attachBranchToWorktree(
                    request = AttachWorktreeRequest(
                        branchName = ref.shortName,
                        worktreeName = chosen.name,
                        worktreePath = BranchWorktreeLayout.worktreePath(
                            workTreeDirectory = workTreeDirectory,
                            repoSlug = repoSlug,
                            name = chosen.name
                        ),
                        workTreeDirectory = workTreeDirectory,
                        sourceCheckoutRoot = sourceCheckoutRoot,
                        freeCurrentCheckout = freeTarget,
                        pruneFirst = decision is AttachWorktreeDecision.PruneThenCreate,
                        leftoverAction = chosen.leftoverAction
                    )
                )
            }
        }
    }

    /**
     * Detaches the right-clicked local branch from every linked work tree that holds it. All present work trees are
     * removed after one confirmation; their changes are stashed first and the branch stays. A missing work tree only
     * needs a prune. When this window is one of the removed work trees, it closes before the folder is removed.
     */
    private fun detachFromWorktree(ref: GitRefEntry) {
        if (project.isDisposed) {
            LOG.info("Cannot detach a Visual Git branch from a work tree: the project is disposed")
            return
        }
        val state = viewModel.state.value
        if (!worktreeDetachEnabled(ref = ref, state = state)) {
            LOG.info("Detach from Work Tree was requested in the Visual Git while unavailable: operation=${state.operationState}")
            return
        }
        val decision = detachWorktreeDecision(
            ref = ref,
            states = state.branchWorktreeStates,
            currentWorktree = state.currentWorktree
        )
        if (decision == DetachWorktreeDecision.NotApplicable) {
            LOG.info("Detach from Work Tree was requested for a branch with no linked work tree")
            return
        }
        LOG.info("User chose Detach from Work Tree in the Visual Git")
        val workTreeDirectory = worktreeAttacher.workTreeDirectory()
        if (workTreeDirectory == null) {
            if (GitViewAttachWorktreeMessages.showProjectsDirectoryMissing(project = project)) {
                DiffyToolsConfigurable.open(project = project)
            }
            return
        }
        val sourceCheckoutRoot = state.currentWorktree?.mainWorktreePath
            ?: state.worktrees.firstOrNull { entry -> !entry.isBare }?.path
            ?: repository.root
        val currentWorktreePath = state.currentWorktree
            ?.takeIf { current -> current.isLinkedWorktree }
            ?.worktreePath
        if (decision is DetachWorktreeDecision.PruneOnly) {
            viewModel.detachBranchFromWorktree(
                request = DetachWorktreeRequest(
                    branchName = decision.branchName,
                    worktrees = decision.worktrees,
                    workTreeDirectory = workTreeDirectory,
                    sourceCheckoutRoot = sourceCheckoutRoot,
                    currentWorktreePath = currentWorktreePath,
                    closesCurrentWindow = false,
                    pruneOnly = true
                )
            )
            return
        }
        if (decision !is DetachWorktreeDecision.Remove) {
            return
        }
        val present = decision.worktrees.filter { worktree -> !worktree.isMissing }
        val closesCurrentWindow = present.any { worktree ->
            sameWorktreePath(first = worktree.path, second = currentWorktreePath)
        }
        val stashMessage = detachStashMessage(branchName = decision.branchName)
        val confirmed = GitViewAttachWorktreeMessages.confirmDetach(
            project = project,
            branchName = decision.branchName,
            worktrees = present,
            closesThisWindow = closesCurrentWindow,
            stashMessage = stashMessage
        )
        if (!confirmed) {
            return
        }
        viewModel.detachBranchFromWorktree(
            request = DetachWorktreeRequest(
                branchName = decision.branchName,
                worktrees = decision.worktrees,
                workTreeDirectory = workTreeDirectory,
                sourceCheckoutRoot = sourceCheckoutRoot,
                currentWorktreePath = currentWorktreePath,
                closesCurrentWindow = closesCurrentWindow,
                pruneOnly = false,
                stashMessage = stashMessage
            )
        )
    }

    /** Offers to open the work tree that already holds the branch, together with its `visual.git` tab. */
    private fun openExistingWorktreeForBranch(decision: AttachWorktreeDecision.OpenExisting) {
        val confirmed = GitViewAttachWorktreeMessages.confirmOpenExisting(
            project = project,
            branchName = decision.branchName,
            worktree = decision.worktree,
            others = decision.others
        )
        if (!confirmed) {
            return
        }
        coroutineScope.launch {
            worktreeAttacher.openWorktreeWindow(displayName = repository.displayName, worktreePath = decision.worktree.path)
        }
    }

    /** The worktree list: choosing a worktree opens (or focuses) its folder as a project. */
    private fun showWorktreePopup() {
        LOG.info("User opened the worktree list in Visual Git")
        val worktrees = otherWorktrees(state = viewModel.state.value)
        if (worktrees.isEmpty()) {
            return
        }
        val step = object : BaseListPopupStep<WorktreeLocation>(DiffyBundle.message("gitView.worktree.popup.title"), worktrees) {
            override fun getTextFor(value: WorktreeLocation): String {
                val missing = if (value.isMissing) " — ${DiffyBundle.message("gitView.worktree.popup.missing")}" else ""
                return "${worktreeDisplayName(location = value)}  ${value.path}$missing"
            }

            override fun isSelectable(value: WorktreeLocation): Boolean {
                return !value.isMissing
            }

            override fun onChosen(selectedValue: WorktreeLocation, finalChoice: Boolean): PopupStep<*>? {
                openWorktree(location = selectedValue)
                return FINAL_CHOICE
            }
        }
        JBPopupFactory.getInstance().createListPopup(step).showInCenterOf(root)
    }

    private fun openWorktree(location: WorktreeLocation) {
        LOG.info("User opened a worktree from Visual Git: pr=${location.pullRequestId}, main=${location.isMainWorktree}")
        coroutineScope.launch {
            LocalRepositoryProjectOpener.openOrFocus(repoSlug = repository.displayName, checkoutPath = location.path)
        }
    }

    private fun showWorktreeDetachNotification(title: String, message: String, error: Boolean) {
        val type = if (error) NotificationType.ERROR else NotificationType.INFORMATION
        NotificationGroupManager.getInstance()
            .getNotificationGroup(NOTIFICATION_GROUP_ID)
            .createNotification(title, message, type)
            .notify(null)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    override fun dispose() {
        coroutineScope.cancel()
        composePanels.forEach { panel -> panel.dispose() }
    }

    companion object {
        private val LOG = logger<GitViewRepositoryPane>()
        private const val TABLE_SPLITTER_KEY = "Diffy.GitView.TableSplitter"
        private const val DEFAULT_TABLE_PROPORTION = 0.5f
        private const val CHANGES_CARD = "changes"
        private const val COMMIT_SPLITTER_KEY = "Diffy.GitView.CommitSplitter"
        private const val DEFAULT_COMMIT_PROPORTION = 0.7f
        private const val HUNK_SPLITTER_KEY = "Diffy.GitView.HunkSplitter"
        private const val DEFAULT_HUNK_PROPORTION = 0.4f
        private const val COMMIT_PANEL_MIN_HEIGHT = 120
        private const val COMMIT_DETAIL_CARD = "commitDetail"
        private const val COMMIT_SELECTION_CARD = "commitSelection"
        private const val COMMIT_DETAIL_SPLITTER_KEY = "Diffy.GitView.CommitDetailSplitter"
        private const val DEFAULT_COMMIT_DETAIL_PROPORTION = 0.6f
        private const val COMMIT_DETAIL_MIN_HEIGHT = 120
        private const val NOTIFICATION_GROUP_ID = "Diffy"

        // Non-zero first-pass height so Compose lays out the header and reports its natural size.
        private const val INITIAL_HEADER_HEIGHT = 1
    }
}