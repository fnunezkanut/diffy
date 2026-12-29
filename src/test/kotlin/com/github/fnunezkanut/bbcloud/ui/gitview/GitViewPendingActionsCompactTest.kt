package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.ui.unit.dp
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class GitViewPendingActionsCompactTest {
    @Test
    fun `pendingActionsCompact - width below threshold is compact`() {
        // GIVEN
        val width = PENDING_ACTIONS_COMPACT_BELOW - 1.dp

        // WHEN
        val result = pendingActionsCompact(availableWidth = width)

        // THEN
        result shouldBe true
    }

    @Test
    fun `pendingActionsCompact - width at threshold is not compact`() {
        // GIVEN
        val width = PENDING_ACTIONS_COMPACT_BELOW

        // WHEN
        val result = pendingActionsCompact(availableWidth = width)

        // THEN
        result shouldBe false
    }
}