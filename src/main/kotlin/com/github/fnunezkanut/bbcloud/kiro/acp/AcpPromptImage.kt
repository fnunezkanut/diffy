package com.github.fnunezkanut.bbcloud.kiro.acp

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** An image sent inline in `session/prompt`: [base64Data] of the file, its [mimeType] and the file's [uri]. */
data class AcpPromptImage(val mimeType: String, val base64Data: String, val uri: String) {
    fun toJson(): JsonObject {
        return buildJsonObject {
            put(key = "type", value = "image")
            put(key = "mimeType", value = mimeType)
            put(key = "data", value = base64Data)
            put(key = "uri", value = uri)
        }
    }
}