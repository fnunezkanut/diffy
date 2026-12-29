package com.github.fnunezkanut.bbcloud.ui.workthread

import com.github.fnunezkanut.bbcloud.DiffyBundle
import kotlin.math.roundToLong
import kotlin.time.Duration.Companion.milliseconds

/** Formats the credits and duration kiro-cli reports when a work thread turn ends. */
internal object RunSummaryFormat {
    /** [credits] with at most two decimals and no trailing zeros, for example `1.2` or `0.04`. */
    fun credits(credits: Double): String {
        val hundredths = (credits * 100).roundToLong()
        val whole = hundredths / 100
        val fraction = (hundredths % 100).toString().padStart(2, '0').trimEnd('0')
        return if (fraction.isEmpty()) whole.toString() else "$whole.$fraction"
    }

    /**
     * The status line's summary: the latest turn's [credits] and duration, and the work thread's [totalCredits] when
     * [showTotal] (more than one turn reported credits); null when there is nothing to show.
     */
    fun summary(credits: Double?, elapsedMillis: Long?, totalCredits: Double?, showTotal: Boolean): String? {
        val parts = listOfNotNull(
            credits?.let { value -> DiffyBundle.message("workThread.plan.run.summary.credits", credits(credits = value)) },
            elapsedMillis?.let { millis -> duration(elapsedMillis = millis) },
            totalCredits?.takeIf { showTotal }?.let { value -> DiffyBundle.message("workThread.plan.run.summary.total", credits(credits = value)) }
        )
        if (parts.isEmpty()) {
            return null
        }
        return parts.joinToString(separator = " · ")
    }

    /** [elapsedMillis] as `2m 14s`, or `14s` under a minute. */
    fun duration(elapsedMillis: Long): String {
        val totalSeconds = elapsedMillis.coerceAtLeast(0).milliseconds.inWholeSeconds
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return if (minutes == 0L) "${seconds}s" else "${minutes}m ${seconds}s"
    }
}