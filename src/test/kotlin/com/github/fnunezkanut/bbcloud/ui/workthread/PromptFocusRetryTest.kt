package com.github.fnunezkanut.bbcloud.ui.workthread

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class PromptFocusRetryTest {
    @Test
    fun `nextFocusAttemptDelayMillis - should return growing delays then null`() {
        // GIVEN
        val attempts = 0..4

        // WHEN
        val delays = attempts.map { attempt -> nextFocusAttemptDelayMillis(attempt = attempt) }

        // THEN
        delays shouldBe listOf(0L, 50L, 150L, 400L, null)
    }
}