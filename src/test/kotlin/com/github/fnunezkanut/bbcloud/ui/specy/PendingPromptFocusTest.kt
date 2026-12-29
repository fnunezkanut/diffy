package com.github.fnunezkanut.bbcloud.ui.specy

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class PendingPromptFocusTest {
    private var now = 1_000L
    private val pending = PendingPromptFocus(maxAgeMillis = 5_000L, clock = { now })

    @Test
    fun `consume - should deliver a request once`() {
        // GIVEN
        pending.request()

        // WHEN
        val first = pending.consume()
        val second = pending.consume()

        // THEN
        assertSoftly {
            first shouldBe true
            second shouldBe false
        }
    }

    @Test
    fun `consume - should drop a stale request`() {
        // GIVEN
        pending.request()
        now += 5_001L

        // WHEN
        val result = pending.consume()

        // THEN
        result shouldBe false
    }

    @Test
    fun `consume - should conflate repeated requests`() {
        // GIVEN
        pending.request()
        pending.request()

        // WHEN
        val first = pending.consume()
        val second = pending.consume()

        // THEN
        assertSoftly {
            first shouldBe true
            second shouldBe false
        }
    }

    @Test
    fun `clear - should forget the request`() {
        // GIVEN
        pending.request()

        // WHEN
        pending.clear()

        // THEN
        pending.consume() shouldBe false
    }
}