package com.github.fnunezkanut.bbcloud.kiro

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.openapi.diagnostic.logger
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import kotlin.time.TimeSource

/** The production [KiroCliProbe]: runs `<path> --version` with a 5 second timeout. The output is never logged. */
internal class ProcessKiroCliProbe : KiroCliProbe {
    override fun probe(path: String): KiroCliStatus {
        val trimmed = path.trim()
        if (trimmed.isEmpty()) {
            return KiroCliStatus.NotSet
        }
        val executable = try {
            Path.of(trimmed)
        } catch (_: InvalidPathException) {
            return KiroCliStatus.NotExecutable(path = trimmed)
        }
        if (!Files.isRegularFile(executable) || !Files.isExecutable(executable)) {
            return KiroCliStatus.NotExecutable(path = trimmed)
        }
        val commandLine = GeneralCommandLine(trimmed, "--version")
            .withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.CONSOLE)
        val started = TimeSource.Monotonic.markNow()
        return try {
            val output = CapturingProcessHandler(commandLine).runProcess(PROCESS_TIMEOUT_MS)
            val exitCode = if (output.isTimeout) -1 else output.exitCode
            LOG.debug("kiro-cli --version finished: exitCode=$exitCode in ${started.elapsedNow().inWholeMilliseconds} ms")
            val version = if (exitCode == 0) KiroCliVersionParser.parse(output = output.stdout) else null
            if (version == null) {
                KiroCliStatus.Failed(path = trimmed, exitCode = exitCode)
            } else {
                KiroCliStatus.Found(path = trimmed, version = version)
            }
        } catch (exception: ExecutionException) {
            LOG.debug("kiro-cli --version could not be started", exception)
            KiroCliStatus.Failed(path = trimmed, exitCode = null)
        }
    }

    companion object {
        private val LOG = logger<ProcessKiroCliProbe>()
        private const val PROCESS_TIMEOUT_MS = 5_000
    }
}