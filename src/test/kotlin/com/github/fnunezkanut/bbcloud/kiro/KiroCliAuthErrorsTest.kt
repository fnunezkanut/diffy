package com.github.fnunezkanut.bbcloud.kiro

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class KiroCliAuthErrorsTest {
    private val verifiedMessage = "Authentication required. Not logged in. Set the KIRO_API_KEY environment variable or run " +
        "`kiro-cli login` first. Then reconnect to start the Kiro agent."

    @Test
    fun `isKiroAuthRequired - should recognize the kiro-cli 3_13_0 error`() {
        // WHEN / THEN
        assertSoftly {
            isKiroAuthRequired(code = -32000, message = verifiedMessage) shouldBe true
            isKiroAuthRequired(code = -32001, message = verifiedMessage) shouldBe true
            isKiroAuthRequired(code = -32000, message = "Not logged in") shouldBe true
        }
    }

    @Test
    fun `isKiroAuthRequired - should ignore other errors`() {
        // WHEN / THEN
        assertSoftly {
            isKiroAuthRequired(code = -32000, message = "Session not found") shouldBe false
            isKiroAuthRequired(code = -32000, message = null) shouldBe false
            isKiroAuthRequired(code = -32603, message = "Not logged in") shouldBe false
        }
    }
}