package com.github.fnunezkanut.bbcloud.kiro

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.openapi.diagnostic.logger
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import kotlin.time.TimeSource

/**
 * The production [KiroCliLoginProbe]: runs `<path> whoami --format json` with a 5 second timeout. The output holds the
 * user's email and start URL, so it is never logged; only the exit code, the time taken and the resulting status are.
 */
internal class ProcessKiroCliLoginProbe : KiroCliLoginProbe {
    override fun probe(path: String): KiroCliLoginStatus {
        val trimmed = path.trim()
        if (trimmed.isEmpty()) {
            return KiroCliLoginStatus.Unknown
        }
        val executable = try {
            Path.of(trimmed)
        } catch (_: InvalidPathException) {
            return KiroCliLoginStatus.Unknown
        }
        if (!Files.isRegularFile(executable) || !Files.isExecutable(executable)) {
            return KiroCliLoginStatus.Unknown
        }
        val commandLine = GeneralCommandLine(trimmed, "whoami", "--format", "json")
            .withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.CONSOLE)
        val started = TimeSource.Monotonic.markNow()
        return try {
            val output = CapturingProcessHandler(commandLine).runProcess(PROCESS_TIMEOUT_MS)
            val status = if (output.isTimeout) {
                KiroCliLoginStatus.CheckFailed
            } else {
                KiroCliWhoamiParser.parse(exitCode = output.exitCode, stdout = output.stdout, stderr = output.stderr)
            }
            LOG.debug(
                "kiro-cli whoami finished: exitCode=${if (output.isTimeout) -1 else output.exitCode} " +
                    "in ${started.elapsedNow().inWholeMilliseconds} ms, status=${status.javaClass.simpleName}"
            )
            status
        } catch (exception: ExecutionException) {
            LOG.debug("kiro-cli whoami could not be started", exception)
            KiroCliLoginStatus.CheckFailed
        }
    }

    companion object {
        private val LOG = logger<ProcessKiroCliLoginProbe>()
        private const val PROCESS_TIMEOUT_MS = 5_000
    }
}