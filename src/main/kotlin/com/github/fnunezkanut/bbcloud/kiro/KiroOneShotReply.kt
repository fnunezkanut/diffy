package com.github.fnunezkanut.bbcloud.kiro

import com.github.fnunezkanut.bbcloud.DiffyBuildInfo
import com.github.fnunezkanut.bbcloud.kiro.acp.KiroAcpPlanSession
import com.github.fnunezkanut.bbcloud.kiro.acp.KiroAcpProcess
import com.github.fnunezkanut.bbcloud.kiro.acp.KiroCliNotLoggedInException
import com.github.fnunezkanut.bbcloud.kiro.acp.KiroCommitMessageTurn
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.util.io.FileUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.file.Path
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.seconds

/** The outcome of [KiroOneShotReply.run]. */
internal sealed interface OneShotReply {
    /** The raw reply text, possibly empty. */
    data class Reply(val text: String) : OneShotReply

    /** kiro-cli is not set up. */
    data object NotSetUp : OneShotReply

    /** kiro-cli refused the session because it is not logged in to Kiro. */
    data object NotLoggedIn : OneShotReply

    /** Any other failure. */
    data object Failed : OneShotReply
}

/**
 * Sends one prompt to a one-shot `kiro-cli acp` session in the IDE temp folder (see [KiroCommitMessageTurn]) and returns
 * the reply. The session is deleted and kiro-cli ended afterwards on a detached cleanup scope, so a stopped request
 * returns at once and the cleanup survives the cancellation of [scope]. The prompt and the reply are never logged.
 */
internal class KiroOneShotReply(private val scope: CoroutineScope) {
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Runs [prompt]; [purpose] names the task in log lines, for example "commit message". */
    suspend fun run(prompt: String, purpose: String): OneShotReply {
        val path = KiroCliSettings.production().resolvedPath()
        if (path == null) {
            LOG.info("Generating a $purpose stopped: kiro-cli is not set up")
            return OneShotReply.NotSetUp
        }
        val cached = (DiffyKiroCliSessionOptionsService.getInstance().state.value as? KiroCliSessionOptionsState.Loaded)
            ?.options
            ?.takeUnless { options -> options.isFallback }
            ?.models
        val tempDir = Path.of(FileUtil.getTempDirectory())
        var process: KiroAcpProcess? = null
        var turn: KiroCommitMessageTurn? = null
        var session: KiroAcpPlanSession? = null
        try {
            return withContext(Dispatchers.IO) {
                val started = KiroAcpProcess.start(
                    kiroCliPath = path,
                    workingDirectory = tempDir,
                    scope = scope,
                    onRequest = { method, params -> turn?.onRequest(method = method, params = params) },
                    onNotification = { method, params -> turn?.onNotification(method = method, params = params) }
                )
                process = started
                val planSession = KiroAcpPlanSession(connection = started.connection)
                session = planSession
                val oneShotTurn = KiroCommitMessageTurn(session = planSession, cachedModels = cached, purpose = purpose)
                turn = oneShotTurn
                val reply = oneShotTurn.run(prompt = prompt, cwd = tempDir, clientVersion = DiffyBuildInfo.version() ?: "unknown")
                OneShotReply.Reply(text = reply)
            }
        } catch (exception: KiroCliNotLoggedInException) {
            LOG.debug("kiro-cli is not logged in to Kiro", exception)
            DiffyKiroCliStatusService.getInstance().reportNotLoggedIn()
            return OneShotReply.NotLoggedIn
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            LOG.debug("Generating a $purpose with kiro-cli failed", exception)
            return OneShotReply.Failed
        } finally {
            cleanUp(process = process, session = session, sessionId = turn?.sessionId, purpose = purpose)
        }
    }

    private fun cleanUp(process: KiroAcpProcess?, session: KiroAcpPlanSession?, sessionId: String?, purpose: String) {
        if (process == null) {
            return
        }
        cleanupScope.launch(NonCancellable + Dispatchers.IO) {
            try {
                if (session != null && sessionId != null) {
                    session.cancel(sessionId = sessionId)
                    withTimeoutOrNull(DELETE_TIMEOUT) { session.deleteSession(sessionId = sessionId) }
                }
            } catch (exception: Exception) {
                LOG.debug("Cleaning up the kiro-cli $purpose session failed", exception)
            } finally {
                process.close()
            }
        }
    }

    private companion object {
        val LOG = logger<KiroOneShotReply>()
        val DELETE_TIMEOUT = 2.seconds
    }
}