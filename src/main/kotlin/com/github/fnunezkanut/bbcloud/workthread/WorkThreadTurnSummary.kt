package com.github.fnunezkanut.bbcloud.workthread

import kotlin.time.Instant

/**
 * One kiro-cli turn of a work thread, in the order the transcript shows them: its [kind], when it started (null for a
 * turn replayed after a restart), and the credits and duration kiro-cli reported once it ended.
 */
data class WorkThreadTurnSummary(val kind: WorkThreadTurnKind, val startedAt: Instant?, val credits: Double? = null, val elapsedMillis: Long? = null)