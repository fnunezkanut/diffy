package com.github.fnunezkanut.bbcloud.ui.workthread

import kotlinx.datetime.TimeZone
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** Formats the start time of a kiro-cli turn for the transcript's turn headers, and plan dates for Specy's plan list. */
internal object WorkThreadStageTimesFormat {
    /** The local time of day of [instant] in [timeZone], as `20:11`. */
    fun timeOfDay(instant: Instant, timeZone: TimeZone): String {
        val local = instant.toLocalDateTime(timeZone)
        return "${two(value = local.hour)}:${two(value = local.minute)}"
    }

    /** The local date and time of [instant] in [timeZone], as `2026-12-28 10:11`. */
    fun dateTime(instant: Instant, timeZone: TimeZone): String {
        val local = instant.toLocalDateTime(timeZone)
        val year = local.year.toString().padStart(length = 4, padChar = '0')
        return "$year-${two(value = local.month.number)}-${two(value = local.day)} ${timeOfDay(instant = instant, timeZone = timeZone)}"
    }

    private fun two(value: Int): String {
        return value.toString().padStart(length = 2, padChar = '0')
    }
}