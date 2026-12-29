package com.github.fnunezkanut.bbcloud.ui.specy

/**
 * Remembers one prompt focus request made while no prompt is shown (the Stop button replaces it during a turn),
 * so the prompt that appears next can still take it. Requests are conflated and expire after [maxAgeMillis].
 */
internal class PendingPromptFocus(private val maxAgeMillis: Long, private val clock: () -> Long = System::currentTimeMillis) {
    private var requestedAt: Long? = null

    @Synchronized
    fun request() {
        requestedAt = clock()
    }

    /** Returns true once for a request that is still fresh, and forgets it. */
    @Synchronized
    fun consume(): Boolean {
        val at = requestedAt ?: return false
        requestedAt = null
        return clock() - at <= maxAgeMillis
    }

    @Synchronized
    fun clear() {
        requestedAt = null
    }
}