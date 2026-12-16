package com.github.fnunezkanut.bbcloud.ui.main

import androidx.compose.ui.geometry.Rect
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class ReviewerSearchAnchorTest {
    @Nested
    inner class Anchor {
        @Test
        fun `reviewerSearchAnchor - should keep logical pixels at density one`() {
            // GIVEN
            val bounds = Rect(left = 12f, top = 140f, right = 120f, bottom = 160f)

            // WHEN
            val anchor = reviewerSearchAnchor(boundsInRoot = bounds, density = 1f)

            // THEN
            assertSoftly(anchor) {
                x shouldBe 12
                top shouldBe 140
                bottom shouldBe 160
            }
        }

        @Test
        fun `reviewerSearchAnchor - should convert root pixels at density two`() {
            // GIVEN
            val bounds = Rect(left = 24f, top = 280f, right = 240f, bottom = 321f)

            // WHEN
            val anchor = reviewerSearchAnchor(boundsInRoot = bounds, density = 2f)

            // THEN the bottom edge rounds up so the popup never overlaps the link
            assertSoftly(anchor) {
                x shouldBe 12
                top shouldBe 140
                bottom shouldBe 161
            }
        }

        @Test
        fun `reviewerSearchAnchor - should treat non-positive density as one`() {
            // GIVEN
            val bounds = Rect(left = 12f, top = 140f, right = 120f, bottom = 160f)

            // WHEN
            val anchor = reviewerSearchAnchor(boundsInRoot = bounds, density = 0f)

            // THEN
            anchor shouldBe ReviewerSearchAnchor(x = 12, top = 140, bottom = 160)
        }
    }

    @Nested
    inner class ScreenY {
        @Test
        fun `reviewerSearchPopupScreenY - should open below the link when it fits`() {
            // WHEN
            val y = reviewerSearchPopupScreenY(
                anchorTopOnScreen = 100,
                anchorBottomOnScreen = 120,
                popupHeight = 300,
                screenTop = 0,
                screenBottom = 1000,
                gap = 2
            )

            // THEN
            y shouldBe 122
        }

        @Test
        fun `reviewerSearchPopupScreenY - should open above the link when below does not fit`() {
            // WHEN
            val y = reviewerSearchPopupScreenY(
                anchorTopOnScreen = 800,
                anchorBottomOnScreen = 820,
                popupHeight = 300,
                screenTop = 0,
                screenBottom = 1000,
                gap = 2
            )

            // THEN
            y shouldBe 498
        }

        @Test
        fun `reviewerSearchPopupScreenY - should fall back below when neither side fits`() {
            // WHEN
            val y = reviewerSearchPopupScreenY(
                anchorTopOnScreen = 150,
                anchorBottomOnScreen = 170,
                popupHeight = 300,
                screenTop = 0,
                screenBottom = 400,
                gap = 2
            )

            // THEN
            y shouldBe 172
        }

        @Test
        fun `reviewerSearchPopupScreenY - should open below when the popup exactly fits`() {
            // WHEN
            val y = reviewerSearchPopupScreenY(
                anchorTopOnScreen = 500,
                anchorBottomOnScreen = 698,
                popupHeight = 300,
                screenTop = 0,
                screenBottom = 1000,
                gap = 2
            )

            // THEN
            y shouldBe 700
        }
    }
}