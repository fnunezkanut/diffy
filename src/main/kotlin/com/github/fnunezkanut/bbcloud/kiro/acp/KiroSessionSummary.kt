package com.github.fnunezkanut.bbcloud.kiro.acp

/** One entry of kiro-cli's `session/list`: a session in [cwd] with its [title]; [updatedAt] is an ISO-8601 time. */
data class KiroSessionSummary(val sessionId: String, val cwd: String, val title: String, val updatedAt: String)