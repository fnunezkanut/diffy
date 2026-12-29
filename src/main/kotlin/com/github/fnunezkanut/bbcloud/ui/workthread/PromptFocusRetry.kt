package com.github.fnunezkanut.bbcloud.ui.workthread

private val FOCUS_ATTEMPT_DELAYS_MILLIS = longArrayOf(0L, 50L, 150L, 400L)

/** Milliseconds to wait before focus attempt [attempt] (0-based) of the Specy prompt, or null once the attempts are used up. */
internal fun nextFocusAttemptDelayMillis(attempt: Int): Long? {
    return FOCUS_ATTEMPT_DELAYS_MILLIS.getOrNull(index = attempt)
}