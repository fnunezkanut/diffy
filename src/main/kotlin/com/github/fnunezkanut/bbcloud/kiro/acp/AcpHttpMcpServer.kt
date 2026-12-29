package com.github.fnunezkanut.bbcloud.kiro.acp

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** An HTTP MCP server for the `mcpServers` list of ACP `session/new` and `session/load`. */
data class AcpHttpMcpServer(val name: String, val url: String, val headers: List<AcpHttpHeader>) {
    /** The ACP `McpServer` http variant: `{"type":"http","name":...,"url":...,"headers":[{"name":...,"value":...}]}`. */
    fun toJson(): JsonObject {
        return buildJsonObject {
            put(key = "type", value = "http")
            put(key = "name", value = name)
            put(key = "url", value = url)
            putJsonArray(key = "headers") {
                headers.forEach { header ->
                    add(
                        buildJsonObject {
                            put(key = "name", value = header.name)
                            put(key = "value", value = header.value)
                        }
                    )
                }
            }
        }
    }
}

/** One HTTP header sent to an [AcpHttpMcpServer]. */
data class AcpHttpHeader(val name: String, val value: String)