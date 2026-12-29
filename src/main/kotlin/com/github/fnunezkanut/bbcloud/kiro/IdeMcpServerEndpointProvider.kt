package com.github.fnunezkanut.bbcloud.kiro

/**
 * Tells Specy where this IDE's MCP server listens. Registered by `diffy-mcpServer.xml` only when the IDE's MCP Server
 * plugin is installed and enabled; without it there is no such service and Specy offers no IDE tools.
 */
interface IdeMcpServerEndpointProvider {
    /** The Streamable HTTP URL of this IDE's MCP server when it is enabled, running and consent is granted; null otherwise. */
    fun streamUrl(): String?
}

/** [url] when the MCP server is [enabled], its consent is granted and it is [running], and [url] is not blank; else null. */
internal fun ideMcpStreamUrl(enabled: Boolean, consentGranted: Boolean, running: Boolean, url: String?): String? {
    if (!enabled || !consentGranted || !running || url.isNullOrBlank()) {
        return null
    }
    return url
}