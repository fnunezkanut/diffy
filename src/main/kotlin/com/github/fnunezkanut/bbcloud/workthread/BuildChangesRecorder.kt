package com.github.fnunezkanut.bbcloud.workthread

import com.github.fnunezkanut.bbcloud.git.view.GitProcessOutput
import com.github.fnunezkanut.bbcloud.git.view.GitViewProcessRunner
import com.github.fnunezkanut.bbcloud.git.view.PlatformGitViewProcessRunner
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.util.io.FileUtil
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * Records the working tree of a git repository as a git tree object before and after a Specy build, and diffs the two.
 * A snapshot copies the repository's index to a temporary file and runs `git add -A` and `git write-tree` with
 * `GIT_INDEX_FILE` pointing at the copy, so the user's index, refs and working tree are never touched; it only adds
 * loose objects that `git gc` prunes later.
 *
 * Every function is blocking; call them on `Dispatchers.IO`.
 */
class BuildChangesRecorder(private val runner: GitViewProcessRunner) {
    /** The tree hash of the working tree of the repository at [repositoryRoot]; null on any failure. */
    fun snapshotTree(repositoryRoot: Path): String? {
        var temp: Path? = null
        return try {
            val index = indexPath(repositoryRoot = repositoryRoot) ?: return null
            val tempIndex = FileUtil.createTempFile("diffy-build-index", null).toPath()
            temp = tempIndex
            if (Files.exists(index)) {
                Files.copy(index, tempIndex, StandardCopyOption.REPLACE_EXISTING)
            } else {
                Files.deleteIfExists(tempIndex)
            }
            val environment = mapOf(GIT_INDEX_FILE to tempIndex.toString())
            val add = runner.run(workingDir = repositoryRoot, arguments = listOf("add", "-A", "--", "."), environment = environment)
            if (!add.success) {
                logFailure(command = "add", output = add)
                return null
            }
            val writeTree = runner.run(workingDir = repositoryRoot, arguments = listOf("write-tree"), environment = environment)
            if (!writeTree.success) {
                logFailure(command = "write-tree", output = writeTree)
                return null
            }
            writeTree.stdoutText.trim().takeIf { hash -> HASH.matches(hash) }
        } catch (exception: Exception) {
            LOG.debug("Could not snapshot the working tree of $repositoryRoot", exception)
            null
        } finally {
            temp?.let { path -> deleteTempIndex(path = path) }
        }
    }

    /** One baseline per repository in [repositoryRoots] that could be snapshotted. */
    fun capture(repositoryRoots: List<Path>): List<BuildBaseline> {
        return repositoryRoots.mapNotNull { root ->
            snapshotTree(repositoryRoot = root)?.let { hash -> BuildBaseline(repositoryRoot = root, treeHash = hash) }
        }
    }

    /**
     * Snapshots every repository of [baselines] again and lists the files that changed since, without [planFile]. Null
     * when no file changed in any repository.
     */
    fun compare(baselines: List<BuildBaseline>, projectRoot: Path, planFile: Path): BuildChanges? {
        val after = mutableListOf<BuildBaseline>()
        val files = mutableListOf<BuildChangedFile>()
        baselines.forEach { baseline ->
            val afterHash = snapshotTree(repositoryRoot = baseline.repositoryRoot)
            if (afterHash == null) {
                after += baseline
            } else {
                after += baseline.copy(afterTreeHash = afterHash)
                if (afterHash != baseline.treeHash) {
                    files += diffFiles(baseline = baseline, afterHash = afterHash, projectRoot = projectRoot, planFile = planFile)
                }
            }
        }
        LOG.debug("Compared ${baselines.size} build baselines: ${files.size} changed files")
        return if (files.isEmpty()) null else BuildChanges(baselines = after, files = files)
    }

    /** The content of [path] in the tree the build started from; null when the file did not exist then. */
    fun readBefore(baseline: BuildBaseline, path: String): ByteArray? {
        val output = runner.run(workingDir = baseline.repositoryRoot, arguments = listOf("cat-file", "blob", "${baseline.treeHash}:$path"))
        return if (output.success) output.stdout else null
    }

    /** The git mode of [path] in the tree the build started from (`100644`, `100755`, `120000`, `160000`); null when missing. */
    fun readMode(baseline: BuildBaseline, path: String): String? {
        val output = runner.run(workingDir = baseline.repositoryRoot, arguments = listOf("ls-tree", baseline.treeHash, "--", path))
        if (!output.success) {
            return null
        }
        return output.stdoutText.lineSequence().firstOrNull { line -> line.isNotBlank() }?.substringBefore(' ')?.takeIf { mode -> mode.isNotEmpty() }
    }

    /** The repository-relative paths that changed after the build ended; empty when the end of the build is unknown. */
    fun changedSinceBuild(baseline: BuildBaseline): Set<String> {
        val afterHash = baseline.afterTreeHash ?: return emptySet()
        val fresh = snapshotTree(repositoryRoot = baseline.repositoryRoot) ?: return emptySet()
        if (fresh == afterHash) {
            return emptySet()
        }
        val output = runner.run(
            workingDir = baseline.repositoryRoot,
            arguments = listOf("diff", "--name-only", "-z", "--no-renames", afterHash, fresh)
        )
        if (!output.success) {
            logFailure(command = "diff", output = output)
            return emptySet()
        }
        return output.stdoutText.split('\u0000').filter { path -> path.isNotEmpty() }.toSet()
    }

    private fun diffFiles(baseline: BuildBaseline, afterHash: String, projectRoot: Path, planFile: Path): List<BuildChangedFile> {
        val nameStatus = runner.run(
            workingDir = baseline.repositoryRoot,
            arguments = listOf("diff", "--name-status", "-z", "--no-renames", baseline.treeHash, afterHash)
        )
        val numstat = runner.run(
            workingDir = baseline.repositoryRoot,
            arguments = listOf("diff", "--numstat", "-z", "--no-renames", baseline.treeHash, afterHash)
        )
        if (!nameStatus.success) {
            logFailure(command = "diff", output = nameStatus)
            return emptyList()
        }
        return BuildDiffParser.changedFiles(
            repositoryRoot = baseline.repositoryRoot,
            projectRoot = projectRoot,
            nameStatus = nameStatus.stdoutText,
            numstat = if (numstat.success) numstat.stdoutText else "",
            excluded = planFile
        )
    }

    private fun indexPath(repositoryRoot: Path): Path? {
        val output = runner.run(workingDir = repositoryRoot, arguments = listOf("rev-parse", "--git-path", "index"))
        if (!output.success) {
            logFailure(command = "rev-parse", output = output)
            return null
        }
        val text = output.stdoutText.trim()
        if (text.isEmpty()) {
            return null
        }
        return try {
            repositoryRoot.resolve(text).normalize()
        } catch (_: InvalidPathException) {
            null
        }
    }

    private fun deleteTempIndex(path: Path) {
        try {
            Files.deleteIfExists(path)
            Files.deleteIfExists(path.resolveSibling("${path.fileName}.lock"))
        } catch (exception: Exception) {
            LOG.debug("Could not delete the temporary build index", exception)
        }
    }

    private fun logFailure(command: String, output: GitProcessOutput) {
        LOG.debug("git $command failed for a build snapshot: exitCode=${output.exitCode}, timedOut=${output.timedOut}")
    }

    companion object {
        private val LOG = logger<BuildChangesRecorder>()
        private const val GIT_INDEX_FILE = "GIT_INDEX_FILE"
        private val HASH = Regex("[0-9a-f]{40}|[0-9a-f]{64}")

        /** The recorder that runs real git processes. */
        fun production(): BuildChangesRecorder {
            return BuildChangesRecorder(runner = PlatformGitViewProcessRunner())
        }
    }
}

/**
 * The repositories a build snapshots: those whose root equals, is inside, or contains [projectRoot], each once.
 */
internal fun buildRepositoryRoots(projectRoot: Path, repositoryRoots: List<Path>): List<Path> {
    val project = projectRoot.toAbsolutePath().normalize()
    return repositoryRoots
        .map { root -> root.toAbsolutePath().normalize() }
        .filter { root -> root.startsWith(project) || project.startsWith(root) }
        .distinct()
}