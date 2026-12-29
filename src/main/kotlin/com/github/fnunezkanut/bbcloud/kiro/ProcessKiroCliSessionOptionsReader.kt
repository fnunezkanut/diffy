package com.github.fnunezkanut.bbcloud.kiro

import com.github.fnunezkanut.bbcloud.DiffyBuildInfo
import com.github.fnunezkanut.bbcloud.kiro.acp.KiroAcpProcess
import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.openapi.diagnostic.logger
import com.intellij.util.concurrency.AppExecutorUtil
import java.io.BufferedWriter
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * The production [KiroCliSessionOptionsReader]: runs `<path> acp` with the JetBrains Air arguments in [read]'s `cwd` and talks to it through
 * [KiroCliOptionsHandshake]. When the session reports no models, it waits 5 seconds for them and then falls back to
 * `auto`. The process is killed when the exchange ends or after 30 seconds. Its output is never logged.
 */
internal class ProcessKiroCliSessionOptionsReader : KiroCliSessionOptionsReader {
    override fun read(path: String, cwd: Path): KiroCliSessionOptionsState {
        val trimmed = path.trim()
        if (trimmed.isEmpty() || !Files.isDirectory(cwd)) {
            LOG.info("kiro-cli session options were not read: no kiro-cli path or no working folder")
            return KiroCliSessionOptionsState.Unavailable
        }
        val started = TimeSource.Monotonic.markNow()
        val process = try {
            GeneralCommandLine(listOf(trimmed) + KiroAcpProcess.ACP_ARGUMENTS)
                .withWorkingDirectory(cwd)
                .withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.CONSOLE)
                .toProcessBuilder()
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
        } catch (exception: ExecutionException) {
            LOG.debug("kiro-cli acp could not be started", exception)
            return KiroCliSessionOptionsState.Unavailable
        } catch (exception: IOException) {
            LOG.debug("kiro-cli acp could not be started", exception)
            return KiroCliSessionOptionsState.Unavailable
        }
        val watchdog = AppExecutorUtil.getAppScheduledExecutorService().schedule(
            { process.destroyForcibly() },
            TIMEOUT_SECONDS,
            TimeUnit.SECONDS
        )
        val handshake = KiroCliOptionsHandshake(cwd = cwd.toString(), clientVersion = DiffyBuildInfo.version().orEmpty())
        try {
            exchange(process = process, handshake = handshake)
        } catch (exception: IOException) {
            LOG.debug("Talking to kiro-cli acp failed", exception)
        } catch (exception: InterruptedException) {
            LOG.debug("Reading the kiro-cli session options was interrupted", exception)
            Thread.currentThread().interrupt()
        } finally {
            watchdog.cancel(false)
            process.destroy()
        }
        val options = handshake.options
        if (handshake.usedFallback) {
            LOG.info("kiro-cli sent no models within ${OPTIONS_WAIT_MILLIS / 1000} s; using the auto model")
        }
        LOG.debug(
            "kiro-cli session options read in ${started.elapsedNow().inWholeMilliseconds} ms: " +
                "models=${options?.models?.size ?: 0}, memoryReflection=${options?.memoryReflection != null}, " +
                "needsUpdate=${handshake.needsUpdate}, notLoggedIn=${handshake.notLoggedIn}, fallback=${handshake.usedFallback}"
        )
        return when {
            options != null -> KiroCliSessionOptionsState.Loaded(options = options)
            handshake.notLoggedIn -> KiroCliSessionOptionsState.NotLoggedIn
            handshake.needsUpdate -> KiroCliSessionOptionsState.NeedsUpdate
            else -> KiroCliSessionOptionsState.Unavailable
        }
    }

    /**
     * Drives [handshake] over the process streams. stdout is read on a pooled thread into a queue, so the wait for the
     * models after `session/new` can end after [OPTIONS_WAIT_MILLIS] even when kiro-cli writes nothing more.
     */
    private fun exchange(process: Process, handshake: KiroCliOptionsHandshake) {
        val writer = process.outputStream.bufferedWriter(Charsets.UTF_8)
        val queue = LinkedBlockingQueue<Any>()
        AppExecutorUtil.getAppExecutorService().execute {
            readLines(process = process, queue = queue)
        }
        writeLines(writer = writer, lines = listOf(handshake.start()))
        var awaitingSince: TimeMark? = null
        while (true) {
            if (handshake.isAwaitingOptions && awaitingSince == null) {
                awaitingSince = TimeSource.Monotonic.markNow()
            }
            val item = if (awaitingSince == null) {
                queue.take()
            } else {
                val remaining = (OPTIONS_WAIT_MILLIS - awaitingSince.elapsedNow().inWholeMilliseconds).coerceAtLeast(0L)
                queue.poll(remaining, TimeUnit.MILLISECONDS)
            }
            if (item === END_OF_STREAM) {
                break
            }
            val reply = if (item is String) handshake.onLine(line = item) else handshake.onOptionsTimeout()
            if (!handshake.isAwaitingOptions) {
                awaitingSince = null
            }
            writeLines(writer = writer, lines = reply.outgoing)
            if (reply.finished) {
                break
            }
        }
    }

    /** Puts every stdout line into [queue], then [END_OF_STREAM] once the stream ends or fails. */
    private fun readLines(process: Process, queue: LinkedBlockingQueue<Any>) {
        try {
            val reader = process.inputStream.bufferedReader(Charsets.UTF_8)
            while (true) {
                val line = reader.readLine() ?: break
                queue.put(line)
            }
        } catch (exception: IOException) {
            LOG.debug("Reading kiro-cli acp output stopped", exception)
        } catch (exception: InterruptedException) {
            LOG.debug("Reading kiro-cli acp output was interrupted", exception)
            Thread.currentThread().interrupt()
        } finally {
            queue.offer(END_OF_STREAM)
        }
    }

    private fun writeLines(writer: BufferedWriter, lines: List<String>) {
        lines.forEach { outgoing ->
            writer.write(outgoing)
            writer.newLine()
        }
        writer.flush()
    }

    companion object {
        private val LOG = logger<ProcessKiroCliSessionOptionsReader>()
        private const val TIMEOUT_SECONDS = 30L
        private const val OPTIONS_WAIT_MILLIS = 5_000L

        // Marks the end of kiro-cli's output in the line queue; compared by identity.
        private val END_OF_STREAM = Any()
    }
}