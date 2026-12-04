package com.github.fnunezkanut.bbcloud.ui.gitview

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class GitViewCommitBadgeTest {
    @Test
    fun `commitBadgeText - should return null when there are no uncommitted files`() {
        // GIVEN
        val uncommittedCount = 0

        // WHEN
        val text = commitBadgeText(uncommittedCount = uncommittedCount)

        // THEN
        text shouldBe null
    }

    @Test
    fun `commitBadgeText - should return null for a negative count`() {
        // GIVEN
        val uncommittedCount = -1

        // WHEN
        val text = commitBadgeText(uncommittedCount = uncommittedCount)

        // THEN
        text shouldBe null
    }

    @Test
    fun `commitBadgeText - should show the exact count`() {
        // WHEN / THEN
        assertSoftly {
            commitBadgeText(uncommittedCount = 1) shouldBe "1"
            commitBadgeText(uncommittedCount = 8) shouldBe "8"
            commitBadgeText(uncommittedCount = 99) shouldBe "99"
        }
    }

    @Test
    fun `commitBadgeText - should not cap large counts`() {
        // WHEN / THEN
        assertSoftly {
            commitBadgeText(uncommittedCount = 100) shouldBe "100"
            commitBadgeText(uncommittedCount = 1234) shouldBe "1234"
        }
    }
}