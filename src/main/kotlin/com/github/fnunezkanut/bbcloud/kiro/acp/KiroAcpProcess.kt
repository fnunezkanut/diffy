package com.github.fnunezkanut.bbcloud.kiro.acp

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.openapi.diagnostic.logger
import com.intellij.util.concurrency.AppExecutorUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import java.io.BufferedWriter
import java.io.IOException
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * A running `kiro-cli acp` process and its [connection]. It is started with the arguments the JetBrains Air plugin uses
 * for Kiro (`~/.jetbrains/acp.json`). Lines read and written are never logged. [close] ends kiro-cli and the processes it
 * started, such as MCP servers.
 */
internal class KiroAcpProcess private constructor(private val process: Process, val connection: AcpJsonRpcConnection, private val readerJob: Job) {
    fun close() {
        readerJob.cancel()
        val tree = process.toHandle().descendants().toList() + process.toHandle()
        tree.forEach { handle -> handle.destroy() }
        AppExecutorUtil.getAppScheduledExecutorService().schedule(
            { tree.filter { handle -> handle.isAlive }.forEach { handle -> handle.destroyForcibly() } },
            FORCE_KILL_DELAY_SECONDS,
            TimeUnit.SECONDS
        )
        LOG.debug("kiro-cli acp closed (pid ${process.pid()}, ${tree.size - 1} child processes)")
    }

    companion object {
        private val LOG = logger<KiroAcpProcess>()
        private const val FORCE_KILL_DELAY_SECONDS = 2L

        /** Arguments of the JetBrains Air Kiro entry in `~/.jetbrains/acp.json`. */
        val ACP_ARGUMENTS = listOf("acp", "--agent-engine=v3", "--workspace-trust=trusted")

        /**
         * Starts `kiro-cli acp` in [workingDirectory]. Throws [IOException] when it cannot start. The reader runs on
         * [scope]; when kiro-cli exits every waiting request fails.
         */
        fun start(
            kiroCliPath: String,
            workingDirectory: Path,
            scope: CoroutineScope,
            onRequest: suspend (method: String, params: JsonObject?) -> JsonObject?,
            onNotification: (method: String, params: JsonObject?) -> Unit
        ): KiroAcpProcess {
            val process = try {
                GeneralCommandLine(listOf(kiroCliPath) + ACP_ARGUMENTS)
                    .withWorkingDirectory(workingDirectory)
                    .withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.CONSOLE)
                    .toProcessBuilder()
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start()
            } catch (exception: ExecutionException) {
                throw IOException("kiro-cli acp could not be started", exception)
            }
            val writer: BufferedWriter = process.outputStream.bufferedWriter(Charsets.UTF_8)
            val connection = AcpJsonRpcConnection(
                writeLine = { line ->
                    try {
                        writer.write(line)
                        writer.newLine()
                        writer.flush()
                    } catch (exception: IOException) {
                        LOG.debug("Writing to kiro-cli acp failed", exception)
                    }
                },
                onRequest = onRequest,
                onNotification = onNotification
            )
            val readerJob = scope.launch(Dispatchers.IO) {
                try {
                    process.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                        lines.forEach { line -> connection.onLine(line = line) }
                    }
                } catch (exception: IOException) {
                    LOG.debug("Reading from kiro-cli acp failed", exception)
                } finally {
                    connection.failAll(cause = IOException("kiro-cli exited"))
                }
            }
            LOG.debug("kiro-cli acp started (pid ${process.pid()})")
            return KiroAcpProcess(process = process, connection = connection, readerJob = readerJob)
        }
    }
}