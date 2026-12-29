package com.github.fnunezkanut.bbcloud.kiro

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class KiroCliVersionParserTest {
    @Test
    fun `parse - should read the version of the first non-blank line`() {
        // WHEN
        val plain = KiroCliVersionParser.parse(output = "kiro-cli 3.13.0\n")
        val leadingBlank = KiroCliVersionParser.parse(output = "\n\n  kiro-cli 1.2.3 (build 7)\n")
        val garbage = KiroCliVersionParser.parse(output = "command not found\nkiro-cli 1.0.0")
        val empty = KiroCliVersionParser.parse(output = "")

        // THEN
        assertSoftly {
            plain shouldBe "3.13.0"
            leadingBlank shouldBe "1.2.3"
            garbage shouldBe null
            empty shouldBe null
        }
    }
}