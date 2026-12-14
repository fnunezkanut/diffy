package com.github.fnunezkanut.bbcloud.git

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.git.view.BranchWorktreeIndicator
import com.github.fnunezkanut.bbcloud.git.view.isValidBranchName
import com.github.fnunezkanut.bbcloud.project.BranchWorktreeLayout
import com.github.fnunezkanut.bbcloud.project.BranchWorktreeLayout.LeftoverAction
import com.github.fnunezkanut.bbcloud.project.BranchWorktreeLayout.LeftoverFolder
import com.github.fnunezkanut.bbcloud.project.PullRequestWorktreeLayout
import com.github.fnunezkanut.bbcloud.project.PullRequestWorktreeRecentProjects
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.io.NioFiles
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import git4idea.commands.GitCommand
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.coroutineContext

/**
 * Creates and reconciles a git worktree for a pull request, idempotently and without mutating the shared source clone.
 *
 * The worktree is ALWAYS checked out on a local branch named exactly like the pull request source branch (the branch
 * being merged in), based on the freshly fetched source ref, so the worktree stays aligned with the pull request.
 * There is no synthetic fallback branch: when that source-named branch cannot be created or checked out, preparation
 * FAILS and the real git error is returned to the caller, which shows it to the user. This happens, for example, when
 * git refuses to check the same branch out in two worktrees because the source branch is already checked out in the
 * source clone or in another worktree. The source branch is fetched directly from `origin` by its name, which resolves
 * for same-repository pull requests; a fork pull request whose source branch is not present on `origin` fails at the
 * fetch step, and that failure is likewise surfaced to the caller.
 *
 * Git commands run on [Dispatchers.IO]. When a project is already open for the source clone its [GitLineHandler] path
 * is used for consistency with the rest of the plugin; otherwise the commands run through a direct process invocation
 * so worktree creation works even when no source-clone project is open.
 *
 * The worktree branch gets `origin/<branch>` as its upstream when it has none (see [WorktreeBranchTracking]), so the
 * Visual Git sidebar shows real ahead/behind counts instead of "Local only".
 *
 * After the worktree is ready, the source and destination branches are fetched and fast-forwarded when that is safe
 * (see [PrBranchSyncEngine]). "Without mutating the shared source clone" stays true: the automatic mode never touches a
 * branch that is checked out in another work tree, and it only moves an unchecked-out `refs/heads/<destination>` by
 * fast-forward.
 *
 * [addBranchWorktree] attaches an existing local branch to a branch work tree. It uses that local branch exactly as it
 * is and does not fetch. It never passes `--force` to `git worktree add`. A leftover folder that is not empty is
 * removed only when the caller supplies an explicit [LeftoverAction]; a full clone, a symbolic link, or a folder open
 * in the IDE is never removed.
 */
class DiffyWorktreeService {
    // The git runner and project locator are seams injected only in tests via the internal factory below. They are not
    // constructor parameters because the platform instantiates this registered application service and can only
    // resolve a no-arg (or Project/CoroutineScope) constructor; a constructor dependency would fail at runtime (see
    // DiffyServiceConstructorTest).
    private var gitRunner: GitCommandRunner = PlatformGitCommandRunner()
    private var openProjectLocator: OpenProjectLocator = OpenProjectLocatorImpl()
    private var recentProjects: PullRequestWorktreeRecentProjects = PullRequestWorktreeRecentProjects.getInstance()
    private var refreshVfs: (Path) -> Unit = ::refreshWorktreeInVfs
    private var folderTrash: FolderTrash = DesktopFolderTrash
    private var syncEngine: PrBranchSyncEngine = PrBranchSyncEngine(gitRunner = gitRunner, openProjectLocator = openProjectLocator)

    /** Serializes git writes per source checkout so concurrent clicks on two pull requests of the same repo do not contend on the index lock. */
    private val sourceLocks = ConcurrentHashMap<Path, Mutex>()

    /**
     * Returns whether [worktreePath] contains uncommitted or untracked changes. An unreadable status is treated as dirty
     * so background pruning fails safe and never silently discards work it cannot inspect.
     */
    suspend fun hasUncommittedChanges(worktreePath: Path): Boolean {
        return withContext(Dispatchers.IO) {
            val normalizedWorktree = worktreePath.toAbsolutePath().normalize()
            readUncommittedChanges(
                project = findOpenProjectForPath(normalizedWorktree),
                worktreePath = normalizedWorktree
            ) != false
        }
    }

    private suspend fun readUncommittedChanges(project: Project?, worktreePath: Path): Boolean? {
        val result = runGit(
            project = project,
            workingDir = worktreePath,
            command = GitCommand.STATUS,
            parameters = listOf("--porcelain", "--untracked-files=normal")
        )
        return if (result.success) GitStatusOutput.hasUncommittedChanges(result.combinedOutput) else null
    }

    /**
     * Returns the paths of all worktrees registered in [sourceCheckoutRoot] (`git worktree list --porcelain`), or an
     * empty list when git fails.
     */
    suspend fun registeredWorktrees(sourceCheckoutRoot: Path): List<Path> {
        val normalizedSource = sourceCheckoutRoot.toAbsolutePath().normalize()
        return withContext(Dispatchers.IO) {
            val result = runGit(
                project = findOpenProjectForPath(normalizedSource),
                workingDir = normalizedSource,
                command = GitCommand.WORKTREE,
                parameters = listOf("list", "--porcelain")
            )
            if (!result.success) {
                LOG.debug("Could not list registered worktrees of $normalizedSource")
                return@withContext emptyList()
            }
            WorktreeListOutput.registeredPaths(porcelainOutput = result.combinedOutput)
        }
    }

    /**
     * Creates a work tree for an existing local [branchName] at [worktreePath].
     *
     * The local branch is checked out exactly as it is, with no fetch and no `-b`. `--force` is never used. A leftover
     * target is removed only according to [leftoverAction] after the caller obtained consent. The source and target
     * are checked again under the per-source lock so races cannot remove a newly registered work tree.
     */
    suspend fun addBranchWorktree(
        sourceCheckoutRoot: Path,
        worktreePath: Path,
        workTreeDirectory: Path,
        branchName: String,
        leftoverAction: LeftoverAction
    ): BranchWorktreeAddResult {
        val normalizedSource = sourceCheckoutRoot.toAbsolutePath().normalize()
        val normalizedWorktree = worktreePath.toAbsolutePath().normalize()
        val normalizedWorkTreeDirectory = workTreeDirectory.toAbsolutePath().normalize()
        val branch = branchName.trim()
        val lock = sourceLocks.getOrPut(normalizedSource) { Mutex() }
        return lock.withLock {
            withContext(Dispatchers.IO) {
                if (!isValidBranchName(name = branch)) {
                    LOG.info("Cannot attach a branch work tree: invalid branch name")
                    return@withContext BranchWorktreeAddResult.Failed(output = "invalid branch name")
                }
                if (!BranchWorktreeLayout.isBranchWorktreeFolder(
                        path = normalizedWorktree,
                        workTreeDirectory = normalizedWorkTreeDirectory
                    )
                ) {
                    LOG.info("Cannot attach a branch work tree: target is outside the branch work tree layout")
                    return@withContext BranchWorktreeAddResult.Failed(output = "invalid branch work tree path")
                }
                try {
                    Files.createDirectories(normalizedWorkTreeDirectory)
                } catch (exception: IOException) {
                    LOG.debug("Could not create the work tree root", exception)
                    return@withContext BranchWorktreeAddResult.Failed(
                        output = exception.message.orEmpty(),
                        cause = exception
                    )
                }

                val sourceProject = findOpenProjectForPath(path = normalizedSource)
                val pruneResult = runGit(
                    project = sourceProject,
                    workingDir = normalizedSource,
                    command = GitCommand.WORKTREE,
                    parameters = listOf("prune")
                )
                if (!pruneResult.success) {
                    LOG.debug("Pruning worktrees before a branch attach failed")
                }

                val listResult = runGit(
                    project = sourceProject,
                    workingDir = normalizedSource,
                    command = GitCommand.WORKTREE,
                    parameters = listOf("list", "--porcelain")
                )
                if (!listResult.success) {
                    return@withContext BranchWorktreeAddResult.Failed(output = listResult.combinedOutput)
                }
                if (WorktreeListOutput.containsWorktree(
                        porcelainOutput = listResult.combinedOutput,
                        worktreePath = normalizedWorktree
                    )
                ) {
                    return@withContext BranchWorktreeAddResult.PathAlreadyExists(worktreePath = normalizedWorktree)
                }

                if (!localBranchExists(
                        sourceProject = sourceProject,
                        sourceCheckoutRoot = normalizedSource,
                        branchName = branch
                    )
                ) {
                    return@withContext BranchWorktreeAddResult.Failed(output = "branch not found")
                }

                var appliedAction = LeftoverAction.NONE
                when (BranchWorktreeLayout.leftoverFolder(path = normalizedWorktree)) {
                    LeftoverFolder.ABSENT,
                    LeftoverFolder.EMPTY_DIRECTORY -> {}
                    LeftoverFolder.SYMBOLIC_LINK -> {
                        return@withContext BranchWorktreeAddResult.LeftoverNotRemovable(
                            reason = LeftoverRefusal.SYMBOLIC_LINK
                        )
                    }
                    LeftoverFolder.NOT_EMPTY -> {
                        if (leftoverAction == LeftoverAction.NONE) {
                            return@withContext BranchWorktreeAddResult.PathAlreadyExists(
                                worktreePath = normalizedWorktree
                            )
                        }
                        if (Files.isDirectory(
                                normalizedWorktree.resolve(".git"),
                                LinkOption.NOFOLLOW_LINKS
                            )
                        ) {
                            return@withContext BranchWorktreeAddResult.LeftoverNotRemovable(
                                reason = LeftoverRefusal.REPOSITORY
                            )
                        }
                        if (findOpenProjectForPath(path = normalizedWorktree) != null) {
                            return@withContext BranchWorktreeAddResult.LeftoverNotRemovable(
                                reason = LeftoverRefusal.OPEN_IN_IDE
                            )
                        }
                        when (leftoverAction) {
                            LeftoverAction.NONE -> {}
                            LeftoverAction.MOVE_TO_TRASH -> {
                                if (!folderTrash.canMoveToTrash(path = normalizedWorktree)) {
                                    return@withContext BranchWorktreeAddResult.TrashUnavailable(
                                        worktreePath = normalizedWorktree
                                    )
                                }
                                try {
                                    folderTrash.moveToTrash(path = normalizedWorktree)
                                } catch (exception: IOException) {
                                    return@withContext BranchWorktreeAddResult.TrashUnavailable(
                                        worktreePath = normalizedWorktree,
                                        cause = exception
                                    )
                                }
                                appliedAction = LeftoverAction.MOVE_TO_TRASH
                            }
                            LeftoverAction.DELETE_PERMANENTLY -> {
                                val failure = deleteFolderOrNull(worktreePath = normalizedWorktree)
                                if (failure != null) {
                                    return@withContext BranchWorktreeAddResult.Failed(
                                        output = failure.output,
                                        cause = failure.cause
                                    )
                                }
                                LOG.info("Deleted a leftover branch work tree target permanently")
                                appliedAction = LeftoverAction.DELETE_PERMANENTLY
                            }
                        }
                        refreshVfs(normalizedWorktree)
                    }
                }

                val addResult = try {
                    runGit(
                        project = sourceProject,
                        workingDir = normalizedSource,
                        command = GitCommand.WORKTREE,
                        parameters = listOf("add", normalizedWorktree.toString(), branch)
                    )
                } catch (exception: CancellationException) {
                    cleanupPartialWorktree(
                        sourceProject = sourceProject,
                        sourceCheckoutRoot = normalizedSource,
                        worktreePath = normalizedWorktree
                    )
                    throw exception
                }
                if (!addResult.success) {
                    val output = addResult.combinedOutput
                    val normalizedOutput = output.lowercase()
                    return@withContext if (
                        normalizedOutput.contains("is already checked out at") ||
                        normalizedOutput.contains("is already used by worktree")
                    ) {
                        BranchWorktreeAddResult.BranchCheckedOutElsewhere(output = output)
                    } else {
                        BranchWorktreeAddResult.Failed(output = output)
                    }
                }

                ensureUpstreamBestEffort(
                    sourceProject = sourceProject,
                    sourceCheckoutRoot = normalizedSource,
                    branchName = branch
                )
                refreshVfs(normalizedWorktree)
                LOG.info("Attached a local branch to a work tree (leftoverAction=$appliedAction)")
                BranchWorktreeAddResult.Success(
                    worktreePath = normalizedWorktree,
                    leftoverAction = appliedAction
                )
            }
        }
    }

    /**
     * Returns whether [path] can be moved to the operating system Trash.
     */
    fun canMoveToTrash(path: Path): Boolean {
        return folderTrash.canMoveToTrash(path = path.toAbsolutePath().normalize())
    }

    suspend fun removeWorktree(sourceCheckoutRoot: Path, worktreePath: Path, workTreeDirectory: Path): WorktreeRemovalResult {
        val normalizedSource = sourceCheckoutRoot.toAbsolutePath().normalize()
        val normalizedWorktree = worktreePath.toAbsolutePath().normalize()
        val normalizedWorkTreeDirectory = workTreeDirectory.toAbsolutePath().normalize()
        if (!isSafeWorktreeTarget(worktreePath = normalizedWorktree, workTreeDirectory = normalizedWorkTreeDirectory)) {
            return WorktreeRemovalResult.Failed(output = "refused to remove an unexpected worktree path: $normalizedWorktree")
        }
        return withWorktreeLock(sourceCheckoutRoot = normalizedSource) {
            removeValidatedWorktree(
                sourceCheckoutRoot = normalizedSource,
                worktreePath = normalizedWorktree,
                force = true
            )
        }
    }

    /**
     * Removes a linked work tree of any kind, including a pull request work tree, without forcing. The branch checked
     * out in it is kept. The path must be a linked worktree registered in this repository, must not be the main work
     * tree, the source checkout, the work tree root, a filesystem root, or the user's home directory. Missing folders
     * are skipped and cleaned up by the prune that follows every removal.
     */
    suspend fun removeBranchWorktree(sourceCheckoutRoot: Path, worktreePath: Path, workTreeDirectory: Path): WorktreeRemovalResult {
        val normalizedSource = sourceCheckoutRoot.toAbsolutePath().normalize()
        val normalizedWorktree = worktreePath.toAbsolutePath().normalize()
        val normalizedWorkTreeDirectory = workTreeDirectory.toAbsolutePath().normalize()
        unsafeRemovalReason(
            sourceCheckoutRoot = normalizedSource,
            worktreePath = normalizedWorktree,
            workTreeDirectory = normalizedWorkTreeDirectory
        )?.let { reason ->
            return WorktreeRemovalResult.Failed(output = reason)
        }
        return withWorktreeLock(sourceCheckoutRoot = normalizedSource) {
            val sourceProject = findOpenProjectForPath(normalizedSource)
            val listResult = runGit(
                project = sourceProject,
                workingDir = normalizedSource,
                command = GitCommand.WORKTREE,
                parameters = listOf("list", "--porcelain")
            )
            if (!listResult.success) {
                return@withWorktreeLock WorktreeRemovalResult.Failed(output = listResult.combinedOutput)
            }
            val entries = WorktreeListOutput.entries(porcelainOutput = listResult.combinedOutput)
            val registered = entries.firstOrNull { entry -> samePath(first = entry.path, second = normalizedWorktree) }
            if (registered == null) {
                LOG.info("Cannot detach a work tree that is not registered in this repository: $normalizedWorktree")
                return@withWorktreeLock WorktreeRemovalResult.Failed(
                    output = "work tree is not registered: $normalizedWorktree"
                )
            }
            val mainPath = entries.firstOrNull()?.path
            if (registered.isBare || samePath(first = mainPath, second = normalizedWorktree)) {
                LOG.info("Cannot detach the main or a bare work tree: $normalizedWorktree")
                return@withWorktreeLock WorktreeRemovalResult.Failed(
                    output = "refused to remove the main work tree: $normalizedWorktree"
                )
            }
            if (Files.isSymbolicLink(normalizedWorktree)) {
                LOG.info("Cannot detach a work tree whose path is a symbolic link: $normalizedWorktree")
                return@withWorktreeLock WorktreeRemovalResult.Failed(
                    output = "refused to remove a symbolic link: $normalizedWorktree"
                )
            }
            removeValidatedWorktree(
                sourceCheckoutRoot = normalizedSource,
                worktreePath = normalizedWorktree,
                force = false
            )
        }
    }

    /**
     * Stashes tracked and untracked changes of [worktreePath] under [message]. A clean work tree is a successful
     * [StashOutcome.NothingToStash], so the caller can remove it without forcing.
     */
    suspend fun stashWorktreeChanges(worktreePath: Path, message: String): StashOutcome {
        val normalizedWorktree = worktreePath.toAbsolutePath().normalize()
        return withContext(Dispatchers.IO) {
            val result = runGit(
                project = findOpenProjectForPath(normalizedWorktree),
                workingDir = normalizedWorktree,
                command = GitCommand.STASH,
                parameters = listOf("push", "--include-untracked", "-m", message)
            )
            when {
                !result.success -> {
                    LOG.debug("Stashing work tree changes failed")
                    StashOutcome.Failed(output = result.combinedOutput)
                }
                result.combinedOutput.contains(NO_LOCAL_CHANGES_TO_SAVE) -> {
                    StashOutcome.NothingToStash
                }
                else -> {
                    StashOutcome.Stashed
                }
            }
        }
    }

    /** Unlocks [worktreePath] so a following `git worktree remove` or `git worktree prune` can process it. */
    suspend fun unlockWorktree(sourceCheckoutRoot: Path, worktreePath: Path): WorktreeRemovalResult {
        val normalizedSource = sourceCheckoutRoot.toAbsolutePath().normalize()
        val normalizedWorktree = worktreePath.toAbsolutePath().normalize()
        return withWorktreeLock(sourceCheckoutRoot = normalizedSource) {
            val result = runGit(
                project = findOpenProjectForPath(normalizedSource),
                workingDir = normalizedSource,
                command = GitCommand.WORKTREE,
                parameters = listOf("unlock", normalizedWorktree.toString())
            )
            if (result.success) {
                WorktreeRemovalResult.Success
            } else {
                WorktreeRemovalResult.Failed(output = result.combinedOutput)
            }
        }
    }

    private suspend fun withWorktreeLock(sourceCheckoutRoot: Path, block: suspend () -> WorktreeRemovalResult): WorktreeRemovalResult {
        val lock = sourceLocks.getOrPut(sourceCheckoutRoot) { Mutex() }
        return lock.withLock {
            withContext(Dispatchers.IO) {
                block()
            }
        }
    }

    /** Runs `git worktree remove` for an already validated path, then `git worktree prune`. Runs under the source lock on IO. */
    private suspend fun removeValidatedWorktree(sourceCheckoutRoot: Path, worktreePath: Path, force: Boolean): WorktreeRemovalResult {
        val sourceProject = findOpenProjectForPath(sourceCheckoutRoot)
        if (Files.exists(worktreePath)) {
            val parameters = buildList {
                add("remove")
                if (force) {
                    add("--force")
                }
                add(worktreePath.toString())
            }
            val removeResult = runGit(
                project = sourceProject,
                workingDir = sourceCheckoutRoot,
                command = GitCommand.WORKTREE,
                parameters = parameters
            )
            if (!removeResult.success) {
                return WorktreeRemovalResult.Failed(output = removeResult.combinedOutput)
            }
        }

        val pruneResult = runGit(
            project = sourceProject,
            workingDir = sourceCheckoutRoot,
            command = GitCommand.WORKTREE,
            parameters = listOf("prune")
        )
        refreshVfs(worktreePath)
        return if (!pruneResult.success) {
            WorktreeRemovalResult.Failed(output = pruneResult.combinedOutput)
        } else {
            forgetInRecentProjects(worktreePath = worktreePath)
            LOG.debug("Removed or reconciled work tree at $worktreePath")
            WorktreeRemovalResult.Success
        }
    }

    private fun unsafeRemovalReason(sourceCheckoutRoot: Path, worktreePath: Path, workTreeDirectory: Path): String? {
        val target = worktreePath.toAbsolutePath().normalize()
        val source = sourceCheckoutRoot.toAbsolutePath().normalize()
        if (target.parent == null) {
            return "refused to remove a filesystem root: $target"
        }
        if (samePath(first = target, second = source)) {
            return "refused to remove the source checkout: $target"
        }
        if (source.startsWith(target)) {
            return "refused to remove a folder that contains the source checkout: $target"
        }
        if (samePath(first = target, second = workTreeDirectory)) {
            return "refused to remove the work tree root: $target"
        }
        val home = userHomePath()
        if (home != null && (samePath(first = target, second = home) || home.startsWith(target))) {
            return "refused to remove the user home directory: $target"
        }
        return null
    }

    private fun userHomePath(): Path? {
        return try {
            Path.of(System.getProperty("user.home")).toAbsolutePath().normalize()
        } catch (_: Exception) {
            null
        }
    }

    private fun samePath(first: Path?, second: Path?): Boolean {
        if (first == null || second == null) {
            return false
        }
        return BranchWorktreeIndicator.comparablePath(path = first) ==
            BranchWorktreeIndicator.comparablePath(path = second)
    }

    /**
     * Deletes a PR work tree folder from disk without git. Used only when the source checkout cannot be found, so
     * `git worktree prune` cannot run; the stale registration in the unknown source repository is cleaned by the next
     * prune in that repository. A symbolic link is deleted as a link and its target is never touched. A full clone named
     * like a PR work tree is deleted like any other folder.
     */
    suspend fun deleteOrphanWorktreeFolder(worktreePath: Path, workTreeDirectory: Path): WorktreeRemovalResult {
        val normalizedWorktree = worktreePath.toAbsolutePath().normalize()
        val normalizedWorkTreeDirectory = workTreeDirectory.toAbsolutePath().normalize()
        if (!isSafeWorktreeTarget(worktreePath = normalizedWorktree, workTreeDirectory = normalizedWorkTreeDirectory)) {
            return WorktreeRemovalResult.Failed(output = "refused to delete an unexpected worktree path: $normalizedWorktree")
        }
        val failure = withContext(Dispatchers.IO) { deleteFolderOrNull(normalizedWorktree) }
        if (failure != null) {
            return failure
        }
        refreshVfs(normalizedWorktree)
        forgetInRecentProjects(worktreePath = normalizedWorktree)
        LOG.debug("Deleted the orphan pull request worktree folder at $normalizedWorktree")
        return WorktreeRemovalResult.Success
    }

    private fun deleteFolderOrNull(worktreePath: Path): WorktreeRemovalResult.Failed? {
        try {
            if (Files.isSymbolicLink(worktreePath)) {
                Files.deleteIfExists(worktreePath)
            } else if (Files.exists(worktreePath)) {
                if (Files.isDirectory(worktreePath.resolve(".git"), LinkOption.NOFOLLOW_LINKS)) {
                    LOG.info("Deleting a full clone named like a PR work tree: ${worktreePath.fileName}")
                }
                NioFiles.deleteRecursively(worktreePath)
            }
            return null
        } catch (exception: IOException) {
            return WorktreeRemovalResult.Failed(output = exception.message.orEmpty(), cause = exception)
        }
    }

    private fun isSafeWorktreeTarget(worktreePath: Path, workTreeDirectory: Path): Boolean {
        val targetName = worktreePath.fileName?.toString()
        return worktreePath.parent == workTreeDirectory &&
            targetName != null &&
            PullRequestWorktreeLayout.repoSlugFromWorktreeFolderName(targetName) != null
    }

    suspend fun ensureWorktree(
        sourceCheckoutRoot: Path,
        worktreePath: Path,
        remoteUrl: String?,
        prNumber: Long,
        sourceBranch: String,
        destinationBranch: String?
    ): WorktreeSetupResult {
        val normalizedSource = sourceCheckoutRoot.toAbsolutePath().normalize()
        val normalizedWorktree = worktreePath.toAbsolutePath().normalize()
        val lock = sourceLocks.getOrPut(normalizedSource) { Mutex() }
        return lock.withLock {
            withContext(Dispatchers.IO) {
                prepareWorktree(
                    sourceCheckoutRoot = normalizedSource,
                    worktreePath = normalizedWorktree,
                    remoteUrl = remoteUrl,
                    prNumber = prNumber,
                    sourceBranch = sourceBranch,
                    destinationBranch = destinationBranch
                )
            }
        }
    }

    private suspend fun prepareWorktree(
        sourceCheckoutRoot: Path,
        worktreePath: Path,
        remoteUrl: String?,
        prNumber: Long,
        sourceBranch: String,
        destinationBranch: String?
    ): WorktreeSetupResult {
        val sourceProject = findOpenProjectForPath(sourceCheckoutRoot)
        // The worktree is always put on a local branch named exactly like the pull request source branch (the branch
        // being merged in). There is no synthetic fallback: if this branch cannot be created or checked out, the real
        // git error is surfaced to the caller (see the class KDoc).
        val branchName = sourceBranch.trim()

        // Defence in depth: the parser drops pull requests whose source branch name is blank, so this should not
        // happen via the normal path, but a blank branch name cannot be used with git and must fail clearly.
        if (branchName.isBlank()) {
            LOG.info("Cannot prepare worktree for #$prNumber: the pull request source branch name is blank")
            return WorktreeSetupResult.Failed(output = "pull request source branch name is blank")
        }

        // G3: the source must be a usable git repository with an origin remote before any worktree work.
        if (remoteUrl == null) {
            LOG.debug("Source checkout $sourceCheckoutRoot has no origin remote URL; cannot prepare worktree for #$prNumber")
            return WorktreeSetupResult.Failed(output = "source checkout has no origin remote: $sourceCheckoutRoot")
        }

        // Requirement #2: create the work tree root (the parent of the flattened $repoSlug--pr-$prNumber folder, i.e.
        // $projectsDirectory/.worktrees) when missing, since git worktree add does not create missing parents.
        val parentFolder = worktreePath.parent
        try {
            if (parentFolder != null && !Files.isDirectory(parentFolder)) {
                Files.createDirectories(parentFolder)
            }
        } catch (exception: IOException) {
            LOG.debug("Could not create work tree parent folder $parentFolder", exception)
            return WorktreeSetupResult.Failed(output = "could not create work tree folder $parentFolder: ${exception.message}", cause = exception)
        }

        coroutineContext.ensureActive()

        // Fetch the pull request source branch so the worktree can be based on FETCH_HEAD. The Bitbucket Cloud
        // refs/pull-requests/<id>/from ref is not reliably exposed on every remote, so the branch name being merged
        // is used directly. The explicit refspec also updates refs/remotes/origin/<branch>, which the upstream set
        // after the worktree is prepared points at.
        val fetchResult = runGit(
            project = sourceProject,
            workingDir = sourceCheckoutRoot,
            command = GitCommand.FETCH,
            remoteUrl = remoteUrl,
            parameters = listOf(REMOTE_NAME, WorktreeBranchTracking.fetchRefspec(remoteName = REMOTE_NAME, branch = branchName))
        )
        if (!fetchResult.success) {
            return WorktreeSetupResult.Failed(output = fetchResult.combinedOutput)
        }

        coroutineContext.ensureActive()

        // D2: clear registrations whose directories are gone before reconciling the target path.
        runGit(project = sourceProject, workingDir = sourceCheckoutRoot, command = GitCommand.WORKTREE, parameters = listOf("prune"))

        val reconcileOutcome: ReconcileOutcome.Prepared
        try {
            reconcileOutcome = reconcileWorktree(
                sourceProject = sourceProject,
                sourceCheckoutRoot = sourceCheckoutRoot,
                worktreePath = worktreePath,
                branchName = branchName,
                prNumber = prNumber
            ).let { result ->
                when (result) {
                    is ReconcileOutcome.Failed -> {
                        return WorktreeSetupResult.Failed(output = result.output)
                    }
                    is ReconcileOutcome.BranchCheckedOutInSource -> {
                        LOG.info(
                            "Cannot open pull request #$prNumber in its own work tree: the source clone at " +
                                "$sourceCheckoutRoot is on the pull request branch '${result.branchName}'"
                        )
                        return WorktreeSetupResult.BranchCheckedOutInSource(
                            branchName = result.branchName,
                            sourceCheckoutPath = sourceCheckoutRoot
                        )
                    }
                    is ReconcileOutcome.Prepared -> {
                        result
                    }
                }
            }
        } catch (exception: CancellationException) {
            // D5: a cancellation during add leaves a half-made worktree; clean up only what this invocation created.
            cleanupPartialWorktree(sourceProject = sourceProject, sourceCheckoutRoot = sourceCheckoutRoot, worktreePath = worktreePath)
            throw exception
        }

        ensureUpstreamBestEffort(sourceProject = sourceProject, sourceCheckoutRoot = sourceCheckoutRoot, branchName = branchName)
        syncBranchesBestEffort(
            worktreePath = worktreePath,
            remoteUrl = remoteUrl,
            sourceBranch = branchName,
            destinationBranch = destinationBranch
        )
        refreshVfs(worktreePath)
        LOG.debug(
            "Prepared worktree at $worktreePath on branch ${reconcileOutcome.branchName} " +
                "(createdByUs=${reconcileOutcome.createdByUs})"
        )
        return WorktreeSetupResult.Success(worktreePath = worktreePath)
    }

    /**
     * Sets `origin/<branchName>` as the upstream of [branchName] when the branch has no upstream, so the worktree shows
     * ahead/behind and `git pull`/`git push` work without arguments. It covers new branches (created from `FETCH_HEAD`,
     * which never gets tracking automatically), existing branches, and worktrees created by earlier versions. An
     * upstream the user already configured is kept. Best-effort: git refuses when the remote's fetch refspec does not
     * cover the branch, and any failure is logged and never changes the result of preparing the worktree.
     */
    private suspend fun ensureUpstreamBestEffort(sourceProject: Project?, sourceCheckoutRoot: Path, branchName: String) {
        try {
            val upstreamResult = runGit(
                project = sourceProject,
                workingDir = sourceCheckoutRoot,
                command = GitCommand.FOR_EACH_REF,
                parameters = listOf("--format=%(upstream)", WorktreeBranchTracking.localRef(branch = branchName))
            )
            val upstreamOutput = if (upstreamResult.success) upstreamResult.combinedOutput else null
            if (!WorktreeBranchTracking.needsUpstream(upstreamOutput = upstreamOutput)) {
                return
            }
            val trackingRef = WorktreeBranchTracking.remoteTrackingRef(remoteName = REMOTE_NAME, branch = branchName)
            val setResult = runGit(
                project = sourceProject,
                workingDir = sourceCheckoutRoot,
                command = GitCommand.BRANCH,
                parameters = listOf("--set-upstream-to=$trackingRef", branchName)
            )
            if (setResult.success) {
                LOG.debug("Set the upstream of $branchName to $trackingRef")
            } else {
                LOG.debug("Could not set the upstream of $branchName to $trackingRef")
            }
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            LOG.debug("Setting the upstream of $branchName failed", exception)
        }
    }

    /**
     * Fetches the pull request source and destination branches and fast-forwards the local branches when that is safe.
     * Best-effort: a failure here is logged and never changes the result of preparing the worktree. A blank destination
     * syncs only the source branch (the engine de-duplicates the equal names).
     */
    private fun syncBranchesBestEffort(worktreePath: Path, remoteUrl: String, sourceBranch: String, destinationBranch: String?) {
        try {
            syncEngine.sync(
                project = findOpenProjectForPath(worktreePath),
                prWorktreePath = worktreePath,
                remoteName = REMOTE_NAME,
                remoteUrl = remoteUrl,
                sourceBranch = sourceBranch,
                destinationBranch = destinationBranch?.takeIf { branch -> branch.isNotBlank() } ?: sourceBranch,
                mode = PrBranchSyncMode.Automatic,
                fetch = true
            )
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            LOG.debug("Syncing the branches of the worktree at $worktreePath failed", exception)
        }
    }

    private sealed interface ReconcileOutcome {
        data class Prepared(val createdByUs: Boolean, val branchName: String) : ReconcileOutcome

        data class Failed(val output: String) : ReconcileOutcome

        /**
         * The worktree could not be prepared because the source clone is currently on the pull request branch, so git
         * refuses to check it out a second time. Carried up so the UI shows an explanatory modal, not the raw balloon.
         */
        data class BranchCheckedOutInSource(val branchName: String) : ReconcileOutcome
    }

    /**
     * Brings the target [worktreePath] into existence on [branchName] (the pull request source branch), reusing an
     * already-registered worktree when present and forcing past a stale directory that git no longer tracks. There is
     * no fallback branch: when git refuses the source branch (for example because it is already checked out elsewhere),
     * the real git output is returned in [ReconcileOutcome.Failed]. The returned [ReconcileOutcome.Prepared] reports
     * the branch in effect and whether this call created the worktree, so a later cancellation only removes worktrees
     * this invocation made.
     */
    private suspend fun reconcileWorktree(
        sourceProject: Project?,
        sourceCheckoutRoot: Path,
        worktreePath: Path,
        branchName: String,
        prNumber: Long
    ): ReconcileOutcome {
        val listResult = runGit(
            project = sourceProject,
            workingDir = sourceCheckoutRoot,
            command = GitCommand.WORKTREE,
            parameters = listOf("list", "--porcelain")
        )
        if (!listResult.success) {
            return ReconcileOutcome.Failed(output = listResult.combinedOutput)
        }
        val alreadyRegistered = WorktreeListOutput.containsWorktree(porcelainOutput = listResult.combinedOutput, worktreePath = worktreePath)

        if (alreadyRegistered && Files.isDirectory(worktreePath)) {
            // Reuse the existing worktree, keeping any uncommitted work the user has in it, and put a clean worktree on
            // the source branch.
            return reuseExistingWorktree(
                sourceProject = sourceProject,
                sourceCheckoutRoot = sourceCheckoutRoot,
                worktreePath = worktreePath,
                branchName = branchName
            )
        }

        coroutineContext.ensureActive()

        return addFreshWorktree(
            sourceProject = sourceProject,
            sourceCheckoutRoot = sourceCheckoutRoot,
            worktreePath = worktreePath,
            branchName = branchName,
            prNumber = prNumber
        )
    }

    /**
     * Reuses an already-registered worktree. A dirty worktree is left on its current branch so the user keeps any
     * in-progress work (D-5); a clean one is moved onto [branchName]. Returns a [ReconcileOutcome] reporting the branch
     * in effect, or a failure carrying the git output when git refuses the checkout.
     */
    private suspend fun reuseExistingWorktree(sourceProject: Project?, sourceCheckoutRoot: Path, worktreePath: Path, branchName: String): ReconcileOutcome {
        val ensured = ensureExistingWorktreeOnBranch(
            sourceProject = sourceProject,
            worktreePath = worktreePath,
            branchName = branchName
        )
        return if (ensured == null) {
            ReconcileOutcome.Prepared(createdByUs = false, branchName = branchName)
        } else {
            // A reused worktree is already registered on this branch, so the branch exists; when the checkout failed
            // because the source clone is sitting on the same branch, surface it as the collision instead of the raw
            // git output. Any other checkout failure falls through to the generic failure.
            classifyBranchOperationFailure(
                sourceProject = sourceProject,
                sourceCheckoutRoot = sourceCheckoutRoot,
                branchName = branchName,
                branchExists = true,
                failureOutput = ensured
            )
        }
    }

    /**
     * Creates the worktree directory with `git worktree add` on [branchName] (the pull request source branch). When a
     * local branch of that name already exists it is checked out; otherwise it is created fresh at the freshly fetched
     * ref (`FETCH_HEAD`). There is no fallback: when git rejects the branch (for example because it is already checked
     * out elsewhere), the git output is returned in [ReconcileOutcome.Failed] for the caller to show to the user.
     */
    private suspend fun addFreshWorktree(
        sourceProject: Project?,
        sourceCheckoutRoot: Path,
        worktreePath: Path,
        branchName: String,
        prNumber: Long
    ): ReconcileOutcome {
        coroutineContext.ensureActive()

        val branchExists = localBranchExists(sourceProject = sourceProject, sourceCheckoutRoot = sourceCheckoutRoot, branchName = branchName)

        // A directory left by a previous (possibly failed) attempt is not tracked by git; force past it.
        val directoryExists = Files.exists(worktreePath)
        val addParameters = buildList {
            add("add")
            if (directoryExists) {
                add("--force")
            }
            if (branchExists) {
                // The branch already exists, so check it out rather than recreating it.
                add(worktreePath.toString())
                add(branchName)
            } else {
                // Create the branch pointing at the freshly fetched ref.
                add("-b")
                add(branchName)
                add(worktreePath.toString())
                add("FETCH_HEAD")
            }
        }
        val addResult = runGit(
            project = sourceProject,
            workingDir = sourceCheckoutRoot,
            command = GitCommand.WORKTREE,
            parameters = addParameters
        )
        if (addResult.success) {
            return ReconcileOutcome.Prepared(createdByUs = true, branchName = branchName)
        }
        LOG.debug("git worktree add on branch $branchName failed for pull request #$prNumber")
        return classifyBranchOperationFailure(
            sourceProject = sourceProject,
            sourceCheckoutRoot = sourceCheckoutRoot,
            branchName = branchName,
            branchExists = branchExists,
            failureOutput = addResult.combinedOutput
        )
    }

    /**
     * Turns a failed worktree branch operation into a [ReconcileOutcome]. When the source clone is currently on
     * [branchName] (and the branch is a real local branch, not one being freshly created), git refused the checkout
     * because the same branch cannot be checked out twice; that is the user-resolvable collision, mapped to
     * [ReconcileOutcome.BranchCheckedOutInSource]. Every other failure falls through to the generic
     * [ReconcileOutcome.Failed] carrying the raw git output, so unrelated failures are never reclassified.
     */
    private suspend fun classifyBranchOperationFailure(
        sourceProject: Project?,
        sourceCheckoutRoot: Path,
        branchName: String,
        branchExists: Boolean,
        failureOutput: String
    ): ReconcileOutcome {
        val currentBranch = currentBranchOfSource(sourceProject = sourceProject, sourceCheckoutRoot = sourceCheckoutRoot)
        return if (WorktreeBranchCollision.isCollision(currentBranch = currentBranch, prBranch = branchName, branchExists = branchExists)) {
            ReconcileOutcome.BranchCheckedOutInSource(branchName = branchName)
        } else {
            ReconcileOutcome.Failed(output = failureOutput)
        }
    }

    /**
     * Ensures an already-existing worktree is on [branchName]. When the worktree has uncommitted changes the branch is
     * left as-is so the user keeps their in-progress work (D3.1); otherwise it is checked out onto [branchName].
     * Returns null on success, or the failing git output.
     */
    private suspend fun ensureExistingWorktreeOnBranch(sourceProject: Project?, worktreePath: Path, branchName: String): String? {
        val currentBranchResult = runGit(
            project = sourceProject,
            workingDir = worktreePath,
            command = GitCommand.REV_PARSE,
            parameters = listOf("--abbrev-ref", "HEAD")
        )
        val currentBranch = if (currentBranchResult.success) currentBranchResult.combinedOutput.trim() else null
        if (currentBranch == branchName) {
            return null
        }

        val hasUncommittedChanges = readUncommittedChanges(
            project = sourceProject,
            worktreePath = worktreePath
        ) == true
        if (hasUncommittedChanges) {
            LOG.info(
                "Reusing worktree $worktreePath as-is: it has uncommitted changes on ${currentBranch ?: "an unknown branch"}, not switching to $branchName"
            )
            return null
        }

        coroutineContext.ensureActive()
        val checkoutResult = runGit(
            project = sourceProject,
            workingDir = worktreePath,
            command = GitCommand.CHECKOUT,
            parameters = listOf(branchName)
        )
        return if (checkoutResult.success) null else checkoutResult.combinedOutput
    }

    /**
     * Reads the source clone's current branch via `git rev-parse --abbrev-ref HEAD`, mirroring
     * [DiffyBranchCheckoutService.runRevParseProbe]. Returns null when the command fails, when HEAD is detached
     * (`"HEAD"`), or when there is no branch, so the collision check can never match on a non-branch state.
     */
    private suspend fun currentBranchOfSource(sourceProject: Project?, sourceCheckoutRoot: Path): String? {
        val result = runGit(
            project = sourceProject,
            workingDir = sourceCheckoutRoot,
            command = GitCommand.REV_PARSE,
            parameters = listOf("--abbrev-ref", "HEAD")
        )
        if (!result.success) {
            return null
        }
        // combinedOutput is formatted as "$ <command line>\n<stdout>\n<stderr>"; the real branch is the last non-blank
        // line, not the "$ ..." command-line prefix. Extracting the last non-blank line is robust whether or not the
        // runner includes the prefix.
        val branch = result.combinedOutput
            .lineSequence()
            .map { line -> line.trim() }
            .lastOrNull { line -> line.isNotBlank() && !line.startsWith("$ ") }
            ?: return null
        return if (branch == "HEAD") null else branch
    }

    private suspend fun localBranchExists(sourceProject: Project?, sourceCheckoutRoot: Path, branchName: String): Boolean {
        val result = runGit(
            project = sourceProject,
            workingDir = sourceCheckoutRoot,
            command = GitCommand.REV_PARSE,
            parameters = listOf("--verify", "--quiet", "refs/heads/$branchName")
        )
        return result.success
    }

    private fun cleanupPartialWorktree(sourceProject: Project?, sourceCheckoutRoot: Path, worktreePath: Path) {
        try {
            runGitBlocking(
                project = sourceProject,
                workingDir = sourceCheckoutRoot,
                command = GitCommand.WORKTREE,
                parameters = listOf("remove", "--force", worktreePath.toString())
            )
            runGitBlocking(project = sourceProject, workingDir = sourceCheckoutRoot, command = GitCommand.WORKTREE, parameters = listOf("prune"))
        } catch (exception: Exception) {
            LOG.debug("Could not clean up the partially created worktree at $worktreePath", exception)
        }
    }

    private fun refreshWorktreeInVfs(worktreePath: Path) {
        val virtualFile = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(worktreePath)
        if (virtualFile != null) {
            VfsUtil.markDirtyAndRefresh(false, true, false, virtualFile)
        }
    }

    /**
     * Removes the deleted worktree from Recent Projects so the Welcome screen does not keep a broken entry. Called only
     * after git has removed the worktree, so a failed removal keeps the entry.
     */
    private fun forgetInRecentProjects(worktreePath: Path) {
        LOG.debug("Forgetting removed worktree ${worktreePath.fileName} in recent projects")
        recentProjects.forget(
            worktreePath = worktreePath,
            groupName = DiffyBundle.message("recentProjects.group.name")
        )
    }

    private fun findOpenProjectForPath(path: Path): Project? {
        return openProjectLocator.findOpenProjectForPath(path)
    }

    private suspend fun runGit(
        project: Project?,
        workingDir: Path,
        command: GitCommand,
        parameters: List<String>,
        remoteUrl: String? = null
    ): GitCommandResult {
        coroutineContext.ensureActive()
        return runGitBlocking(project = project, workingDir = workingDir, command = command, parameters = parameters, remoteUrl = remoteUrl)
    }

    private fun runGitBlocking(
        project: Project?,
        workingDir: Path,
        command: GitCommand,
        parameters: List<String>,
        remoteUrl: String? = null
    ): GitCommandResult {
        return gitRunner.run(project = project, workingDir = workingDir, command = command, parameters = parameters, remoteUrl = remoteUrl)
    }

    companion object {
        private val LOG = logger<DiffyWorktreeService>()
        private const val REMOTE_NAME = "origin"
        private const val NO_LOCAL_CHANGES_TO_SAVE = "No local changes to save"

        fun getInstance(): DiffyWorktreeService {
            return ApplicationManager.getApplication().service()
        }

        /**
         * Builds an instance with the git and project-lookup seams stubbed, for unit tests only. Production code must
         * use [getInstance] so the platform owns the single application-service instance and the real implementations
         * are used.
         */
        internal fun forTesting(
            gitRunner: GitCommandRunner,
            openProjectLocator: OpenProjectLocator,
            recentProjects: PullRequestWorktreeRecentProjects = PullRequestWorktreeRecentProjects.getInstance(),
            refreshVfs: (Path) -> Unit = {},
            folderTrash: FolderTrash = DesktopFolderTrash
        ): DiffyWorktreeService {
            return DiffyWorktreeService().apply {
                this.gitRunner = gitRunner
                this.openProjectLocator = openProjectLocator
                this.recentProjects = recentProjects
                this.refreshVfs = refreshVfs
                this.folderTrash = folderTrash
                this.syncEngine = PrBranchSyncEngine(gitRunner = gitRunner, openProjectLocator = openProjectLocator)
            }
        }
    }
}