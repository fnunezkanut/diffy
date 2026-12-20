package com.github.fnunezkanut.bbcloud.git.view

import com.github.fnunezkanut.bbcloud.git.backgroundEnvironment
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.openapi.diagnostic.logger
import git4idea.config.GitExecutableManager
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.time.TimeSource

/** The raw result of one git process: exit code, stdout bytes, and stderr text. */
class GitProcessOutput(val exitCode: Int, val stdout: ByteArray, val stderr: String, val timedOut: Boolean) {
    val success: Boolean
        get() = !timedOut && exitCode == 0

    val stdoutText: String
        get() = String(stdout, StandardCharsets.UTF_8)

    /** One char per byte, so parsed diff output can be patched and written back without changing any byte. */
    val stdoutLatin1: String
        get() = String(stdout, StandardCharsets.ISO_8859_1)
}

/**
 * Runs read-only git commands for the git view and returns stdout unchanged. [com.github.fnunezkanut.bbcloud.git.GitCommandRunner]
 * merges stdout and stderr into one formatted string, which cannot be parsed reliably for NUL-separated output or file
 * contents, so the view reads through this seam instead. It is an interface so the data source can be unit tested.
 *
 * The writes that run here are `git hash-object -w --no-filters` (only adds a loose object) and `git commit-tree` with
 * the environment overload (writes new commit objects for a squash). Neither changes a ref, the index or the working
 * tree, so they can run before Git4Idea's ref and index updates.
 */
fun interface GitViewProcessRunner {
    fun run(workingDir: Path, arguments: List<String>): GitProcessOutput

    /**
     * Runs git with extra [environment] variables, used for the author identity and date of `commit-tree`. The default
     * ignores them so read-only test runners stay simple; [PlatformGitViewProcessRunner] applies them.
     */
    fun run(workingDir: Path, arguments: List<String>, environment: Map<String, String>): GitProcessOutput {
        return run(workingDir = workingDir, arguments = arguments)
    }
}

/**
 * The production [GitViewProcessRunner]: a plain git process with the unattended environment
 * ([backgroundEnvironment]), so it never prompts, and a 60 second timeout. `--no-optional-locks` keeps read commands
 * such as `git status` from taking the index lock while the IDE works on the same repository.
 */
class PlatformGitViewProcessRunner : GitViewProcessRunner {
    override fun run(workingDir: Path, arguments: List<String>): GitProcessOutput {
        return execute(workingDir = workingDir, arguments = arguments, environment = emptyMap())
    }

    override fun run(workingDir: Path, arguments: List<String>, environment: Map<String, String>): GitProcessOutput {
        return execute(workingDir = workingDir, arguments = arguments, environment = environment)
    }

    private fun execute(workingDir: Path, arguments: List<String>, environment: Map<String, String>): GitProcessOutput {
        val gitExecutable = GitExecutableManager.getInstance().pathToGit
        val commandLine = GeneralCommandLine(gitExecutable)
            .withParameters(listOf("--no-optional-locks", "-c", "core.quotepath=off", "-c", "color.ui=never") + arguments)
            .withWorkDirectory(workingDir.toFile())
            .withCharset(StandardCharsets.UTF_8)
        commandLine.withEnvironment(
            backgroundEnvironment(parent = commandLine.parentEnvironment) + environment
        )
        val started = TimeSource.Monotonic.markNow()
        LOG.debug("Running git ${arguments.firstOrNull()} in $workingDir")
        return try {
            val process = commandLine.createProcess()
            process.outputStream.close()
            val stderr = CompletableFuture.supplyAsync { String(process.errorStream.readAllBytes(), StandardCharsets.UTF_8) }
            val stdout = process.inputStream.readAllBytes()
            val finished = process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
            }
            val exitCode = if (finished) process.exitValue() else -1
            LOG.debug("Finished git ${arguments.firstOrNull()}: exitCode=$exitCode in ${started.elapsedNow().inWholeMilliseconds} ms")
            GitProcessOutput(
                exitCode = exitCode,
                stdout = stdout,
                stderr = stderr.get(STDERR_WAIT_SECONDS, TimeUnit.SECONDS),
                timedOut = !finished
            )
        } catch (exception: Exception) {
            LOG.debug("Git process failed: git ${arguments.firstOrNull()}", exception)
            GitProcessOutput(exitCode = -1, stdout = ByteArray(0), stderr = exception.message.orEmpty(), timedOut = false)
        }
    }

    companion object {
        private val LOG = logger<PlatformGitViewProcessRunner>()
        private const val TIMEOUT_SECONDS = 60L
        private const val STDERR_WAIT_SECONDS = 5L
    }
}