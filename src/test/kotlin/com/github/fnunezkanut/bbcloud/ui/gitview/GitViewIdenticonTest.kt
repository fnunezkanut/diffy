package com.github.fnunezkanut.bbcloud.ui.gitview

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class GitViewIdenticonTest {
    @Test
    fun `identiconSpec - should be the same for the same email ignoring case and whitespace`() {
        // WHEN
        val first = identiconSpec(email = "Dev@Example.com")
        val second = identiconSpec(email = "  dev@example.com ")

        // THEN
        first shouldBe second
    }

    @Test
    fun `identiconSpec - should differ for different emails`() {
        // WHEN
        val specs = listOf("a@example.com", "b@example.com", "c@example.com").map { email -> identiconSpec(email = email) }

        // THEN
        specs.toSet() shouldHaveSize 3
    }

    @Test
    fun `identiconSpec - should be a symmetric five by five grid with a hue in range`() {
        // WHEN
        val spec = identiconSpec(email = "dev@example.com")

        // THEN
        assertSoftly {
            spec.cells shouldHaveSize 5
            spec.cells.forEach { row ->
                row shouldHaveSize 5
                row shouldBe row.reversed()
            }
            (spec.hue in 0f..360f) shouldBe true
        }
    }

    @Test
    fun `identiconSpec - should return a valid spec for a blank email`() {
        // WHEN
        val spec = identiconSpec(email = "")

        // THEN
        assertSoftly {
            spec.cells shouldHaveSize 5
            spec shouldNotBe identiconSpec(email = "dev@example.com")
        }
    }
}