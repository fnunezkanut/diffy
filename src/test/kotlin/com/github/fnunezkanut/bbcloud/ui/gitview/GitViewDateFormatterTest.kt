package com.github.fnunezkanut.bbcloud.ui.gitview

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class GitViewDateFormatterTest {
    private val formatter = GitViewDateFormatter(
        today = { time -> "Today at $time" },
        yesterday = { time -> "Yesterday at $time" },
        older = { date, time -> "$date at $time" }
    )
    private val zone = TimeZone.UTC

    private fun at(isoLocal: String): kotlin.time.Instant {
        return LocalDateTime.parse(isoLocal).toInstant(zone)
    }

    @Test
    fun `format - should use today, yesterday and the full date`() {
        // GIVEN
        val now = at("2026-12-03T18:56")

        // THEN
        assertSoftly {
            formatter.format(instant = at("2026-12-03T09:05"), now = now, timeZone = zone) shouldBe "Today at 09:05"
            formatter.format(instant = at("2026-12-02T15:10"), now = now, timeZone = zone) shouldBe "Yesterday at 15:10"
            formatter.format(instant = at("2026-11-27T10:09"), now = now, timeZone = zone) shouldBe "27 Nov 2026 at 10:09"
        }
    }

    @Test
    fun `format - should handle the midnight and year boundaries`() {
        // GIVEN
        val now = at("2027-01-01T00:01")

        // THEN
        assertSoftly {
            formatter.format(instant = at("2027-01-01T00:00"), now = now, timeZone = zone) shouldBe "Today at 00:00"
            formatter.format(instant = at("2026-12-31T23:59"), now = now, timeZone = zone) shouldBe "Yesterday at 23:59"
            formatter.format(instant = at("2026-12-30T23:59"), now = now, timeZone = zone) shouldBe "30 Dec 2026 at 23:59"
        }
    }
}