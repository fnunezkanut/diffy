package com.github.fnunezkanut.bbcloud.kiro.mcpserver

import com.github.fnunezkanut.bbcloud.kiro.IdeMcpServerEndpointProvider
import com.github.fnunezkanut.bbcloud.kiro.ideMcpStreamUrl
import com.intellij.mcpserver.impl.McpServerService
import com.intellij.mcpserver.settings.McpServerConsent
import com.intellij.mcpserver.settings.McpServerSettings
import com.intellij.openapi.diagnostic.logger

/**
 * Reads the IDE's MCP Server settings and state. The only class compiled against `com.intellij.mcpserver`; it is loaded
 * through `diffy-mcpServer.xml`, so only when the MCP Server plugin is present. Any failure means "not offered".
 */
internal class McpServerPluginEndpointProvider : IdeMcpServerEndpointProvider {
    override fun streamUrl(): String? {
        return try {
            val settings = McpServerSettings.getInstance()
            val service = McpServerService.getInstance()
            val url: String? = service.serverStreamUrl
            ideMcpStreamUrl(
                enabled = settings.enableMcpServer,
                consentGranted = settings.consent == McpServerConsent.GRANTED,
                running = service.isRunning,
                url = url
            )
        } catch (exception: Exception) {
            LOG.debug("Could not read the IDE MCP server state", exception)
            null
        }
    }

    private companion object {
        val LOG = logger<McpServerPluginEndpointProvider>()
    }
}