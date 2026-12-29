package com.github.fnunezkanut.bbcloud.ui.workthread

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class RunSummaryFormatTest {
    @Test
    fun `credits - should keep at most two decimals without trailing zeros`() {
        // GIVEN
        val values = listOf(1.2, 0.04085739, 2.0, 12.345)

        // WHEN
        val formatted = values.map { value -> RunSummaryFormat.credits(credits = value) }

        // THEN
        formatted shouldBe listOf("1.2", "0.04", "2", "12.35")
    }

    @Test
    fun `duration - should show minutes and seconds, or seconds under a minute`() {
        // GIVEN
        // WHEN
        val short = RunSummaryFormat.duration(elapsedMillis = 4_849)
        val long = RunSummaryFormat.duration(elapsedMillis = 134_000)

        // THEN
        assertSoftly {
            short shouldBe "4s"
            long shouldBe "2m 14s"
        }
    }

    @Test
    fun `summary - should add the total only when asked and be null without values`() {
        // GIVEN
        // WHEN
        val single = RunSummaryFormat.summary(credits = 0.42, elapsedMillis = 190_000, totalCredits = 0.42, showTotal = false)
        val withTotal = RunSummaryFormat.summary(credits = 0.42, elapsedMillis = 190_000, totalCredits = 1.8, showTotal = true)
        val empty = RunSummaryFormat.summary(credits = null, elapsedMillis = null, totalCredits = null, showTotal = true)

        // THEN
        assertSoftly {
            single shouldBe "0.42 credits · 3m 10s"
            withTotal shouldBe "0.42 credits · 3m 10s · total 1.8 credits"
            empty shouldBe null
        }
    }
}