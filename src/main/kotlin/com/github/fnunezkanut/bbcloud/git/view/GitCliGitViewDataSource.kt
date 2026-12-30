package com.github.fnunezkanut.bbcloud.git.view

import com.github.fnunezkanut.bbcloud.git.GitCommandOutput
import com.github.fnunezkanut.bbcloud.git.GitCommandRunner
import com.github.fnunezkanut.bbcloud.git.MainBranchChooser
import com.github.fnunezkanut.bbcloud.git.PrWorktreeBranchNaming
import com.github.fnunezkanut.bbcloud.git.RebaseBackupEntry
import com.github.fnunezkanut.bbcloud.git.RebaseBackupListParser
import com.github.fnunezkanut.bbcloud.git.RebaseBackupRefs
import com.github.fnunezkanut.bbcloud.git.RebaseBackupResult
import com.github.fnunezkanut.bbcloud.git.RebaseBackupWriter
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
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import kotlin.io.path.createTempFile
import kotlin.io.path.deleteIfExists
import kotlin.io.path.writeText
import kotlin.time.TimeSource

/**
 * The production [GitViewDataSource]. Reads run as plain git processes through [processRunner]. Writes (stage,
 * unstage, discard, prune, commit, push, pull, create branch, delete branch, create, apply and drop stash) run
 * through [writeRunner] with the [project], so git4idea's handler runs them and the IDE notices
 * the index change. The hunk writes first write a patched blob with `hash-object -w --no-filters` through
 * [processRunner] (see [GitViewProcessRunner]), then update the index through [writeRunner].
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

    override suspend fun loadFirstParentMergeCount(refName: String, sinceDays: Int): GitViewResult<Int> {
        if (!isValidRefArgument(value = refName) || sinceDays < 0) {
            LOG.debug("Refusing to count merges of an invalid ref or negative day count")
            return GitViewResult.Failure(message = "Invalid revision")
        }
        val arguments = firstParentMergeCountArguments(refName = refName, sinceDays = sinceDays)
        return when (val result = read(arguments = arguments) { output -> output.stdoutText.trim().toIntOrNull() }) {
            is GitViewResult.Failure -> {
                result
            }
            is GitViewResult.Success -> {
                val count = result.value
                if (count == null) {
                    LOG.debug("Visual Git first-parent merge count could not be read")
                    GitViewResult.Failure(message = "git rev-list returned no merge count")
                } else {
                    LOG.debug("Visual Git first-parent merge count: $count")
                    GitViewResult.Success(value = count)
                }
            }
        }
    }

    override suspend fun loadMergeBase(first: String, second: String): GitViewResult<String?> {
        if (!isValidRefArgument(value = first) || !isValidRefArgument(value = second)) {
            LOG.debug("Refusing to read the merge base of invalid refs")
            return GitViewResult.Failure(message = "Invalid revision")
        }
        return withContext(ioDispatcher) {
            val output = processRunner.run(
                workingDir = root,
                arguments = mergeBaseArguments(first = first, second = second)
            )
            when {
                output.success -> {
                    GitViewResult.Success(value = output.stdoutText.trim())
                }
                !output.timedOut && output.exitCode == NOT_ANCESTOR_EXIT_CODE && output.stdoutText.isBlank() -> {
                    GitViewResult.Success(value = null)
                }
                else -> {
                    failure(command = "merge-base", output = output)
                }
            }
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

    override suspend fun loadRebaseBackups(): GitViewResult<List<RebaseBackupEntry>> {
        return read(
            arguments = listOf(
                "for-each-ref",
                "--format=${RebaseBackupRefs.LIST_FORMAT}",
                RebaseBackupRefs.NAMESPACE + "/"
            )
        ) { output ->
            RebaseBackupListParser.parse(output = output.stdoutText)
        }
    }

    override suspend fun resolveRebaseBackupRef(ref: String): GitViewResult<String> {
        if (!RebaseBackupRefs.isBackupRefName(ref = ref)) {
            LOG.debug("Refusing to resolve an invalid rebase backup ref")
            return GitViewResult.Failure(message = INVALID_REBASE_BACKUP_MESSAGE)
        }
        return read(arguments = listOf("rev-parse", "--verify", "--quiet", "$ref^{commit}", "--")) { output ->
            output.stdoutText.trim()
        }
    }

    override suspend fun createRebaseBackup(pullRequestId: Long): GitViewResult<RebaseBackupResult.Created> {
        if (pullRequestId <= 0) {
            LOG.debug("Refusing to back up an invalid pull request id")
            return GitViewResult.Failure(message = INVALID_REBASE_BACKUP_MESSAGE)
        }
        return withContext(ioDispatcher) {
            when (
                val result = RebaseBackupWriter(gitRunner = writeRunner).create(
                    project = project,
                    workTree = root,
                    pullRequestId = pullRequestId,
                    prune = false
                )
            ) {
                is RebaseBackupResult.Created -> {
                    GitViewResult.Success(value = result)
                }
                is RebaseBackupResult.Failed -> {
                    LOG.debug("Could not write the rollback safety backup of pull request #$pullRequestId")
                    GitViewResult.Failure(message = result.reason)
                }
            }
        }
    }

    override suspend fun resetHard(commitHash: String): GitViewResult<Unit> {
        if (!HEX_BLOB_ID.matches(commitHash)) {
            LOG.debug("Refusing to reset to an invalid hash")
            return GitViewResult.Failure(message = INVALID_REBASE_BACKUP_MESSAGE)
        }
        return withContext(ioDispatcher) {
            val result = writeRunner.run(
                project = project,
                workingDir = root,
                command = GitCommand.RESET,
                parameters = listOf("--hard", commitHash)
            )
            if (result.success) {
                GitViewResult.Success(value = Unit)
            } else {
                LOG.debug("git reset --hard failed")
                GitViewResult.Failure(message = deletionFailureMessage(combinedOutput = result.combinedOutput))
            }
        }
    }

    override suspend fun applyStashCommit(commitHash: String): GitViewResult<Unit> {
        if (!HEX_BLOB_ID.matches(commitHash)) {
            LOG.debug("Refusing to apply an invalid stash commit")
            return GitViewResult.Failure(message = INVALID_REBASE_BACKUP_MESSAGE)
        }
        return withContext(ioDispatcher) {
            val result = writeRunner.run(
                project = project,
                workingDir = root,
                command = GitCommand.STASH,
                parameters = stashApplyCommitArguments(commitHash = commitHash)
            )
            if (result.success) {
                GitViewResult.Success(value = Unit)
            } else {
                LOG.debug("git stash apply of a backup commit failed")
                GitViewResult.Failure(message = deletionFailureMessage(combinedOutput = result.combinedOutput))
            }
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

    override suspend fun loadFileDiff(path: String, originalPath: String?, staged: Boolean): GitViewResult<GitFileDiff> {
        if (path.isBlank()) {
            LOG.debug("Refusing to diff a blank path")
            return GitViewResult.Failure(message = "Invalid path")
        }
        val arguments = fileDiffArguments(path = path, originalPath = originalPath, staged = staged)
        return withContext(ioDispatcher) {
            val output = processRunner.run(workingDir = root, arguments = arguments)
            when {
                !output.success -> {
                    failure(command = "diff", output = output)
                }
                output.stdout.size > MAX_DIFF_BYTES -> {
                    LOG.debug("Visual Git skipped a file diff larger than $MAX_DIFF_BYTES bytes")
                    GitViewResult.Success(value = GitFileDiff(tooLarge = true))
                }
                else -> {
                    when (val parsed = GitUnifiedDiffParser.parse(output = output.stdoutLatin1)) {
                        is GitViewResult.Failure -> {
                            LOG.debug("Visual Git could not parse a file diff: ${parsed.message}")
                            parsed
                        }
                        is GitViewResult.Success -> {
                            LOG.debug(
                                "Visual Git read a file diff: staged=$staged, hunks=${parsed.value.hunks.size}, " +
                                    "binary=${parsed.value.isBinary}"
                            )
                            parsed
                        }
                    }
                }
            }
        }
    }

    override suspend fun loadStagedChanges(maxDiffBytes: Int): GitViewResult<GitStagedChanges> {
        return withContext(ioDispatcher) {
            val names = processRunner.run(workingDir = root, arguments = stagedNameStatusArguments())
            if (!names.success) {
                return@withContext failure(command = "diff", output = names)
            }
            val diffOutput = processRunner.run(workingDir = root, arguments = stagedDiffArguments())
            if (!diffOutput.success) {
                return@withContext failure(command = "diff", output = diffOutput)
            }
            val files = names.stdoutText
            val (diff, truncated) = truncateAtLine(bytes = diffOutput.stdout, maxBytes = maxDiffBytes)
            LOG.debug(
                "Visual Git read the staged changes: files=${files.lines().count { line -> line.isNotBlank() }}, " +
                    "diffBytes=${diffOutput.stdout.size}, truncated=$truncated"
            )
            GitViewResult.Success(value = GitStagedChanges(files = files, diff = diff, diffTruncated = truncated))
        }
    }

    override suspend fun loadUntrackedFileDiff(path: String): GitViewResult<GitFileDiff> {
        if (path.isBlank()) {
            LOG.debug("Refusing to read a blank untracked path")
            return GitViewResult.Failure(message = "Invalid path")
        }
        return withContext(ioDispatcher) {
            val rootPath = root.toAbsolutePath().normalize()
            val target = try {
                rootPath.resolve(path).normalize()
            } catch (_: Exception) {
                null
            }
            if (target == null || !target.startsWith(rootPath)) {
                LOG.debug("Refused to read an untracked file outside the repository")
                return@withContext GitViewResult.Failure(message = "Refused unsafe path")
            }
            if (Files.isSymbolicLink(target)) {
                return@withContext GitViewResult.Success(value = GitFileDiff(newMode = SYMLINK_MODE, isNewFile = true))
            }
            if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
                LOG.debug("Visual Git could not read an untracked path that is not a file")
                return@withContext GitViewResult.Failure(message = "The path is not a file")
            }
            if (Files.size(target) > MAX_DIFF_BYTES) {
                LOG.debug("Visual Git skipped an untracked file larger than $MAX_DIFF_BYTES bytes")
                return@withContext GitViewResult.Success(value = GitFileDiff(newMode = REGULAR_MODE, isNewFile = true, tooLarge = true))
            }
            val bytes = try {
                Files.readAllBytes(target)
            } catch (exception: Exception) {
                LOG.debug("Visual Git could not read an untracked file", exception)
                return@withContext GitViewResult.Failure(message = "The file could not be read")
            }
            if (looksBinary(bytes = bytes)) {
                return@withContext GitViewResult.Success(value = GitFileDiff(newMode = REGULAR_MODE, isNewFile = true, isBinary = true))
            }
            val diff = GitUnifiedDiffParser.untrackedFileDiff(content = String(bytes, Charsets.ISO_8859_1))
            LOG.debug("Visual Git read an untracked file: lines=${diff.hunks.sumOf { hunk -> hunk.lines.size }}")
            GitViewResult.Success(value = diff)
        }
    }

    override suspend fun hasFilterAttribute(path: String): GitViewResult<Boolean> {
        if (path.isBlank()) {
            LOG.debug("Refusing to read the filter attribute of a blank path")
            return GitViewResult.Failure(message = "Invalid path")
        }
        return withContext(ioDispatcher) {
            val output = processRunner.run(workingDir = root, arguments = checkAttrFilterArguments(path = path))
            if (!output.success) {
                return@withContext failure(command = "check-attr", output = output)
            }
            val fields = output.stdoutLatin1.split('\u0000')
            var filtered = false
            var index = 0
            while (index + 2 <= fields.lastIndex) {
                if (fields[index + 1] == "filter") {
                    val value = fields[index + 2]
                    if (value != "unspecified" && value != "unset") {
                        filtered = true
                    }
                }
                index += 3
            }
            LOG.debug("Visual Git read a filter attribute: filtered=$filtered")
            GitViewResult.Success(value = filtered)
        }
    }

    override suspend fun stageHunk(path: String, hunk: GitDiffHunk): GitViewResult<HunkWriteOutcome> {
        return withContext(ioDispatcher) {
            val diff = when (val result = loadFileDiff(path = path, originalPath = null, staged = false)) {
                is GitViewResult.Failure -> {
                    return@withContext result
                }
                is GitViewResult.Success -> {
                    result.value
                }
            }
            if (hunk !in diff.hunks) {
                LOG.debug("Visual Git stage hunk skipped: the hunk is no longer in the diff")
                return@withContext GitViewResult.Success(value = HunkWriteOutcome.Changed)
            }
            writeHunk(path = path, expectedBlobId = diff.oldBlobId, hunk = hunk, revert = false)
        }
    }

    override suspend fun unstageHunk(path: String, originalPath: String?, hunk: GitDiffHunk): GitViewResult<HunkWriteOutcome> {
        return withContext(ioDispatcher) {
            val diff = when (val result = loadFileDiff(path = path, originalPath = originalPath, staged = true)) {
                is GitViewResult.Failure -> {
                    return@withContext result
                }
                is GitViewResult.Success -> {
                    result.value
                }
            }
            if (hunk !in diff.hunks) {
                LOG.debug("Visual Git unstage hunk skipped: the hunk is no longer in the diff")
                return@withContext GitViewResult.Success(value = HunkWriteOutcome.Changed)
            }
            writeHunk(path = path, expectedBlobId = diff.newBlobId, hunk = hunk, revert = true)
        }
    }

    /**
     * Patches the index blob of [path] with [hunk] and points its index entry at the new blob. Verifies the index entry
     * still has [expectedBlobId] and a regular mode, so a concurrent staging change is never overwritten.
     */
    private fun writeHunk(path: String, expectedBlobId: String?, hunk: GitDiffHunk, revert: Boolean): GitViewResult<HunkWriteOutcome> {
        if (expectedBlobId == null) {
            return GitViewResult.Success(value = HunkWriteOutcome.Changed)
        }
        val indexOutput = processRunner.run(workingDir = root, arguments = indexEntryArguments(path = path))
        if (!indexOutput.success) {
            return failure(command = "ls-files", output = indexOutput)
        }
        val entry = parseIndexEntries(output = indexOutput.stdoutLatin1).singleOrNull { candidate -> candidate.stage == 0 }
            ?: return GitViewResult.Success(value = HunkWriteOutcome.Changed)
        if (entry.mode !in REGULAR_MODES || entry.blobId != expectedBlobId) {
            LOG.debug("Visual Git hunk write skipped: the index entry changed")
            return GitViewResult.Success(value = HunkWriteOutcome.Changed)
        }
        val blob = processRunner.run(workingDir = root, arguments = catFileBlobArguments(blobId = entry.blobId))
        if (!blob.success) {
            return failure(command = "cat-file", output = blob)
        }
        val patched = if (revert) {
            GitHunkPatcher.revert(content = blob.stdoutLatin1, hunk = hunk)
        } else {
            GitHunkPatcher.apply(content = blob.stdoutLatin1, hunk = hunk)
        }
        if (patched == null) {
            LOG.debug("Visual Git hunk write skipped: the blob does not match the hunk")
            return GitViewResult.Success(value = HunkWriteOutcome.Changed)
        }
        val blobFile = createTempFile(prefix = "diffy-hunk-", suffix = ".blob")
        try {
            Files.write(blobFile, patched.toByteArray(Charsets.ISO_8859_1))
            val hashed = processRunner.run(workingDir = root, arguments = hashObjectArguments(file = blobFile))
            if (!hashed.success) {
                return failure(command = "hash-object", output = hashed)
            }
            val newBlobId = hashed.stdoutText.trim()
            if (!HEX_BLOB_ID.matches(newBlobId)) {
                LOG.debug("Visual Git could not parse the blob id written by hash-object")
                return GitViewResult.Failure(message = "git hash-object returned an invalid id")
            }
            val result = writeRunner.run(
                project = project,
                workingDir = root,
                command = GitCommand.UPDATE_INDEX,
                parameters = updateIndexCacheInfoParameters(mode = entry.mode, blobId = newBlobId, path = path)
            )
            if (!result.success) {
                LOG.debug("git update-index --cacheinfo failed for one hunk")
                return GitViewResult.Failure(message = GitCommandOutput.lastOutputLine(result.combinedOutput).orEmpty())
            }
            LOG.debug("Visual Git wrote one hunk to the index: revert=$revert")
            return GitViewResult.Success(value = HunkWriteOutcome.Applied)
        } finally {
            blobFile.deleteIfExists()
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
            val name = readConfig(key = USER_NAME_KEY)
            val email = readConfig(key = USER_EMAIL_KEY)
            if (name is GitViewResult.Failure) {
                return@withContext name
            }
            if (email is GitViewResult.Failure) {
                return@withContext email
            }
            val local = processRunner.run(
                workingDir = root,
                arguments = listOf("config", "--local", "--get-regexp", USER_IDENTITY_REGEX)
            )
            val repositoryOverride = when {
                local.success -> {
                    local.stdoutText.isNotBlank()
                }
                local.exitCode == CONFIG_KEY_MISSING_EXIT_CODE && !local.timedOut -> {
                    false
                }
                else -> {
                    LOG.debug("git config --local --get-regexp failed: exitCode=${local.exitCode}, timedOut=${local.timedOut}")
                    false
                }
            }
            GitViewResult.Success(
                value = GitCommitAuthor(
                    name = (name as GitViewResult.Success).value,
                    email = (email as GitViewResult.Success).value,
                    repositoryOverride = repositoryOverride
                )
            )
        }
    }

    override suspend fun loadCommitAuthorSettings(): GitViewResult<GitCommitAuthorSettings> {
        return withContext(ioDispatcher) {
            val output = processRunner.run(
                workingDir = root,
                arguments = listOf("config", "--show-scope", "--get-regexp", USER_IDENTITY_REGEX)
            )
            when {
                output.success -> {
                    val settings = GitScopedUserConfigParser.parseScopedUserConfig(output = output.stdoutText)
                    LOG.debug(
                        "Loaded commit author settings: repositoryOverride=${settings.hasRepositoryOverride}, fallback=false"
                    )
                    GitViewResult.Success(value = settings)
                }
                output.exitCode == CONFIG_KEY_MISSING_EXIT_CODE && !output.timedOut -> {
                    GitViewResult.Success(
                        value = GitCommitAuthorSettings(
                            repositoryName = null,
                            repositoryEmail = null,
                            inheritedName = "",
                            inheritedEmail = ""
                        )
                    )
                }
                output.timedOut -> {
                    failure(command = "config", output = output)
                }
                else -> {
                    loadCommitAuthorSettingsFromScopes()
                }
            }
        }
    }

    override suspend fun setRepositoryCommitAuthor(name: String, email: String): GitViewResult<Unit> {
        val trimmedName = name.trim()
        val trimmedEmail = email.trim()
        if (!isValidCommitAuthorValue(value = trimmedName) || !isValidCommitAuthorValue(value = trimmedEmail)) {
            LOG.debug("Refusing to write an invalid commit author to the repository config")
            return GitViewResult.Failure(message = INVALID_COMMIT_AUTHOR_MESSAGE)
        }
        return withContext(ioDispatcher) {
            val nameResult = writeRunner.run(
                project = project,
                workingDir = root,
                command = GitCommand.CONFIG,
                parameters = setRepositoryConfigArguments(key = USER_NAME_KEY, value = trimmedName)
            )
            if (!nameResult.success) {
                LOG.debug("git config user.name failed for the repository")
                return@withContext GitViewResult.Failure(
                    message = GitCommandOutput.lastOutputLine(nameResult.combinedOutput).orEmpty()
                )
            }
            val emailResult = writeRunner.run(
                project = project,
                workingDir = root,
                command = GitCommand.CONFIG,
                parameters = setRepositoryConfigArguments(key = USER_EMAIL_KEY, value = trimmedEmail)
            )
            if (!emailResult.success) {
                LOG.debug("git config user.email failed for the repository")
                return@withContext GitViewResult.Failure(
                    message = GitCommandOutput.lastOutputLine(emailResult.combinedOutput).orEmpty()
                )
            }
            GitViewResult.Success(value = Unit)
        }
    }

    override suspend fun clearRepositoryCommitAuthor(): GitViewResult<Unit> {
        return withContext(ioDispatcher) {
            for (key in listOf(USER_NAME_KEY, USER_EMAIL_KEY)) {
                val result = writeRunner.run(
                    project = project,
                    workingDir = root,
                    command = GitCommand.CONFIG,
                    parameters = unsetRepositoryConfigArguments(key = key)
                )
                if (!result.success && result.exitCode != CONFIG_UNSET_MISSING_EXIT_CODE) {
                    LOG.debug("git config --unset-all $key failed for the repository")
                    return@withContext GitViewResult.Failure(
                        message = GitCommandOutput.lastOutputLine(result.combinedOutput).orEmpty()
                    )
                }
            }
            GitViewResult.Success(value = Unit)
        }
    }

    /**
     * For git older than 2.26, which rejects `config --show-scope`: reads the repository keys and then the global
     * file (with includes, because that is where `includeIf` identities live) separately.
     */
    private fun loadCommitAuthorSettingsFromScopes(): GitViewResult<GitCommitAuthorSettings> {
        val repository = readScope(scopeArguments = listOf("--local"))
        if (repository is GitViewResult.Failure) {
            return repository
        }
        val inherited = readScope(scopeArguments = listOf("--global", "--includes"))
        if (inherited is GitViewResult.Failure) {
            return inherited
        }
        val settings = GitCommitAuthorSettings(
            repositoryName = (repository as GitViewResult.Success).value.first,
            repositoryEmail = repository.value.second,
            inheritedName = (inherited as GitViewResult.Success).value.first.orEmpty(),
            inheritedEmail = inherited.value.second.orEmpty()
        )
        LOG.debug("Loaded commit author settings: repositoryOverride=${settings.hasRepositoryOverride}, fallback=true")
        return GitViewResult.Success(value = settings)
    }

    /** The name and email in one config scope; an unset key gives a null part. */
    private fun readScope(scopeArguments: List<String>): GitViewResult<Pair<String?, String?>> {
        val name = readScopedConfig(scopeArguments = scopeArguments, key = USER_NAME_KEY)
        if (name is GitViewResult.Failure) {
            return name
        }
        val email = readScopedConfig(scopeArguments = scopeArguments, key = USER_EMAIL_KEY)
        if (email is GitViewResult.Failure) {
            return email
        }
        return GitViewResult.Success(
            value = (name as GitViewResult.Success).value to (email as GitViewResult.Success).value
        )
    }

    /** One config value in [scopeArguments]; a key that is not set (exit code 1) gives null. */
    private fun readScopedConfig(scopeArguments: List<String>, key: String): GitViewResult<String?> {
        val output = processRunner.run(
            workingDir = root,
            arguments = listOf("config") + scopeArguments + listOf("--get", key)
        )
        return when {
            output.success -> GitViewResult.Success(value = output.stdoutText.trim())
            output.exitCode == CONFIG_KEY_MISSING_EXIT_CODE && !output.timedOut -> GitViewResult.Success(value = null)
            else -> failure(command = "config", output = output)
        }
    }

    private fun isValidCommitAuthorValue(value: String): Boolean {
        return value.isNotBlank() && !value.contains('\n') && !value.contains('\r')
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

    override suspend fun loadCommitMessages(hashes: List<String>): GitViewResult<Map<String, String>> {
        if (hashes.isEmpty()) {
            return GitViewResult.Success(value = emptyMap())
        }
        if (hashes.any { hash -> !HEX_BLOB_ID.matches(hash) }) {
            LOG.debug("Refusing to read commit messages with an invalid hash")
            return GitViewResult.Failure(message = "Invalid commit hash")
        }
        return read(arguments = commitMessagesArguments(hashes = hashes)) { output ->
            GitCommitMessagesParser.parse(output = output.stdoutText)
        }
    }

    override suspend fun loadRefsContaining(commitHash: String): GitViewResult<List<GitContainingRef>> {
        if (!HEX_BLOB_ID.matches(commitHash)) {
            LOG.debug("Refusing to list refs containing an invalid hash")
            return GitViewResult.Failure(message = "Invalid commit hash")
        }
        return read(arguments = refsContainingArguments(commitHash = commitHash)) { output ->
            GitContainingRefParser.parse(output = output.stdoutText)
        }
    }

    override suspend fun fetchRemoteBranchTip(remote: String, branch: String): GitViewResult<String?> {
        if (!isValidRefArgument(value = remote) || !isValidRefArgument(value = branch)) {
            LOG.debug("Refusing to fetch an invalid remote or branch name")
            return GitViewResult.Failure(message = "Invalid branch name")
        }
        val urls = loadRemoteUrls()
        val remoteUrl = (urls as? GitViewResult.Success)?.value?.get(remote)?.firstOrNull()
        return withContext(ioDispatcher) {
            val fetch = writeRunner.run(
                project = project,
                workingDir = root,
                command = GitCommand.FETCH,
                parameters = fetchRemoteBranchArguments(remote = remote, branch = branch),
                remoteUrl = remoteUrl
            )
            if (!fetch.success) {
                if (remoteBranchIsGone(remote = remote, branch = branch, remoteUrl = remoteUrl)) {
                    LOG.debug("Visual Git squash fetch found the remote branch already gone")
                    return@withContext GitViewResult.Success(value = null)
                }
                LOG.debug("Visual Git squash fetch failed")
                return@withContext GitViewResult.Failure(
                    message = GitCommandOutput.lastOutputLine(fetch.combinedOutput).orEmpty()
                )
            }
            val trackingRef = remoteTrackingRef(remote = remote, branch = branch)
            val tip = read(arguments = listOf("rev-parse", "--verify", "$trackingRef^{commit}")) { output ->
                output.stdoutText.trim()
            }
            when (tip) {
                is GitViewResult.Success -> GitViewResult.Success(value = tip.value)
                is GitViewResult.Failure -> tip
            }
        }
    }

    override suspend fun squashCommits(
        branch: String,
        expectedTipHash: String,
        newestHash: String,
        oldestHash: String,
        baseHash: String,
        message: String
    ): GitViewResult<GitSquashResult> {
        val hashes = listOf(expectedTipHash, newestHash, oldestHash, baseHash)
        if (!isValidRefArgument(value = branch) || hashes.any { hash -> !HEX_BLOB_ID.matches(hash) }) {
            LOG.debug("Refusing to squash with an invalid branch or commit hash")
            return GitViewResult.Failure(message = "Invalid commit")
        }
        if (message.isBlank()) {
            return GitViewResult.Failure(message = "Empty commit message")
        }
        return withContext(ioDispatcher) {
            val branchRef = "refs/heads/$branch"
            val actualTip = read(arguments = listOf("rev-parse", "--verify", "$branchRef^{commit}")) { output ->
                output.stdoutText.trim()
            }
            if (actualTip !is GitViewResult.Success || actualTip.value != expectedTipHash) {
                LOG.debug("Visual Git squash refused: the branch tip changed")
                return@withContext GitViewResult.Failure(message = BRANCH_CHANGED_MESSAGE)
            }
            val currentBranch = read(arguments = listOf("symbolic-ref", "-q", "HEAD")) { output ->
                output.stdoutText.trim()
            }
            if (currentBranch !is GitViewResult.Success || currentBranch.value != branchRef) {
                LOG.debug("Visual Git squash refused: the branch is not checked out")
                return@withContext GitViewResult.Failure(message = "Squash is only available for the current branch")
            }
            val commits = read(arguments = rewriteCommitsArguments(baseHash = baseHash, tipHash = expectedTipHash)) { output ->
                GitRewriteCommitParser.parse(output = output.stdoutText)
            }
            if (commits is GitViewResult.Failure) {
                return@withContext GitViewResult.Failure(message = commits.message)
            }
            val entries = (commits as GitViewResult.Success).value
            val newestIndex = entries.indexOfFirst { commit -> commit.hash == newestHash }
            if (entries.isEmpty() || entries.first().hash != expectedTipHash || newestIndex < 0 ||
                entries.last().hash != oldestHash || entries.last().parents != listOf(baseHash)
            ) {
                LOG.debug("Visual Git squash refused: the selected commits no longer match the history")
                return@withContext GitViewResult.Failure(message = HISTORY_CHANGED_MESSAGE)
            }
            for (index in entries.indices) {
                val entry = entries[index]
                val expectedParent = entries.getOrNull(index = index + 1)?.hash ?: baseHash
                if (entry.parents != listOf(expectedParent)) {
                    LOG.debug("Visual Git squash refused: a rewritten commit has more than one parent")
                    return@withContext GitViewResult.Failure(message = "Merge commits cannot be squashed")
                }
            }
            val messageFile = createTempFile(prefix = "diffy-squash-", suffix = ".txt")
            try {
                val oldest = entries.last()
                val squash = writeCommitObject(
                    treeHash = entries[newestIndex].treeHash,
                    parentHash = baseHash,
                    message = message,
                    author = oldest,
                    messageFile = messageFile
                )
                if (squash is GitViewResult.Failure) {
                    return@withContext GitViewResult.Failure(message = squash.message)
                }
                val squashHash = (squash as GitViewResult.Success).value
                val rewritten = linkedMapOf<String, String>()
                for (index in newestIndex..entries.lastIndex) {
                    rewritten[entries[index].hash] = squashHash
                }
                var previous = squashHash
                for (index in newestIndex - 1 downTo 0) {
                    currentCoroutineContext().ensureActive()
                    val descendant = entries[index]
                    val recreated = writeCommitObject(
                        treeHash = descendant.treeHash,
                        parentHash = previous,
                        message = descendant.message,
                        author = descendant,
                        messageFile = messageFile
                    )
                    if (recreated is GitViewResult.Failure) {
                        return@withContext GitViewResult.Failure(message = recreated.message)
                    }
                    val recreatedHash = (recreated as GitViewResult.Success).value
                    rewritten[descendant.hash] = recreatedHash
                    previous = recreatedHash
                }
                currentCoroutineContext().ensureActive()
                val update = writeRunner.run(
                    project = project,
                    workingDir = root,
                    command = GitCommand.UPDATE_REF,
                    parameters = updateRefParameters(
                        fullName = branchRef,
                        newHash = previous,
                        oldHash = expectedTipHash,
                        reason = "diffy: squash ${entries.lastIndex - newestIndex + 1} commits"
                    )
                )
                if (!update.success) {
                    LOG.debug("Visual Git squash update-ref failed")
                    return@withContext GitViewResult.Failure(
                        message = GitCommandOutput.lastOutputLine(update.combinedOutput).orEmpty()
                    )
                }
                LOG.debug(
                    "Visual Git squashed ${entries.lastIndex - newestIndex + 1} commits, recreated " +
                        "$newestIndex commit(s)"
                )
                GitViewResult.Success(
                    value = GitSquashResult(
                        squashCommitHash = squashHash,
                        newTipHash = previous,
                        previousTipHash = expectedTipHash,
                        rewritten = rewritten
                    )
                )
            } finally {
                messageFile.deleteIfExists()
            }
        }
    }

    /** Writes one commit object with [GitViewProcessRunner]; never updates a ref. */
    private fun writeCommitObject(treeHash: String, parentHash: String, message: String, author: GitRewriteCommit, messageFile: Path): GitViewResult<String> {
        val text = if (message.endsWith("\n")) message else "$message\n"
        messageFile.writeText(text = text, charset = Charsets.UTF_8)
        val output = processRunner.run(
            workingDir = root,
            arguments = commitTreeArguments(treeHash = treeHash, parentHash = parentHash, messageFile = messageFile),
            environment = commitAuthorEnvironment(
                name = author.authorName,
                email = author.authorEmail,
                rawDate = author.authorDateRaw
            )
        )
        if (!output.success) {
            LOG.debug("Visual Git commit-tree failed: exitCode=${output.exitCode}, timedOut=${output.timedOut}")
            return GitViewResult.Failure(
                message = output.stderr.lineSequence().map { line -> line.trim() }
                    .lastOrNull { line -> line.isNotEmpty() } ?: "git commit-tree failed"
            )
        }
        val hash = output.stdoutText.trim()
        if (!HEX_BLOB_ID.matches(hash)) {
            LOG.debug("Visual Git commit-tree printed an unexpected object id")
            return GitViewResult.Failure(message = "git commit-tree failed")
        }
        return GitViewResult.Success(value = hash)
    }

    override suspend fun updateRefs(updates: List<GitRefUpdate>, reason: String): GitViewResult<List<GitRefUpdateOutcome>> {
        if (updates.any { update ->
                !isValidUpdateRefName(update.fullName) || !HEX_BLOB_ID.matches(update.newHash) ||
                    !HEX_BLOB_ID.matches(update.expectedOldHash)
            }
        ) {
            LOG.debug("Refusing to update a ref with an invalid name or hash")
            return GitViewResult.Failure(message = "Invalid ref")
        }
        return withContext(ioDispatcher) {
            val outcomes = mutableListOf<GitRefUpdateOutcome>()
            for (update in updates) {
                currentCoroutineContext().ensureActive()
                val result = writeRunner.run(
                    project = project,
                    workingDir = root,
                    command = GitCommand.UPDATE_REF,
                    parameters = updateRefParameters(
                        fullName = update.fullName,
                        newHash = update.newHash,
                        oldHash = update.expectedOldHash,
                        reason = reason
                    )
                )
                val failureReason = if (result.success) {
                    null
                } else {
                    GitCommandOutput.lastOutputLine(result.combinedOutput).orEmpty()
                }
                outcomes += GitRefUpdateOutcome(fullName = update.fullName, updated = result.success, reason = failureReason)
                if (!result.success) {
                    LOG.debug("Visual Git ref update failed: ${update.fullName}")
                    break
                }
            }
            GitViewResult.Success(value = outcomes)
        }
    }

    override suspend fun forcePushWithLease(
        remote: String,
        localBranch: String,
        remoteBranch: String,
        expectedRemoteHash: String,
        isProtected: Boolean
    ): GitViewResult<GitPushRefStatus> {
        if (!isValidRefArgument(value = remote) || !isValidRefArgument(value = localBranch) ||
            !isValidRefArgument(value = remoteBranch) || !HEX_BLOB_ID.matches(expectedRemoteHash)
        ) {
            LOG.debug("Refusing to force push with an invalid name or hash")
            return GitViewResult.Failure(message = "Invalid branch name")
        }
        if (PrWorktreeBranchNaming.isAnyPullRequestAlias(branchName = remoteBranch)) {
            LOG.info("Refusing to force push the local review branch '$remoteBranch' to $remote")
            return GitViewResult.Failure(message = aliasPushRefusedMessage(branchName = remoteBranch))
        }
        if (MainBranchChooser.isMainBranchName(branchName = remoteBranch) || isProtected) {
            LOG.info("Refusing to force push the protected branch '$remoteBranch' to $remote")
            return GitViewResult.Failure(message = "Refusing to force push a main or protected branch")
        }
        val urls = loadRemotePushUrls()
        val remoteUrl = (urls as? GitViewResult.Success)?.value?.get(remote)
        return withContext(ioDispatcher) {
            val result = writeRunner.run(
                project = project,
                workingDir = root,
                command = GitCommand.PUSH,
                parameters = forcePushWithLeaseParameters(
                    remote = remote,
                    localBranch = localBranch,
                    remoteBranch = remoteBranch,
                    expectedRemoteHash = expectedRemoteHash
                ),
                remoteUrl = remoteUrl
            )
            val statuses = GitPushPorcelainParser.parse(combinedOutput = result.combinedOutput)
            val status = statuses.singleOrNull()
            when {
                status != null -> {
                    GitViewResult.Success(value = status)
                }
                else -> {
                    LOG.debug("Visual Git force push failed without a per-ref result")
                    GitViewResult.Failure(message = GitCommandOutput.lastOutputLine(result.combinedOutput).orEmpty())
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

    override suspend fun setUpstream(localBranch: String, remote: String, remoteBranch: String): GitViewResult<Unit> {
        if (!isValidRefArgument(value = localBranch) || !isValidRefArgument(value = remote) ||
            !isValidRefArgument(value = remoteBranch)
        ) {
            LOG.debug("Refusing to set an upstream with an invalid ref argument")
            return GitViewResult.Failure(message = "Invalid branch name")
        }
        return withContext(ioDispatcher) {
            val result = writeRunner.run(
                project = project,
                workingDir = root,
                command = GitCommand.BRANCH,
                parameters = setUpstreamToArguments(
                    remote = remote,
                    remoteBranch = remoteBranch,
                    localBranch = localBranch
                )
            )
            LOG.debug("git branch set-upstream succeeded=${result.success}")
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

    private data class IndexEntry(val mode: String, val blobId: String, val stage: Int, val path: String)

    /** Parses `git ls-files -s -z` records: `<mode> <blob> <stage>\t<path>\0`. */
    private fun parseIndexEntries(output: String): List<IndexEntry> {
        return output.split('\u0000').mapNotNull { record ->
            val tab = record.indexOf('\t')
            if (tab < 0) {
                return@mapNotNull null
            }
            val fields = record.substring(0, tab).split(' ')
            if (fields.size < 3) {
                return@mapNotNull null
            }
            val stage = fields[2].toIntOrNull() ?: return@mapNotNull null
            IndexEntry(mode = fields[0], blobId = fields[1], stage = stage, path = record.substring(tab + 1))
        }
    }

    /** Git's own heuristic for the first 8,000 bytes: a NUL makes the content binary. */
    private fun looksBinary(bytes: ByteArray): Boolean {
        val limit = minOf(bytes.size, BINARY_SNIFF_BYTES)
        for (index in 0 until limit) {
            if (bytes[index] == 0.toByte()) {
                return true
            }
        }
        return false
    }

    companion object {
        private val LOG = logger<GitCliGitViewDataSource>()
        internal const val MAX_PATHS_PER_COMMAND = 200
        private const val CONFIG_KEY_MISSING_EXIT_CODE = 1
        private const val CONFIG_UNSET_MISSING_EXIT_CODE = 5
        private const val USER_NAME_KEY = "user.name"
        private const val USER_EMAIL_KEY = "user.email"
        private const val USER_IDENTITY_REGEX = "^user\\.(name|email)$"
        private const val INVALID_COMMIT_AUTHOR_MESSAGE = "Invalid name or email"
        private const val NOT_ANCESTOR_EXIT_CODE = 1
        private val COMMIT_HASH = Regex("^[0-9a-fA-F]{7,64}$")
        internal const val MAX_DIFF_BYTES = 2 * 1024 * 1024
        private const val BINARY_SNIFF_BYTES = 8_000
        internal const val REGULAR_MODE = "100644"
        internal const val SYMLINK_MODE = "120000"
        private const val EXECUTABLE_MODE = "100755"
        private val REGULAR_MODES = setOf(REGULAR_MODE, EXECUTABLE_MODE)
        private val HEX_BLOB_ID = Regex("^[0-9a-fA-F]{40}([0-9a-fA-F]{24})?$")
        private val STASH_SELECTOR = Regex("^stash@\\{[0-9]+\\}$")
        private const val INVALID_STASH_MESSAGE = "Invalid stash"
        private const val INVALID_REBASE_BACKUP_MESSAGE = "Invalid rebase backup"
        private const val NO_STASH_PATHS_MESSAGE = "No files to stash"
        private const val BACKGROUND_FETCH_FAILED_MESSAGE = "Background fetch failed"
        private const val LITERAL_PATHSPEC_PREFIX = ":(literal)"
        private const val BRANCH_CHANGED_MESSAGE = "The branch changed; refresh and try again"
        private const val HISTORY_CHANGED_MESSAGE = "The selected commits no longer match the branch history"

        /** The `git config` arguments that set one repository key, replacing every value it may already have. */
        internal fun setRepositoryConfigArguments(key: String, value: String): List<String> {
            return listOf("--local", "--replace-all", key, value)
        }

        /** The `git config` arguments that remove every value of one repository key. */
        internal fun unsetRepositoryConfigArguments(key: String): List<String> {
            return listOf("--local", "--unset-all", key)
        }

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

        /** The `git stash` arguments that apply the backup commit [commitHash] and keep the backup ref. */
        internal fun stashApplyCommitArguments(commitHash: String): List<String> {
            return listOf("apply", commitHash)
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

        /** The `git show` arguments for the full messages of [hashes]. */
        internal fun commitMessagesArguments(hashes: List<String>): List<String> {
            return listOf("show", "-s", "--no-color", "--encoding=UTF-8", "--format=%H%x1f%B%x1e") + hashes + "--"
        }

        /** The `for-each-ref --contains` arguments that list the refs containing [commitHash]. */
        internal fun refsContainingArguments(commitHash: String): List<String> {
            return listOf(
                "for-each-ref",
                "--contains",
                commitHash,
                "--format=%(refname)%1f%(objecttype)%1f%(objectname)%1f%(*objectname)",
                "refs/heads",
                "refs/remotes",
                "refs/tags"
            )
        }

        /**
         * The first-parent log of `<baseHash>..<tipHash>`, newest first, with the tree, parent, author and raw message
         * needed to recreate every commit.
         */
        internal fun rewriteCommitsArguments(baseHash: String, tipHash: String): List<String> {
            return listOf(
                "log",
                "--first-parent",
                "--no-color",
                "--encoding=UTF-8",
                "--date=raw",
                "--format=%H%x1f%P%x1f%T%x1f%an%x1f%ae%x1f%ad%x1f%B%x1e",
                "$baseHash..$tipHash",
                "--"
            )
        }

        /** The `git commit-tree` arguments that create one commit with [treeHash], [parentHash] and [messageFile]. */
        internal fun commitTreeArguments(treeHash: String, parentHash: String, messageFile: Path): List<String> {
            return listOf("commit-tree", treeHash, "-p", parentHash, "-F", messageFile.toString())
        }

        /** The environment that keeps the author identity and date of a recreated commit. */
        internal fun commitAuthorEnvironment(name: String, email: String, rawDate: String): Map<String, String> {
            return mapOf(
                "GIT_AUTHOR_NAME" to name,
                "GIT_AUTHOR_EMAIL" to email,
                "GIT_AUTHOR_DATE" to rawDate
            )
        }

        /** The `git update-ref` parameters for a compare-and-swap of [fullName] from [oldHash] to [newHash]. */
        internal fun updateRefParameters(fullName: String, newHash: String, oldHash: String, reason: String): List<String> {
            return listOf("-m", reason, fullName, newHash, oldHash)
        }

        /** The `git push --porcelain` parameters of a force push with an explicit lease on the remote branch. */
        internal fun forcePushWithLeaseParameters(remote: String, localBranch: String, remoteBranch: String, expectedRemoteHash: String): List<String> {
            return listOf(
                "--porcelain",
                "--force-with-lease=refs/heads/$remoteBranch:$expectedRemoteHash",
                remote,
                "refs/heads/$localBranch:refs/heads/$remoteBranch"
            )
        }

        /** True when [fullName] is a local branch or tag ref that [updateRefParameters] may move. */
        internal fun isValidUpdateRefName(fullName: String): Boolean {
            if (!fullName.startsWith("refs/heads/") && !fullName.startsWith("refs/tags/")) {
                return false
            }
            return isValidRefArgument(value = fullName) && !fullName.contains("..") && !fullName.contains(' ')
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

        /**
         * The `git diff` arguments for one file. [staged] compares HEAD with the index and detects renames with
         * [originalPath]; otherwise it compares the index with the working tree and disables rename detection.
         * `--full-index` gives the blob ids the hunk write verifies, `--no-textconv` never runs a textconv filter.
         */
        internal fun fileDiffArguments(path: String, originalPath: String?, staged: Boolean): List<String> {
            val base = listOf(
                "diff",
                "--no-color",
                "--no-ext-diff",
                "--no-textconv",
                "--full-index",
                "--unified=3",
                "--src-prefix=a/",
                "--dst-prefix=b/"
            )
            val side = if (staged) listOf("--cached", "-M") else listOf("--no-renames")
            val paths = if (staged && originalPath != null && originalPath != path) {
                listOf(originalPath, path)
            } else {
                listOf(path)
            }
            return base + side + listOf("--") + paths.map { value -> "$LITERAL_PATHSPEC_PREFIX$value" }
        }

        /** The `git diff --cached --name-status` arguments: one status line per staged file. */
        internal fun stagedNameStatusArguments(): List<String> {
            return listOf("diff", "--cached", "--no-color", "--no-ext-diff", "--no-textconv", "-M", "--name-status")
        }

        /** The `git diff --cached` arguments of the whole staged change, for a commit message. */
        internal fun stagedDiffArguments(): List<String> {
            return listOf("diff", "--cached", "--no-color", "--no-ext-diff", "--no-textconv", "-M", "--unified=3")
        }

        /**
         * Decodes at most [maxBytes] of [bytes] as UTF-8, cut after the last newline that fits so no line or multi-byte
         * character is split. The second value is true when anything was cut.
         */
        internal fun truncateAtLine(bytes: ByteArray, maxBytes: Int): Pair<String, Boolean> {
            if (bytes.size <= maxBytes) {
                return Pair(String(bytes, StandardCharsets.UTF_8), false)
            }
            var end = maxBytes.coerceAtLeast(0)
            while (end > 0 && bytes[end - 1] != '\n'.code.toByte()) {
                end--
            }
            return Pair(String(bytes, 0, end, StandardCharsets.UTF_8), true)
        }

        /** The `git ls-files -s -z` arguments of one literal [path]: mode, blob id and stage of its index entry. */
        internal fun indexEntryArguments(path: String): List<String> {
            return listOf("ls-files", "-s", "-z", "--", "$LITERAL_PATHSPEC_PREFIX$path")
        }

        /** The `git cat-file blob` arguments of [blobId], or null when it is not a full hex object id. */
        internal fun catFileBlobArguments(blobId: String): List<String> {
            require(HEX_BLOB_ID.matches(blobId)) { "Invalid blob id" }
            return listOf("cat-file", "blob", blobId)
        }

        /**
         * The `git hash-object -w --no-filters` arguments: writes the already-clean bytes of [file] as a loose object
         * and prints its id. It never touches refs or the index.
         */
        internal fun hashObjectArguments(file: Path): List<String> {
            return listOf("hash-object", "-w", "--no-filters", "--", file.toString())
        }

        /** The `git update-index` parameters that point [path] at [blobId] with [mode] (one argument, commas split it). */
        internal fun updateIndexCacheInfoParameters(mode: String, blobId: String, path: String): List<String> {
            return listOf("--cacheinfo", "$mode,$blobId,$path")
        }

        /** The `git check-attr -z filter` arguments of [path] (check-attr takes plain paths, not pathspec magic). */
        internal fun checkAttrFilterArguments(path: String): List<String> {
            return listOf("check-attr", "-z", "filter", "--", path)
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

        /** The `git rev-list` arguments for the first-parent merge commits of [refName] in the last [sinceDays] days. The trailing `--` stops a ref name being read as a path. */
        internal fun firstParentMergeCountArguments(refName: String, sinceDays: Int): List<String> {
            return listOf("rev-list", "--count", "--first-parent", "--merges", "--since=$sinceDays.days.ago", refName, "--")
        }

        /** The `git merge-base` arguments for the best common ancestor of [first] and [second]. */
        internal fun mergeBaseArguments(first: String, second: String): List<String> {
            return listOf("merge-base", first, second, "--")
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
         *
         * Both scopes list local branches, tags and `HEAD`, plus remote-tracking branches when [scope] includes
         * remotes. Refs of any other namespace (`refs/diffy/backups`, `refs/notes`, `refs/stash`, ...) and the `HEAD`
         * of other work trees are never listed. `--ignore-missing` keeps an unborn `HEAD` from failing the read.
         */
        internal fun logArguments(scope: HistoryScope, order: HistoryOrder, limit: Int, skip: Int): List<String> {
            val refs = if (scope.includeRemotes) {
                listOf("--ignore-missing", "--branches", "--remotes", "--tags", "HEAD")
            } else {
                listOf("--ignore-missing", "--branches", "--tags", "HEAD")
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