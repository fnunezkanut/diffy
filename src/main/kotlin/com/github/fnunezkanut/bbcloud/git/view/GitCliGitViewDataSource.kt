package com.github.fnunezkanut.bbcloud.git.view

import com.github.fnunezkanut.bbcloud.git.GitCommandOutput
import com.github.fnunezkanut.bbcloud.git.GitCommandRunner
import com.github.fnunezkanut.bbcloud.git.PrWorktreeBranchNaming
import com.github.fnunezkanut.bbcloud.git.WorktreeEntry
import com.github.fnunezkanut.bbcloud.git.WorktreeListOutput
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import git4idea.commands.GitCommand
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.nio.file.Path
import kotlin.io.path.createTempFile
import kotlin.io.path.deleteIfExists
import kotlin.io.path.writeText
import kotlin.time.TimeSource

/**
 * The production [GitViewDataSource]. Reads run as plain git processes through [processRunner]. Writes (stage,
 * unstage, discard, prune, commit, push, pull, create branch, delete branch, create, apply and drop stash) run
 * through [writeRunner] with the [project], so git4idea's handler runs them and the IDE notices
 * the index change.
 */
class GitCliGitViewDataSource(
    private val project: Project?,
    private val root: Path,
    private val processRunner: GitViewProcessRunner,
    private val writeRunner: GitCommandRunner,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : GitViewDataSource {
    override suspend fun loadCommits(
        scope: HistoryScope,
        order: HistoryOrder,
        limit: Int,
        skip: Int,
        remoteNames: List<String>
    ): GitViewResult<List<GitLogCommit>> {
        val arguments = logArguments(scope = scope, order = order, limit = limit, skip = skip)
        return read(arguments = arguments) { output -> GitLogOutputParser.parse(output = output.stdoutText, remoteNames = remoteNames) }
    }

    override suspend fun loadRemoteNames(): GitViewResult<List<String>> {
        return read(arguments = listOf("remote")) { output ->
            output.stdoutText.lines().map { line -> line.trim() }.filter { line -> line.isNotEmpty() }
        }
    }

    override suspend fun fetchRemote(): GitViewResult<Unit> {
        val remoteNames = when (val result = loadRemoteNames()) {
            is GitViewResult.Success -> {
                result.value
            }
            is GitViewResult.Failure -> {
                LOG.debug("Visual Git background fetch could not list remotes")
                return GitViewResult.Failure(message = BACKGROUND_FETCH_FAILED_MESSAGE)
            }
        }
        val remoteName = GitFetchRemoteSelector.select(remoteNames = remoteNames)
        if (remoteName == null) {
            LOG.debug("Visual Git background fetch skipped: the repository has no remote")
            return GitViewResult.Success(value = Unit)
        }
        val arguments = fetchArguments(remoteName = remoteName)
        if (arguments == null) {
            LOG.debug("Visual Git background fetch refused an unsafe remote name")
            return GitViewResult.Failure(message = BACKGROUND_FETCH_FAILED_MESSAGE)
        }
        return withContext(ioDispatcher) {
            val started = TimeSource.Monotonic.markNow()
            val result = writeRunner.run(
                project = project,
                workingDir = root,
                command = GitCommand.FETCH,
                parameters = arguments,
                remoteUrl = null,
                background = true
            )
            val elapsed = started.elapsedNow().inWholeMilliseconds
            if (result.success) {
                LOG.debug("Visual Git background fetch from '$remoteName' succeeded in ${elapsed}ms")
                GitViewResult.Success(value = Unit)
            } else {
                LOG.debug("Visual Git background fetch from '$remoteName' failed in ${elapsed}ms")
                GitViewResult.Failure(message = BACKGROUND_FETCH_FAILED_MESSAGE)
            }
        }
    }

    override suspend fun loadRemoteUrls(): GitViewResult<Map<String, List<String>>> {
        return read(arguments = listOf("remote", "-v")) { output -> GitRemoteVerboseParser.parse(output = output.stdoutText) }
    }

    override suspend fun loadRemotePushUrls(): GitViewResult<Map<String, String>> {
        return read(arguments = listOf("remote", "-v")) { output -> GitRemoteVerboseParser.parsePushUrls(output = output.stdoutText) }
    }

    override suspend fun loadRefs(remoteNames: List<String>): GitViewResult<List<GitRefEntry>> {
        val arguments = listOf("for-each-ref", "--format=${GitRefsOutputParser.FORMAT}", "refs/heads", "refs/remotes", "refs/tags")
        return read(arguments = arguments) { output -> GitRefsOutputParser.parse(output = output.stdoutText, remoteNames = remoteNames) }
    }

    override suspend fun loadFirstParentHistory(refNames: List<String>, limit: Int): GitViewResult<Set<String>> {
        if (refNames.isEmpty()) {
            return GitViewResult.Success(value = emptySet())
        }
        val arguments = firstParentHistoryArguments(refNames = refNames, limit = limit)
        return read(arguments = arguments) { output ->
            output.stdoutText.lineSequence()
                .map { line -> line.trim() }
                .filter { line -> line.isNotEmpty() }
                .toSet()
        }
    }

    override suspend fun loadUnpushedHashes(remoteNames: List<String>, limit: Int): GitViewResult<Set<String>> {
        if (remoteNames.isEmpty()) {
            return GitViewResult.Success(value = emptySet())
        }
        val result = read(arguments = unpushedArguments(limit = limit)) { output ->
            output.stdoutText.lineSequence()
                .map { line -> line.trim() }
                .filter { line -> line.isNotEmpty() }
                .toSet()
        }
        if (result is GitViewResult.Success) {
            LOG.debug("Visual Git unpushed commits: count=${result.value.size}")
        }
        return result
    }

    override suspend fun loadRemoteOnlyHashes(remoteNames: List<String>, limit: Int): GitViewResult<Set<String>> {
        if (remoteNames.isEmpty()) {
            return GitViewResult.Success(value = emptySet())
        }
        val result = read(arguments = remoteOnlyArguments(limit = limit)) { output ->
            output.stdoutText.lineSequence()
                .map { line -> line.trim() }
                .filter { line -> line.isNotEmpty() }
                .toSet()
        }
        if (result is GitViewResult.Success) {
            LOG.debug("Visual Git remote-only commits: count=${result.value.size}")
        }
        return result
    }

    override suspend fun loadStashes(): GitViewResult<List<GitStashEntry>> {
        return read(arguments = listOf("stash", "list", "--format=${GitStashListParser.FORMAT}")) { output ->
            GitStashListParser.parse(output = output.stdoutText)
        }
    }

    override suspend fun resolveStash(selector: String): GitViewResult<String> {
        if (!isValidStashSelector(value = selector)) {
            LOG.debug("Refusing to resolve an invalid stash selector")
            return GitViewResult.Failure(message = INVALID_STASH_MESSAGE)
        }
        return read(arguments = stashResolveArguments(selector = selector)) { output -> output.stdoutText.trim() }
    }

    override suspend fun applyStash(selector: String): GitViewResult<Unit> {
        return stashWrite(selector = selector, parameters = stashApplyArguments(selector = selector), operation = "apply")
    }

    override suspend fun stash(message: String, paths: List<String>): GitViewResult<Unit> {
        if (paths.isEmpty()) {
            LOG.debug("Refusing to stash without paths")
            return GitViewResult.Failure(message = NO_STASH_PATHS_MESSAGE)
        }
        return withContext(ioDispatcher) {
            val pathspecFile = createTempFile(prefix = "diffy-stash-", suffix = ".pathspec")
            try {
                pathspecFile.writeText(text = stashPathspecFileContent(paths = paths), charset = Charsets.UTF_8)
                val parameters = stashPushArguments(message = message, pathspecFile = pathspecFile)
                val result = writeRunner.run(project = project, workingDir = root, command = GitCommand.STASH, parameters = parameters)
                if (result.success) {
                    GitViewResult.Success(value = Unit)
                } else {
                    LOG.debug("git stash push failed: count=${paths.size}")
                    GitViewResult.Failure(message = deletionFailureMessage(combinedOutput = result.combinedOutput))
                }
            } finally {
                pathspecFile.deleteIfExists()
            }
        }
    }

    override suspend fun dropStash(selector: String): GitViewResult<Unit> {
        return stashWrite(selector = selector, parameters = stashDropArguments(selector = selector), operation = "drop")
    }

    override suspend fun loadStatus(): GitViewResult<GitStatusSnapshot> {
        return read(arguments = listOf("status") + GitStatusPorcelainV2Parser.ARGUMENTS) { output ->
            GitStatusPorcelainV2Parser.parse(output = output.stdoutText)
        }
    }

    override suspend fun loadWorktrees(): GitViewResult<List<WorktreeEntry>> {
        return read(arguments = listOf("worktree", "list", "--porcelain")) { output ->
            WorktreeListOutput.entries(porcelainOutput = output.stdoutText)
        }
    }

    override suspend fun stage(paths: List<String>): GitViewResult<Unit> {
        return write(command = GitCommand.ADD, prefix = listOf("-A", "--"), paths = paths)
    }

    override suspend fun unstage(paths: List<String>, isInitialRepository: Boolean): GitViewResult<Unit> {
        return if (isInitialRepository) {
            write(command = GitCommand.RM, prefix = listOf("--cached", "-r", "-q", "--"), paths = paths)
        } else {
            write(command = GitCommand.RESTORE, prefix = listOf("--staged", "--"), paths = paths)
        }
    }

    override suspend fun discardChanges(paths: List<String>): GitViewResult<Unit> {
        return write(command = GitCommand.RESTORE, prefix = DISCARD_PREFIX, paths = paths)
    }

    override suspend fun loadPathsInRevision(revision: String, paths: List<String>): GitViewResult<Set<String>> {
        if (paths.isEmpty()) {
            return GitViewResult.Success(value = emptySet())
        }
        if (!isValidRefArgument(value = revision)) {
            LOG.debug("Refusing to list paths in an invalid revision")
            return GitViewResult.Failure(message = "Invalid revision")
        }
        return withContext(ioDispatcher) {
            val existing = mutableSetOf<String>()
            for (chunk in paths.chunked(MAX_PATHS_PER_COMMAND)) {
                val output = processRunner.run(workingDir = root, arguments = lsTreeArguments(revision = revision, paths = chunk))
                if (!output.success) {
                    return@withContext failure(command = "ls-tree", output = output)
                }
                existing += output.stdoutText.split('\u0000').filter { path -> path.isNotEmpty() }
            }
            GitViewResult.Success(value = existing)
        }
    }

    override suspend fun pruneWorktrees(): GitViewResult<Unit> {
        return withContext(ioDispatcher) {
            val result = writeRunner.run(project = project, workingDir = root, command = GitCommand.WORKTREE, parameters = listOf("prune"))
            if (result.success) {
                GitViewResult.Success(value = Unit)
            } else {
                LOG.debug("git worktree prune failed")
                GitViewResult.Failure(message = GitCommandOutput.lastOutputLine(result.combinedOutput).orEmpty())
            }
        }
    }

    override suspend fun loadCommitAuthor(): GitViewResult<GitCommitAuthor> {
        return withContext(ioDispatcher) {
            val name = readConfig(key = "user.name")
            val email = readConfig(key = "user.email")
            if (name is GitViewResult.Failure) {
                return@withContext name
            }
            if (email is GitViewResult.Failure) {
                return@withContext email
            }
            GitViewResult.Success(
                value = GitCommitAuthor(
                    name = (name as GitViewResult.Success).value,
                    email = (email as GitViewResult.Success).value
                )
            )
        }
    }

    override suspend fun loadCommitDetail(hash: String): GitViewResult<GitCommitDetail> {
        if (!COMMIT_HASH.matches(hash)) {
            LOG.debug("Refusing to read the detail of an invalid commit hash")
            return GitViewResult.Failure(message = "Invalid commit hash")
        }
        return coroutineScope {
            val message = async { read(arguments = commitMessageArguments(hash = hash)) { output -> output.stdoutText.trimEnd('\n', '\r') } }
            val files = async { read(arguments = commitFilesArguments(hash = hash)) { output -> GitCommitFilesParser.parse(output = output.stdoutText) } }
            val loadedMessage = message.await()
            val loadedFiles = files.await()
            when {
                loadedMessage is GitViewResult.Failure -> {
                    loadedMessage
                }
                loadedFiles is GitViewResult.Failure -> {
                    loadedFiles
                }
                else -> {
                    val detail = GitCommitDetail(
                        message = (loadedMessage as GitViewResult.Success).value,
                        files = (loadedFiles as GitViewResult.Success).value
                    )
                    LOG.debug("Loaded a commit detail: files=${detail.files.size}, messageLength=${detail.message.length}")
                    GitViewResult.Success(value = detail)
                }
            }
        }
    }

    override suspend fun commit(message: String): GitViewResult<Int> {
        return withContext(ioDispatcher) {
            val messageFile = createTempFile(prefix = "diffy-commit-", suffix = ".txt")
            try {
                messageFile.writeText(text = message, charset = Charsets.UTF_8)
                val parameters = commitArguments(messageFile = messageFile)
                val result = writeRunner.run(project = project, workingDir = root, command = GitCommand.COMMIT, parameters = parameters)
                if (result.success) {
                    GitViewResult.Success(value = committedFileCount())
                } else {
                    LOG.debug("git commit failed")
                    GitViewResult.Failure(message = GitCommandOutput.lastOutputLine(result.combinedOutput).orEmpty())
                }
            } finally {
                messageFile.deleteIfExists()
            }
        }
    }

    /** Best effort count of the files in the new `HEAD`; 0 when the read fails, so a successful commit still reports success. */
    private fun committedFileCount(): Int {
        val output = processRunner.run(workingDir = root, arguments = commitFilesArguments(hash = "HEAD"))
        if (!output.success) {
            LOG.debug("git show after commit failed: exitCode=${output.exitCode}, timedOut=${output.timedOut}")
            return 0
        }
        return GitCommitFilesParser.parse(output = output.stdoutText).size
    }

    override suspend fun push(remote: String, branch: String, setUpstream: Boolean): GitViewResult<Unit> {
        if (PrWorktreeBranchNaming.isAnyPullRequestAlias(branchName = branch)) {
            LOG.info("Refusing to push the local review branch '$branch' to $remote")
            return GitViewResult.Failure(message = aliasPushRefusedMessage(branchName = branch))
        }
        val urls = loadRemoteUrls()
        val remoteUrl = (urls as? GitViewResult.Success)?.value?.get(remote)?.firstOrNull()
        return withContext(ioDispatcher) {
            val parameters = pushArguments(remote = remote, branch = branch, setUpstream = setUpstream)
            val result = writeRunner.run(project = project, workingDir = root, command = GitCommand.PUSH, parameters = parameters, remoteUrl = remoteUrl)
            if (result.success) {
                GitViewResult.Success(value = Unit)
            } else {
                LOG.debug("git push failed: setUpstream=$setUpstream")
                GitViewResult.Failure(message = GitCommandOutput.lastOutputLine(result.combinedOutput).orEmpty())
            }
        }
    }

    override suspend fun pull(remote: String, branch: String): GitViewResult<GitPullOutcome> {
        val parameters = pullArguments(remote = remote, branch = branch)
        if (parameters == null) {
            LOG.debug("Refusing to pull with an invalid remote or branch name")
            return GitViewResult.Failure(message = "Invalid branch name")
        }
        val urls = loadRemoteUrls()
        val remoteUrl = (urls as? GitViewResult.Success)?.value?.get(remote)?.firstOrNull()
        return withContext(ioDispatcher) {
            val started = TimeSource.Monotonic.markNow()
            val result = writeRunner.run(
                project = project,
                workingDir = root,
                command = GitCommand.PULL,
                parameters = parameters,
                remoteUrl = remoteUrl
            )
            val elapsed = started.elapsedNow().inWholeMilliseconds
            if (result.success) {
                LOG.debug("git pull succeeded in ${elapsed}ms")
                GitViewResult.Success(value = GitPullOutcome(upToDate = isAlreadyUpToDate(output = result.combinedOutput)))
            } else {
                LOG.debug("git pull failed in ${elapsed}ms")
                GitViewResult.Failure(message = GitCommandOutput.lastOutputLine(result.combinedOutput).orEmpty())
            }
        }
    }

    override suspend fun pushBranches(remote: String, branches: List<GitPushBranch>, pushAllTags: Boolean): GitViewResult<GitPushOutcome> {
        val names = listOf(remote) + branches.flatMap { branch -> listOf(branch.local, branch.remoteBranch) }
        if (names.any { name -> !isValidRefArgument(value = name) }) {
            LOG.debug("Refusing to push with an invalid remote or branch name")
            return GitViewResult.Failure(message = "Invalid branch name")
        }
        if (branches.isEmpty() && !pushAllTags) {
            return GitViewResult.Success(value = GitPushOutcome(refs = emptyList(), trackingFailures = emptyList(), tagsPushed = null))
        }
        val refused = branches.map { branch -> branch.remoteBranch }
            .firstOrNull { remoteBranch -> PrWorktreeBranchNaming.isAnyPullRequestAlias(branchName = remoteBranch) }
        if (refused != null) {
            LOG.info("Refusing to push to the local review branch '$refused' on $remote")
            return GitViewResult.Failure(message = aliasPushRefusedMessage(branchName = refused))
        }
        val urls = loadRemotePushUrls()
        val remoteUrl = (urls as? GitViewResult.Success)?.value?.get(remote)
        return withContext(ioDispatcher) {
            var refs = emptyList<GitPushRefStatus>()
            if (branches.isNotEmpty()) {
                val parameters = pushBranchesArguments(remote = remote, branches = branches)
                val result = writeRunner.run(
                    project = project,
                    workingDir = root,
                    command = GitCommand.PUSH,
                    parameters = parameters,
                    remoteUrl = remoteUrl
                )
                refs = GitPushPorcelainParser.parse(combinedOutput = result.combinedOutput)
                if (refs.isEmpty() && !result.success) {
                    LOG.debug("Visual Git branch push failed without per-ref results: branches=${branches.size}")
                    return@withContext GitViewResult.Failure(
                        message = GitCommandOutput.lastOutputLine(result.combinedOutput).orEmpty()
                    )
                }
            }
            val trackingFailures = mutableListOf<String>()
            for (branch in branches) {
                val accepted = refs.firstOrNull { ref -> ref.localBranch == branch.local }?.accepted == true
                if (!accepted || !branch.setUpstream) {
                    continue
                }
                currentCoroutineContext().ensureActive()
                val tracking = writeRunner.run(
                    project = project,
                    workingDir = root,
                    command = GitCommand.BRANCH,
                    parameters = setUpstreamArguments(remote = remote, branch = branch)
                )
                if (!tracking.success) {
                    trackingFailures += branch.local
                }
            }
            if (trackingFailures.isNotEmpty()) {
                LOG.debug("Visual Git could not set tracking for ${trackingFailures.size} pushed branches")
            }
            val tagsPushed = if (pushAllTags) {
                currentCoroutineContext().ensureActive()
                val result = writeRunner.run(
                    project = project,
                    workingDir = root,
                    command = GitCommand.PUSH,
                    parameters = pushAllTagsArguments(remote = remote),
                    remoteUrl = remoteUrl
                )
                result.success
            } else {
                null
            }
            GitViewResult.Success(
                value = GitPushOutcome(refs = refs, trackingFailures = trackingFailures, tagsPushed = tagsPushed)
            )
        }
    }

    override suspend fun deleteLocalBranch(name: String, force: Boolean): GitViewResult<Unit> {
        if (!isValidRefArgument(value = name)) {
            LOG.debug("Refusing to delete a branch with an invalid name")
            return GitViewResult.Failure(message = "Invalid branch name")
        }
        return withContext(ioDispatcher) {
            val parameters = deleteBranchArguments(name = name, force = force)
            val result = writeRunner.run(project = project, workingDir = root, command = GitCommand.BRANCH, parameters = parameters)
            if (result.success) {
                GitViewResult.Success(value = Unit)
            } else {
                LOG.debug("git branch delete failed: force=$force")
                GitViewResult.Failure(message = deletionFailureMessage(combinedOutput = result.combinedOutput))
            }
        }
    }

    override suspend fun deleteRemoteBranch(remote: String, branch: String): GitViewResult<Unit> {
        if (!isValidRefArgument(value = remote) || !isValidRefArgument(value = branch)) {
            LOG.debug("Refusing to delete a remote branch with an invalid name")
            return GitViewResult.Failure(message = "Invalid remote branch name")
        }
        val urls = loadRemoteUrls()
        val remoteUrl = (urls as? GitViewResult.Success)?.value?.get(remote)?.firstOrNull()
        return withContext(ioDispatcher) {
            val parameters = deleteRemoteBranchArguments(remote = remote, branch = branch)
            val result = writeRunner.run(project = project, workingDir = root, command = GitCommand.PUSH, parameters = parameters, remoteUrl = remoteUrl)
            when {
                result.success -> {
                    GitViewResult.Success(value = Unit)
                }
                remoteBranchIsGone(remote = remote, branch = branch, remoteUrl = remoteUrl) -> {
                    LOG.debug("The remote branch was already gone; removing the stale remote-tracking ref")
                    removeRemoteTrackingRef(remote = remote, branch = branch)
                    GitViewResult.Success(value = Unit)
                }
                else -> {
                    LOG.debug("git push --delete failed")
                    GitViewResult.Failure(message = deletionFailureMessage(combinedOutput = result.combinedOutput))
                }
            }
        }
    }

    override suspend fun renameRemoteBranch(remote: String, oldBranch: String, newBranch: String, localBranch: String): GitViewResult<RemoteRenameOutcome> {
        if (!isValidRefArgument(value = remote) ||
            !isValidRefArgument(value = oldBranch) ||
            !isValidBranchName(name = newBranch) ||
            !isValidRefArgument(value = localBranch)
        ) {
            LOG.debug("Refusing to rename a remote branch with invalid names")
            return GitViewResult.Failure(message = "Invalid remote branch name")
        }
        val pushUrls = loadRemotePushUrls()
        val pushUrl = (pushUrls as? GitViewResult.Success)?.value?.get(remote)
        val fetchUrls = loadRemoteUrls()
        val fetchUrl = (fetchUrls as? GitViewResult.Success)?.value?.get(remote)?.firstOrNull()
        return withContext(ioDispatcher) {
            val fetchResult = writeRunner.run(
                project = project,
                workingDir = root,
                command = GitCommand.FETCH,
                parameters = fetchRemoteBranchArguments(remote = remote, branch = oldBranch),
                remoteUrl = fetchUrl
            )
            LOG.debug("Visual Git rename remote fetch succeeded=${fetchResult.success}")
            if (!fetchResult.success) {
                return@withContext GitViewResult.Success(
                    value = RemoteRenameOutcome.NotCopied(
                        reason = deletionFailureMessage(combinedOutput = fetchResult.combinedOutput)
                    )
                )
            }
            val trackingRef = remoteTrackingRef(remote = remote, branch = oldBranch)
            val commitResult = read(arguments = listOf("rev-parse", "--verify", trackingRef)) { output ->
                output.stdoutText.trim()
            }
            if (commitResult is GitViewResult.Failure) {
                LOG.debug("Visual Git rename remote commit lookup succeeded=false")
                return@withContext GitViewResult.Success(value = RemoteRenameOutcome.NotCopied(reason = commitResult.message))
            }
            val commitHash = (commitResult as GitViewResult.Success).value
            LOG.debug("Visual Git rename remote commit lookup succeeded=true")
            currentCoroutineContext().ensureActive()
            val copyResult = writeRunner.run(
                project = project,
                workingDir = root,
                command = GitCommand.PUSH,
                parameters = copyRemoteBranchArguments(remote = remote, commitHash = commitHash, newBranch = newBranch),
                remoteUrl = pushUrl
            )
            val copyStatuses = GitPushPorcelainParser.parse(combinedOutput = copyResult.combinedOutput)
            val copyAccepted = copyStatuses.singleOrNull()?.accepted == true
            LOG.debug("Visual Git rename remote copy succeeded=$copyAccepted")
            if (!copyAccepted) {
                val reason = copyStatuses.singleOrNull()?.summary?.takeIf { summary -> summary.isNotBlank() }
                    ?: GitCommandOutput.lastOutputLine(combinedOutput = copyResult.combinedOutput).orEmpty()
                return@withContext GitViewResult.Success(value = RemoteRenameOutcome.NotCopied(reason = reason))
            }
            currentCoroutineContext().ensureActive()
            val deleteResult = writeRunner.run(
                project = project,
                workingDir = root,
                command = GitCommand.PUSH,
                parameters = deleteRemoteBranchWithLeaseArguments(
                    remote = remote,
                    branch = oldBranch,
                    commitHash = commitHash
                ),
                remoteUrl = pushUrl
            )
            val deleteStatuses = GitPushPorcelainParser.parse(combinedOutput = deleteResult.combinedOutput)
            val deleteAccepted = deleteStatuses.singleOrNull()?.accepted == true
            LOG.debug("Visual Git rename remote delete succeeded=$deleteAccepted")
            if (!deleteAccepted) {
                if (remoteBranchIsGone(remote = remote, branch = oldBranch, remoteUrl = pushUrl)) {
                    LOG.debug("Visual Git rename remote old branch was already gone")
                    removeRemoteTrackingRef(remote = remote, branch = oldBranch)
                } else {
                    val reason = deleteStatuses.singleOrNull()?.summary?.takeIf { summary -> summary.isNotBlank() }
                        ?: GitCommandOutput.lastOutputLine(combinedOutput = deleteResult.combinedOutput).orEmpty()
                    return@withContext GitViewResult.Success(value = RemoteRenameOutcome.OldKept(reason = reason))
                }
            }
            val upstreamResult = writeRunner.run(
                project = project,
                workingDir = root,
                command = GitCommand.BRANCH,
                parameters = setUpstreamToArguments(
                    remote = remote,
                    remoteBranch = newBranch,
                    localBranch = localBranch
                )
            )
            LOG.debug("Visual Git rename remote upstream succeeded=${upstreamResult.success}")
            if (!upstreamResult.success) {
                return@withContext GitViewResult.Success(
                    value = RemoteRenameOutcome.UpstreamNotSet(
                        reason = deletionFailureMessage(combinedOutput = upstreamResult.combinedOutput)
                    )
                )
            }
            GitViewResult.Success(value = RemoteRenameOutcome.Renamed)
        }
    }

    override suspend fun createBranch(name: String, startPoint: String, checkout: Boolean): GitViewResult<Unit> {
        if (!isValidBranchName(name = name)) {
            LOG.debug("Refusing to create a branch with an invalid name")
            return GitViewResult.Failure(message = "Invalid branch name")
        }
        if (!isValidRefArgument(value = startPoint)) {
            LOG.debug("Refusing to create a branch from an invalid start point")
            return GitViewResult.Failure(message = "Invalid start point")
        }
        return withContext(ioDispatcher) {
            val command = if (checkout) GitCommand.CHECKOUT else GitCommand.BRANCH
            val parameters = if (checkout) {
                branchCheckoutArguments(name = name, startPoint = startPoint)
            } else {
                branchCreateArguments(name = name, startPoint = startPoint)
            }
            val result = writeRunner.run(project = project, workingDir = root, command = command, parameters = parameters)
            if (result.success) {
                GitViewResult.Success(value = Unit)
            } else {
                LOG.debug("git branch create failed: checkout=$checkout")
                GitViewResult.Failure(message = deletionFailureMessage(combinedOutput = result.combinedOutput))
            }
        }
    }

    override suspend fun renameBranch(oldName: String, newName: String): GitViewResult<Unit> {
        if (!isValidRefArgument(value = oldName) || !isValidBranchName(name = newName)) {
            LOG.debug("Refusing to rename a branch with an invalid name")
            return GitViewResult.Failure(message = "Invalid branch name")
        }
        return withContext(ioDispatcher) {
            val result = writeRunner.run(
                project = project,
                workingDir = root,
                command = GitCommand.BRANCH,
                parameters = renameBranchArguments(oldName = oldName, newName = newName)
            )
            LOG.debug("git branch rename succeeded=${result.success}")
            if (result.success) {
                GitViewResult.Success(value = Unit)
            } else {
                GitViewResult.Failure(message = deletionFailureMessage(combinedOutput = result.combinedOutput))
            }
        }
    }

    override suspend fun createTag(name: String, commitHash: String): GitViewResult<Unit> {
        if (!isValidTagName(name = name)) {
            LOG.debug("Refusing to create a tag with an invalid name")
            return GitViewResult.Failure(message = "Invalid tag name")
        }
        if (!COMMIT_HASH.matches(commitHash)) {
            LOG.debug("Refusing to create a tag at an invalid commit hash")
            return GitViewResult.Failure(message = "Invalid tag target")
        }
        return withContext(ioDispatcher) {
            val result = writeRunner.run(
                project = project,
                workingDir = root,
                command = GitCommand.TAG,
                parameters = tagCreateArguments(name = name, commitHash = commitHash)
            )
            if (result.success) {
                GitViewResult.Success(value = Unit)
            } else {
                LOG.debug("git tag failed")
                GitViewResult.Failure(message = deletionFailureMessage(combinedOutput = result.combinedOutput))
            }
        }
    }

    override suspend fun deleteLocalTag(name: String): GitViewResult<Unit> {
        if (!isValidTagName(name = name)) {
            LOG.debug("Refusing to delete a tag with an invalid name")
            return GitViewResult.Failure(message = "Invalid tag name")
        }
        return withContext(ioDispatcher) {
            val result = writeRunner.run(
                project = project,
                workingDir = root,
                command = GitCommand.TAG,
                parameters = deleteTagArguments(name = name)
            )
            if (result.success) {
                GitViewResult.Success(value = Unit)
            } else {
                LOG.debug("git tag delete failed")
                GitViewResult.Failure(message = deletionFailureMessage(combinedOutput = result.combinedOutput))
            }
        }
    }

    override suspend fun deleteRemoteTag(remote: String, name: String): GitViewResult<Unit> {
        if (!isValidRefArgument(value = remote) || !isValidTagName(name = name)) {
            LOG.debug("Refusing to delete a remote tag with an invalid name")
            return GitViewResult.Failure(message = "Invalid remote tag name")
        }
        val urls = loadRemoteUrls()
        val remoteUrl = (urls as? GitViewResult.Success)?.value?.get(remote)?.firstOrNull()
        return withContext(ioDispatcher) {
            val parameters = deleteRemoteTagArguments(remote = remote, name = name)
            val result = writeRunner.run(project = project, workingDir = root, command = GitCommand.PUSH, parameters = parameters, remoteUrl = remoteUrl)
            when {
                result.success -> {
                    GitViewResult.Success(value = Unit)
                }
                remoteTagIsGone(remote = remote, name = name, remoteUrl = remoteUrl) -> {
                    LOG.debug("The remote tag was already gone")
                    GitViewResult.Success(value = Unit)
                }
                else -> {
                    LOG.debug("git push --delete of a tag failed")
                    GitViewResult.Failure(message = deletionFailureMessage(combinedOutput = result.combinedOutput))
                }
            }
        }
    }

    /** True only when `git ls-remote` succeeded and found no such tag; a failed lookup is inconclusive. */
    private fun remoteTagIsGone(remote: String, name: String, remoteUrl: String?): Boolean {
        val lookup = writeRunner.run(
            project = project,
            workingDir = root,
            command = GitCommand.LS_REMOTE,
            parameters = remoteTagLookupArguments(remote = remote, name = name),
            remoteUrl = remoteUrl
        )
        return lookup.success && GitCommandOutput.withoutCommandLine(combinedOutput = lookup.combinedOutput).isBlank()
    }

    override suspend fun checkoutBranch(name: String): GitViewResult<Unit> {
        if (!isValidBranchName(name = name)) {
            LOG.debug("Refusing to check out an invalid branch name")
            return GitViewResult.Failure(message = "Invalid branch name")
        }
        return withContext(ioDispatcher) {
            val result = writeRunner.run(
                project = project,
                workingDir = root,
                command = GitCommand.CHECKOUT,
                parameters = branchSwitchArguments(name = name)
            )
            if (result.success) {
                GitViewResult.Success(value = Unit)
            } else {
                LOG.debug("git checkout branch failed")
                GitViewResult.Failure(message = deletionFailureMessage(combinedOutput = result.combinedOutput))
            }
        }
    }

    override suspend fun checkoutDetached(): GitViewResult<Unit> {
        return withContext(ioDispatcher) {
            val result = writeRunner.run(
                project = project,
                workingDir = root,
                command = GitCommand.CHECKOUT,
                parameters = DETACH_ARGUMENTS
            )
            if (result.success) {
                GitViewResult.Success(value = Unit)
            } else {
                LOG.debug("git checkout --detach failed")
                GitViewResult.Failure(message = deletionFailureMessage(combinedOutput = result.combinedOutput))
            }
        }
    }

    override suspend fun loadBranchMergeState(branch: String, target: String): BranchMergeState {
        if (!isValidRefArgument(value = branch) || !isValidRefArgument(value = target)) {
            LOG.debug("Refusing to check the merge state of a branch with an invalid name")
            return BranchMergeState.UNKNOWN
        }
        return withContext(ioDispatcher) {
            val output = processRunner.run(workingDir = root, arguments = mergeStateArguments(branch = branch, target = target))
            when {
                output.success -> {
                    BranchMergeState.MERGED
                }
                !output.timedOut && output.exitCode == NOT_ANCESTOR_EXIT_CODE -> {
                    BranchMergeState.UNMERGED
                }
                else -> {
                    LOG.debug("git merge-base failed: exitCode=${output.exitCode}, timedOut=${output.timedOut}")
                    BranchMergeState.UNKNOWN
                }
            }
        }
    }

    /** True only when `git ls-remote` succeeded and found no such branch; a failed lookup is inconclusive. */
    private fun remoteBranchIsGone(remote: String, branch: String, remoteUrl: String?): Boolean {
        val lookup = writeRunner.run(
            project = project,
            workingDir = root,
            command = GitCommand.LS_REMOTE,
            parameters = remoteBranchLookupArguments(remote = remote, branch = branch),
            remoteUrl = remoteUrl
        )
        return lookup.success && GitCommandOutput.withoutCommandLine(combinedOutput = lookup.combinedOutput).isBlank()
    }

    /** Best effort: the next fetch with prune removes a ref that this could not delete. */
    private fun removeRemoteTrackingRef(remote: String, branch: String) {
        val result = writeRunner.run(
            project = project,
            workingDir = root,
            command = GitCommand.BRANCH,
            parameters = deleteRemoteTrackingRefArguments(remote = remote, branch = branch)
        )
        if (!result.success) {
            LOG.debug("Removing the stale remote-tracking ref failed")
        }
    }

    /** Runs `git stash` with [parameters] through the write runner; an invalid [selector] fails without running git. */
    private suspend fun stashWrite(selector: String, parameters: List<String>, operation: String): GitViewResult<Unit> {
        if (!isValidStashSelector(value = selector)) {
            LOG.debug("Refusing to $operation an invalid stash selector")
            return GitViewResult.Failure(message = INVALID_STASH_MESSAGE)
        }
        return withContext(ioDispatcher) {
            val result = writeRunner.run(project = project, workingDir = root, command = GitCommand.STASH, parameters = parameters)
            if (result.success) {
                GitViewResult.Success(value = Unit)
            } else {
                LOG.debug("git stash $operation failed")
                GitViewResult.Failure(message = deletionFailureMessage(combinedOutput = result.combinedOutput))
            }
        }
    }

    /** One git config value; a key that is not set (exit code 1) gives an empty string. */
    private fun readConfig(key: String): GitViewResult<String> {
        val output = processRunner.run(workingDir = root, arguments = listOf("config", "--get", key))
        return when {
            output.success -> GitViewResult.Success(value = output.stdoutText.trim())
            output.exitCode == CONFIG_KEY_MISSING_EXIT_CODE && !output.timedOut -> GitViewResult.Success(value = "")
            else -> failure(command = "config", output = output)
        }
    }

    private suspend fun <T> read(arguments: List<String>, parse: (GitProcessOutput) -> T): GitViewResult<T> {
        return withContext(ioDispatcher) {
            val output = processRunner.run(workingDir = root, arguments = arguments)
            if (output.success) {
                GitViewResult.Success(value = parse(output))
            } else {
                failure(command = arguments.first(), output = output)
            }
        }
    }

    /** Splits [paths] into chunks so a large selection stays under the command line length limit. */
    private suspend fun write(command: GitCommand, prefix: List<String>, paths: List<String>): GitViewResult<Unit> {
        if (paths.isEmpty()) {
            return GitViewResult.Success(value = Unit)
        }
        return withContext(ioDispatcher) {
            for (chunk in paths.chunked(MAX_PATHS_PER_COMMAND)) {
                val result = writeRunner.run(project = project, workingDir = root, command = command, parameters = prefix + chunk)
                if (!result.success) {
                    LOG.debug("git ${command.name()} failed for ${chunk.size} paths")
                    return@withContext GitViewResult.Failure(message = GitCommandOutput.lastOutputLine(result.combinedOutput).orEmpty())
                }
            }
            GitViewResult.Success(value = Unit)
        }
    }

    private fun failure(command: String, output: GitProcessOutput): GitViewResult.Failure {
        LOG.debug("git $command failed: exitCode=${output.exitCode}, timedOut=${output.timedOut}")
        val message = if (output.timedOut) {
            "git $command timed out"
        } else {
            output.stderr.lineSequence().map { line -> line.trim() }.lastOrNull { line -> line.isNotEmpty() } ?: "git $command failed"
        }
        return GitViewResult.Failure(message = message)
    }

    companion object {
        private val LOG = logger<GitCliGitViewDataSource>()
        internal const val MAX_PATHS_PER_COMMAND = 200
        private const val CONFIG_KEY_MISSING_EXIT_CODE = 1
        private const val NOT_ANCESTOR_EXIT_CODE = 1
        private val COMMIT_HASH = Regex("^[0-9a-fA-F]{7,64}$")
        private val STASH_SELECTOR = Regex("^stash@\\{[0-9]+\\}$")
        private const val INVALID_STASH_MESSAGE = "Invalid stash"
        private const val NO_STASH_PATHS_MESSAGE = "No files to stash"
        private const val BACKGROUND_FETCH_FAILED_MESSAGE = "Background fetch failed"
        private const val LITERAL_PATHSPEC_PREFIX = ":(literal)"

        /** Refusal for a push whose target is a separate local pull request review branch. */
        private fun aliasPushRefusedMessage(branchName: String): String {
            return "Diffy does not push '$branchName' to the remote. " +
                "Set its upstream to the pull request branch, or push with git push origin HEAD:<branch>."
        }

        /** Restores both the index and working tree from HEAD; never pass an added or untracked path to it. */
        internal val DISCARD_PREFIX = listOf("--source=HEAD", "--staged", "--worktree", "--")

        /** The `git ls-tree` arguments that list which [paths] exist in [revision]. The trailing `--` is required. */
        internal fun lsTreeArguments(revision: String, paths: List<String>): List<String> {
            return listOf("ls-tree", "-r", "-z", "--name-only", revision, "--") + paths
        }

        /** True only for a stash reference such as `stash@{0}`; anything else could be read by git as an option or another ref. */
        internal fun isValidStashSelector(value: String): Boolean {
            return STASH_SELECTOR.matches(value)
        }

        /** The `git rev-parse` arguments that print the commit hash a stash [selector] points at. */
        internal fun stashResolveArguments(selector: String): List<String> {
            return listOf("rev-parse", "--verify", "--quiet", "$selector^{commit}")
        }

        /** The `git stash` arguments that apply [selector] and keep the entry. */
        internal fun stashApplyArguments(selector: String): List<String> {
            return listOf("apply", selector)
        }

        /** The `git stash` arguments that delete the entry [selector]. */
        internal fun stashDropArguments(selector: String): List<String> {
            return listOf("drop", selector)
        }

        /** The `git stash push` arguments: the optional message, then the NUL-separated pathspec file. */
        internal fun stashPushArguments(message: String, pathspecFile: Path): List<String> {
            val messageArguments = if (message.isBlank()) emptyList() else listOf("-m", message)
            return listOf("push") + messageArguments + listOf("--pathspec-from-file=$pathspecFile", "--pathspec-file-nul")
        }

        /** The pathspec file content: every path as a literal pathspec, each followed by a NUL byte. */
        internal fun stashPathspecFileContent(paths: List<String>): String {
            return paths.joinToString(separator = "") { path -> "$LITERAL_PATHSPEC_PREFIX$path\u0000" }
        }

        /** False for a blank value or one that starts with `-`, which git would read as an option. */
        internal fun isValidRefArgument(value: String): Boolean {
            return value.isNotBlank() && !value.startsWith("-")
        }

        /**
         * The `git pull --no-edit` arguments for [remote] and [branch], or null when either is unsafe as a positional
         * argument. No merge or rebase option is passed so the user's pull config decides.
         */
        internal fun pullArguments(remote: String, branch: String): List<String>? {
            if (!isValidRefArgument(value = remote) || !isValidRefArgument(value = branch)) {
                return null
            }
            return listOf("--no-edit", remote, branch)
        }

        /** True when git said there was nothing new to merge, rebase or fast-forward. */
        internal fun isAlreadyUpToDate(output: String): Boolean {
            val lower = output.lowercase()
            if ("already up to date" in lower || "already up-to-date" in lower) {
                return true
            }
            return Regex("current branch .* is up to date").containsMatchIn(lower)
        }

        /** The `git fetch` arguments for [remoteName], or null when it is unsafe as a positional argument. */
        internal fun fetchArguments(remoteName: String): List<String>? {
            if (!GitFetchRemoteSelector.isSafeArgument(remoteName = remoteName)) {
                return null
            }
            return listOf("--prune", "--", remoteName)
        }

        /** The `git tag` arguments that create lightweight tag [name] at [commitHash], with no force option. */
        internal fun tagCreateArguments(name: String, commitHash: String): List<String> {
            return listOf(name, commitHash)
        }

        /** The `git tag` arguments that delete the local tag [name]. */
        internal fun deleteTagArguments(name: String): List<String> {
            return listOf("-d", name)
        }

        /** The `git push` arguments that delete tag [name] on [remote]. */
        internal fun deleteRemoteTagArguments(remote: String, name: String): List<String> {
            return listOf(remote, "--delete", "refs/tags/$name")
        }

        /** The `git ls-remote` arguments that list tag [name] on [remote]; no output line means the tag does not exist there. */
        internal fun remoteTagLookupArguments(remote: String, name: String): List<String> {
            return listOf("--tags", remote, "refs/tags/$name")
        }

        /** The `git branch` arguments that create [name] at [startPoint] without checking it out. */
        internal fun branchCreateArguments(name: String, startPoint: String): List<String> {
            return listOf(name, startPoint)
        }

        /** The `git checkout` arguments that create [name] at [startPoint] and check it out. */
        internal fun branchCheckoutArguments(name: String, startPoint: String): List<String> {
            return listOf("-b", name, startPoint)
        }

        /** The `git checkout` arguments that detach HEAD at the current commit. */
        private val DETACH_ARGUMENTS: List<String> = listOf("--detach")

        /** The `git checkout` arguments that check out the existing local [name] without creating or forcing it. */
        internal fun branchSwitchArguments(name: String): List<String> {
            return listOf(name)
        }

        /** The `git branch` arguments that delete [name]: `-d` refuses an unmerged branch, `-D` (when [force]) does not. */
        internal fun deleteBranchArguments(name: String, force: Boolean): List<String> {
            return listOf(if (force) "-D" else "-d", name)
        }

        /** The `git branch -m` arguments that rename [oldName] to [newName]; never uses `-M`. */
        internal fun renameBranchArguments(oldName: String, newName: String): List<String> {
            return listOf("-m", oldName, newName)
        }

        /** The `git fetch` arguments that update the remote-tracking ref of [branch] on [remote]. */
        internal fun fetchRemoteBranchArguments(remote: String, branch: String): List<String> {
            return listOf("--no-tags", remote, "refs/heads/$branch")
        }

        /** The remote-tracking ref of [branch] on [remote]. */
        internal fun remoteTrackingRef(remote: String, branch: String): String {
            return "refs/remotes/$remote/$branch"
        }

        /**
         * The `git push` arguments that copy [commitHash] to [newBranch] on [remote]. The empty lease requires the
         * target not to exist; a non-empty lease would mean a force push.
         */
        internal fun copyRemoteBranchArguments(remote: String, commitHash: String, newBranch: String): List<String> {
            return listOf(
                "--porcelain",
                "--force-with-lease=refs/heads/$newBranch:",
                remote,
                "$commitHash:refs/heads/$newBranch"
            )
        }

        /**
         * The `git push` arguments that delete [branch] on [remote] only when it still points at [commitHash].
         */
        internal fun deleteRemoteBranchWithLeaseArguments(remote: String, branch: String, commitHash: String): List<String> {
            return listOf(
                "--porcelain",
                "--force-with-lease=refs/heads/$branch:$commitHash",
                remote,
                "--delete",
                "refs/heads/$branch"
            )
        }

        /** The local `git branch` arguments that point [localBranch] at [remoteBranch] on [remote]. */
        internal fun setUpstreamToArguments(remote: String, remoteBranch: String, localBranch: String): List<String> {
            return listOf("--set-upstream-to=$remote/$remoteBranch", localBranch)
        }

        /** The `git push` arguments that delete [branch] on [remote]. */
        internal fun deleteRemoteBranchArguments(remote: String, branch: String): List<String> {
            return listOf(remote, "--delete", "refs/heads/$branch")
        }

        /** The `git ls-remote` arguments that list [branch] on [remote]; no output line means the branch does not exist there. */
        internal fun remoteBranchLookupArguments(remote: String, branch: String): List<String> {
            return listOf("--heads", remote, "refs/heads/$branch")
        }

        /** The `git branch` arguments that delete the remote-tracking ref of [branch] on [remote]. */
        internal fun deleteRemoteTrackingRefArguments(remote: String, branch: String): List<String> {
            return listOf("-r", "-d", "$remote/$branch")
        }

        /** The `git merge-base` arguments: exit code 0 when [branch] is an ancestor of [target], 1 when it is not. */
        internal fun mergeStateArguments(branch: String, target: String): List<String> {
            return listOf("merge-base", "--is-ancestor", "refs/heads/$branch", target)
        }

        /** The first `error:` or `fatal:` line git printed, else its last line. Skips the `hint:` lines that follow an error. Stash failures use it too. */
        internal fun deletionFailureMessage(combinedOutput: String): String {
            val errorLine = GitCommandOutput.withoutCommandLine(combinedOutput = combinedOutput)
                .lineSequence()
                .map { line -> line.trim() }
                .firstOrNull { line -> line.startsWith("error:") || line.startsWith("fatal:") }
            return errorLine ?: GitCommandOutput.lastOutputLine(combinedOutput = combinedOutput).orEmpty()
        }

        /** The `git show` arguments for the full message of [hash]. The trailing `--` stops the hash being read as a path. */
        internal fun commitMessageArguments(hash: String): List<String> {
            return listOf("show", "-s", "--encoding=UTF-8", "--format=%B", hash, "--")
        }

        /** The `git show` arguments for the files [hash] changed: against the first parent for a merge, NUL separated, with renames. */
        internal fun commitFilesArguments(hash: String): List<String> {
            return listOf("show", "--format=", "--name-status", "-z", "-M", "--diff-merges=first-parent", "--no-color", hash, "--")
        }

        /** The `git commit` arguments: the message comes from [messageFile], verbatim apart from whitespace cleanup. */
        internal fun commitArguments(messageFile: Path): List<String> {
            return listOf("--cleanup=whitespace", "-F", messageFile.toString())
        }

        /** The `git push` arguments. Never contains a force option. */
        internal fun pushArguments(remote: String, branch: String, setUpstream: Boolean): List<String> {
            return (if (setUpstream) listOf("--set-upstream") else emptyList()) + listOf(remote, "HEAD:refs/heads/$branch")
        }

        /** One multi-branch `git push --porcelain`; full refspecs push branches that are not checked out too. */
        internal fun pushBranchesArguments(remote: String, branches: List<GitPushBranch>): List<String> {
            val refspecs = branches.map { branch -> "refs/heads/${branch.local}:refs/heads/${branch.remoteBranch}" }
            return listOf("--porcelain", remote) + refspecs
        }

        /** The local `git branch` arguments that point [branch] at its new remote-tracking branch. */
        internal fun setUpstreamArguments(remote: String, branch: GitPushBranch): List<String> {
            return listOf("--set-upstream-to=$remote/${branch.remoteBranch}", branch.local)
        }

        /** The `git push` arguments for every local tag. */
        internal fun pushAllTagsArguments(remote: String): List<String> {
            return listOf(remote, "--tags")
        }

        /** The `git rev-list` arguments for the first-parent history of [refNames]. The trailing `--` stops a ref name being read as a path. */
        internal fun firstParentHistoryArguments(refNames: List<String>, limit: Int): List<String> {
            return listOf("rev-list", "--first-parent", "--max-count=$limit") + refNames + listOf("--")
        }

        /** The `git rev-list` arguments for the commits on a local branch that no remote-tracking branch contains. The trailing `--` stops a name being read as a path. */
        internal fun unpushedArguments(limit: Int): List<String> {
            return listOf("rev-list", "--max-count=$limit", "--branches", "--not", "--remotes", "--")
        }

        /** The `git rev-list` arguments for the commits on a remote-tracking branch that no local branch contains. */
        internal fun remoteOnlyArguments(limit: Int): List<String> {
            return listOf("rev-list", "--max-count=$limit", "--remotes", "--not", "--branches", "--")
        }

        /**
         * The `git log` arguments for a scope, in date order (`--date-order`) or ancestor order (`--topo-order`).
         * Stash refs are excluded from `--all`.
         */
        internal fun logArguments(scope: HistoryScope, order: HistoryOrder, limit: Int, skip: Int): List<String> {
            val refs = if (scope.includeRemotes) {
                listOf("--exclude=refs/stash", "--all")
            } else {
                listOf("--branches", "--tags", "HEAD")
            }
            val orderArgument = when (order) {
                HistoryOrder.DATE -> "--date-order"
                HistoryOrder.ANCESTOR -> "--topo-order"
            }
            return listOf("log") + refs + listOf(
                orderArgument,
                "--max-count=$limit",
                "--skip=$skip",
                "--decorate=full",
                "--format=${GitLogOutputParser.FORMAT}"
            )
        }
    }
}