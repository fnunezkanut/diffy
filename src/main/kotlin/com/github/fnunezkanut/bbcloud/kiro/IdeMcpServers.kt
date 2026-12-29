package com.github.fnunezkanut.bbcloud.kiro

import com.github.fnunezkanut.bbcloud.kiro.acp.AcpHttpHeader
import com.github.fnunezkanut.bbcloud.kiro.acp.AcpHttpMcpServer
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import java.nio.file.Path

/** Builds the `intellij-ide` session MCP server that gives kiro-cli this IDE's own tools for a project. */
object IdeMcpServers {
    /** The name kiro-cli shows as `@intellij-ide/<tool>`; distinct from a user-configured `intellij`/`jetbrains` server. */
    const val SERVER_NAME = "intellij-ide"

    /** The header the IDE's MCP server reads to pick the project. */
    const val PROJECT_PATH_HEADER = "IJ_MCP_SERVER_PROJECT_PATH"

    private val LOG = logger<IdeMcpServers>()

    /**
     * The IDE's MCP server for [project], or null when the MCP Server plugin is absent, disabled, stopped or not granted
     * consent. The project path header is `project.basePath`, falling back to [projectRoot].
     */
    fun forProject(project: Project, projectRoot: Path): AcpHttpMcpServer? {
        val provider = ApplicationManager.getApplication().getService(IdeMcpServerEndpointProvider::class.java)
        val url = provider?.streamUrl()
        LOG.debug("IDE MCP server provider present: ${provider != null}, stream URL: $url")
        if (url == null) {
            return null
        }
        val path = project.basePath ?: projectRoot.toAbsolutePath().normalize().toString()
        return AcpHttpMcpServer(
            name = SERVER_NAME,
            url = url,
            headers = listOf(AcpHttpHeader(name = PROJECT_PATH_HEADER, value = path))
        )
    }
}