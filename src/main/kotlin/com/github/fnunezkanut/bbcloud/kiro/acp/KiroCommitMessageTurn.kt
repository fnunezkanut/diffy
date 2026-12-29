package com.github.fnunezkanut.bbcloud.kiro.acp

import com.github.fnunezkanut.bbcloud.kiro.KiroCliModel
import com.github.fnunezkanut.bbcloud.kiro.KiroCliSessionOptionsParser
import com.github.fnunezkanut.bbcloud.kiro.KiroCommitMessageModelChooser
import com.intellij.openapi.diagnostic.logger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.nio.file.Path
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * One commit message turn over an ACP [session]: a new session, the model from [KiroCommitMessageModelChooser] (read
 * from [cachedModels], else from the session's own options, waiting at most [optionsWait] for them), memory reflection
 * and autopilot off, one prompt. Every permission request is rejected, so kiro-cli can neither run commands nor change
 * files. Wire [onRequest] and [onNotification] into the connection of [session]. The prompt and the reply are never
 * logged.
 */
internal class KiroCommitMessageTurn(
    private val session: KiroAcpPlanSession,
    private val cachedModels: List<KiroCliModel>?,
    private val optionsWait: Duration = 1.seconds,
    private val purpose: String = "commit message"
) {
    /** The id of the session once `session/new` returned; cleanup reads it. */
    @Volatile
    var sessionId: String? = null
        private set

    private val sessionModels = MutableStateFlow<List<KiroCliModel>?>(null)
    private val reply = StringBuilder()

    fun onNotification(method: String, params: JsonObject?) {
        if (method != SESSION_UPDATE) {
            return
        }
        val known = sessionId
        val notified = (params?.get("sessionId") as? JsonPrimitive)?.contentOrNull
        if (known != null && notified != null && notified != known) {
            return
        }
        val update = params?.get("update") as? JsonObject
        if ((update?.get("sessionUpdate") as? JsonPrimitive)?.contentOrNull == CONFIG_OPTION_UPDATE) {
            KiroCliSessionOptionsParser.parse(result = update)?.let { options -> sessionModels.value = options.models }
            return
        }
        if (known == null) {
            return
        }
        val event = KiroSessionUpdateParser.parse(params = params)
        if (event is KiroAgentEvent.MessageChunk) {
            synchronized(reply) {
                reply.append(event.text)
            }
        }
    }

    fun onRequest(method: String, params: JsonObject?): JsonObject? {
        if (method != REQUEST_PERMISSION) {
            return null
        }
        LOG.info("Rejected a kiro-cli permission request while writing a $purpose")
        return KiroPermissionPolicy.rejectAll(params = params).toAcpResult()
    }

    /** Runs the turn in [cwd] and returns the reply text, empty when kiro-cli wrote nothing. */
    suspend fun run(prompt: String, cwd: Path, clientVersion: String): String {
        session.initialize(clientVersion = clientVersion)
        val id = session.newSession(cwd = cwd)
        sessionId = id
        val models = cachedModels
            ?: sessionModels.value
            ?: withTimeoutOrNull(optionsWait) { sessionModels.filterNotNull().first() }
        val modelId = KiroCommitMessageModelChooser.choose(models = models.orEmpty())
        session.configure(
            sessionId = id,
            model = modelId,
            effort = KiroCommitMessageModelChooser.effortFor(model = models?.firstOrNull { model -> model.id == modelId }),
            memoryReflection = false,
            autopilot = false
        )
        LOG.info("Generating a $purpose with kiro-cli model $modelId")
        val stopReason = session.prompt(sessionId = id, text = prompt)
        val text = synchronized(reply) { reply.toString() }
        LOG.debug("kiro-cli finished the $purpose turn: stopReason=$stopReason, replyLength=${text.length}")
        return text
    }

    private companion object {
        val LOG = logger<KiroCommitMessageTurn>()
        const val SESSION_UPDATE = "session/update"
        const val CONFIG_OPTION_UPDATE = "config_option_update"
        const val REQUEST_PERMISSION = "session/request_permission"
    }
}