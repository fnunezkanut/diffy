package com.github.fnunezkanut.bbcloud.ui.workthread

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import kotlinx.datetime.TimeZone
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.time.Instant

@Tag("unit")
class WorkThreadStageTimesFormatTest {
    @Test
    fun `timeOfDay - should give the hour and minute in the time zone`() {
        // GIVEN
        val instant = Instant.parse("2026-01-07T05:09:35Z")

        // WHEN / THEN
        assertSoftly {
            WorkThreadStageTimesFormat.timeOfDay(instant = instant, timeZone = TimeZone.UTC) shouldBe "05:09"
            WorkThreadStageTimesFormat.timeOfDay(instant = instant, timeZone = TimeZone.of("Europe/Madrid")) shouldBe "06:09"
        }
    }

    @Test
    fun `dateTime - should give the local date, hour and minute`() {
        // GIVEN
        val instant = Instant.parse("2026-12-28T10:11:35Z")

        // WHEN / THEN
        assertSoftly {
            WorkThreadStageTimesFormat.dateTime(instant = instant, timeZone = TimeZone.UTC) shouldBe "2026-12-28 10:11"
            WorkThreadStageTimesFormat.dateTime(instant = Instant.parse("2026-12-31T23:30:00Z"), timeZone = TimeZone.of("Europe/Madrid")) shouldBe
                "2027-01-01 00:30"
        }
    }
}