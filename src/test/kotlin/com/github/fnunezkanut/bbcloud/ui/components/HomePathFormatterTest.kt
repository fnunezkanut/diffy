package com.github.fnunezkanut.bbcloud.ui.components

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class HomePathFormatterTest {
    @Test
    fun `paths - should shorten only whole segments under home`() {
        // WHEN / THEN
        assertSoftly {
            shortenHomePath("/Users/me/app", "/Users/me") shouldBe "~/app"
            shortenHomePath("/Users/me", "/Users/me") shouldBe "~"
            shortenHomePath("/opt/app", "/Users/me") shouldBe "/opt/app"
            shortenHomePath("/Users/me-other/app", "/Users/me") shouldBe "/Users/me-other/app"
            shortenHomePath("/Users/me/app", "/Users/me/") shouldBe "~/app"
        }
    }
}