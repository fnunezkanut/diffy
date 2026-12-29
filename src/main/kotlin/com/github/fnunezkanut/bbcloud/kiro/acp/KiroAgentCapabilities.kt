package com.github.fnunezkanut.bbcloud.kiro.acp

/**
 * What kiro-cli's `initialize` result says the agent accepts: [httpMcpServers] for HTTP MCP servers in `session/new` and
 * `session/load`, and [images] for image blocks in `session/prompt`.
 */
data class KiroAgentCapabilities(val httpMcpServers: Boolean, val images: Boolean)