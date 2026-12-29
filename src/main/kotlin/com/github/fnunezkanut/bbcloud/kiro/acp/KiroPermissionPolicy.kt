package com.github.fnunezkanut.bbcloud.kiro.acp

import com.intellij.openapi.util.io.FileUtil
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.nio.file.InvalidPathException
import java.nio.file.Path

/** The option to answer a `session/request_permission` with (null: cancel), and the files it rejected. */
data class KiroPermissionDecision(val optionId: String?, val rejectedPaths: List<String>)

/** The `session/request_permission` answer: the selected [KiroPermissionDecision.optionId], or cancelled when null. */
internal fun KiroPermissionDecision.toAcpResult(): JsonObject {
    val selected = optionId
    return buildJsonObject {
        putJsonObject(key = "outcome") {
            if (selected == null) {
                put(key = "outcome", value = "cancelled")
            } else {
                put(key = "outcome", value = "selected")
                put(key = "optionId", value = selected)
            }
        }
    }
}

/**
 * Answers kiro-cli's permission requests while it plans. In supervised mode kiro-cli asks once, at the end of the turn,
 * to accept every changed file (`_meta.kiro.type` = `turn_approval`): that is accepted only when the plan file is the
 * only changed file, and rejected (which reverts every change) otherwise. Every other request, such as a shell
 * command, is allowed.
 */
internal object KiroPermissionPolicy {
    private const val TURN_APPROVAL = "turn_approval"

    fun decide(params: JsonObject?, allowedFile: Path): KiroPermissionDecision {
        val options = optionsOf(params = params)
        val kiroMeta = ((params?.get("_meta") as? JsonObject)?.get("kiro") as? JsonObject)
        val type = (kiroMeta?.get("type") as? JsonPrimitive)?.contentOrNull
        if (type != TURN_APPROVAL) {
            return KiroPermissionDecision(optionId = optionOf(options = options, kinds = ALLOW_KINDS), rejectedPaths = emptyList())
        }
        val files = (kiroMeta["files"] as? JsonArray)
            ?.mapNotNull { file -> ((file as? JsonObject)?.get("path") as? JsonPrimitive)?.contentOrNull }
            .orEmpty()
        val allowed = normalized(path = allowedFile.toString())
        val others = files.filterNot { file -> allowed != null && FileUtil.pathsEqual(normalized(path = file), allowed) }
        if (others.isEmpty()) {
            return KiroPermissionDecision(optionId = optionOf(options = options, kinds = ALLOW_KINDS), rejectedPaths = emptyList())
        }
        return KiroPermissionDecision(optionId = optionOf(options = options, kinds = REJECT_KINDS), rejectedPaths = others)
    }

    /** Accepts any request, a turn approval included; used for Implement turns, which may change any file. */
    fun acceptAll(params: JsonObject?): KiroPermissionDecision {
        return KiroPermissionDecision(optionId = optionOf(options = optionsOf(params = params), kinds = ALLOW_KINDS), rejectedPaths = emptyList())
    }

    /** Rejects any request; used once a turn's time limit is reached. */
    fun rejectAll(params: JsonObject?): KiroPermissionDecision {
        return KiroPermissionDecision(optionId = optionOf(options = optionsOf(params = params), kinds = REJECT_KINDS), rejectedPaths = emptyList())
    }

    private fun optionsOf(params: JsonObject?): List<JsonObject> {
        return (params?.get("options") as? JsonArray)?.mapNotNull { option -> option as? JsonObject }.orEmpty()
    }

    private fun optionOf(options: List<JsonObject>, kinds: List<String>): String? {
        return kinds.firstNotNullOfOrNull { kind ->
            options.firstOrNull { option -> (option["kind"] as? JsonPrimitive)?.contentOrNull == kind }
                ?.let { option -> (option["optionId"] as? JsonPrimitive)?.contentOrNull }
        }
    }

    private fun normalized(path: String): String? {
        return try {
            Path.of(path).toAbsolutePath().normalize().toString()
        } catch (_: InvalidPathException) {
            null
        }
    }

    private val ALLOW_KINDS = listOf("allow_once", "allow_always")
    private val REJECT_KINDS = listOf("reject_once", "reject_always")
}