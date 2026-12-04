package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.DiffyBundle
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * Formats commit dates the way SourceTree does: `Today at 18:56`, `Yesterday at 15:10`, and `27 Nov 2026 at 10:09`
 * for older dates. [today] and [yesterday] receive the time text and return the localized phrase, so the formatter
 * stays testable without the bundle.
 */
class GitViewDateFormatter(
    private val today: (String) -> String = { time -> DiffyBundle.message("gitView.date.today", time) },
    private val yesterday: (String) -> String = { time -> DiffyBundle.message("gitView.date.yesterday", time) },
    private val older: (String, String) -> String = { date, time -> DiffyBundle.message("gitView.date.older", date, time) }
) {
    fun format(instant: Instant, now: Instant, timeZone: TimeZone): String {
        val local = instant.toLocalDateTime(timeZone)
        val todayDate = now.toLocalDateTime(timeZone).date
        val time = timeText(local = local)
        return when (local.date) {
            todayDate -> today(time)
            todayDate.minus(value = 1, unit = DateTimeUnit.DAY) -> yesterday(time)
            else -> older("${local.day} ${MONTHS[local.month.number - 1]} ${local.year}", time)
        }
    }

    private fun timeText(local: LocalDateTime): String {
        return "${local.hour.toString().padStart(length = 2, padChar = '0')}:${local.minute.toString().padStart(length = 2, padChar = '0')}"
    }

    companion object {
        private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
    }
}