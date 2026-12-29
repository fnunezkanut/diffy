package com.github.fnunezkanut.bbcloud.ui.workthread

import androidx.compose.ui.geometry.Rect
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.awt.Point

@Tag("unit")
class SkillSuggestionPopupTest {
    private val prompt = Rect(left = 20f, top = 400f, right = 620f, bottom = 500f)

    @Test
    fun `skillPopupLocation - should place the popup above the prompt, converting the density`() {
        // GIVEN
        val density = 2f

        // WHEN
        val above = skillPopupLocation(promptBoundsInRoot = prompt, popupHeight = 100, density = density)
        val below = skillPopupLocation(promptBoundsInRoot = prompt, popupHeight = 100, density = density, above = false)

        // THEN
        assertSoftly {
            above shouldBe Point(10, 200 - 100 - SKILL_POPUP_GAP)
            below shouldBe Point(10, 250 + SKILL_POPUP_GAP)
        }
    }

    @Test
    fun `skillPopupLocation - should treat a density of zero or less as one`() {
        // WHEN
        val location = skillPopupLocation(promptBoundsInRoot = prompt, popupHeight = 50, density = 0f, gap = 0)

        // THEN
        location shouldBe Point(20, 350)
    }

    @Test
    fun `skillPopupHeight - should cap the rows at the visible maximum`() {
        // WHEN
        val heights = listOf(0, 3, 20).map { rows -> skillPopupHeight(rowCount = rows) }

        // THEN
        heights shouldBe listOf(
            SKILL_POPUP_HEADER_HEIGHT * 2 + SKILL_POPUP_ROW_HEIGHT,
            SKILL_POPUP_HEADER_HEIGHT * 2 + 3 * SKILL_POPUP_ROW_HEIGHT,
            SKILL_POPUP_HEADER_HEIGHT * 2 + SKILL_POPUP_MAX_VISIBLE_ROWS * SKILL_POPUP_ROW_HEIGHT
        )
    }
}