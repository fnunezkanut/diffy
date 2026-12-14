package com.github.fnunezkanut.bbcloud.ui.components

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.withClue
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class PointerSafeTooltipPlacementTest {
    private val metrics = PointerSafeTooltipMetrics(
        clearanceBelowPx = 24,
        gapAbovePx = 4,
        horizontalOffsetPx = 4,
        pointerWidthPx = 16,
        windowMarginPx = 4
    )

    @Nested
    inner class Below {
        @Test
        fun `position - should stay below and to the right of the pointer when there is room`() {
            // GIVEN
            val pointer = IntOffset(x = 100, y = 100)
            val windowSize = IntSize(width = 1200, height = 800)
            val popupSize = IntSize(width = 200, height = 32)

            // WHEN
            val result = position(
                pointer = pointer,
                windowSize = windowSize,
                popupSize = popupSize
            )

            // THEN
            assertSoftly {
                result shouldBe IntOffset(x = 104, y = 124)
                tooltipRect(
                    position = result,
                    popupSize = popupSize
                ).overlaps(pointerGlyph(pointer = pointer)) shouldBe false
            }
        }
    }

    @Nested
    inner class Above {
        @Test
        fun `position - should move above the pointer near the bottom edge`() {
            // GIVEN
            val pointer = IntOffset(x = 1150, y = 180)
            val windowSize = IntSize(width = 1200, height = 200)
            val popupSize = IntSize(width = 560, height = 32)

            // WHEN
            val result = position(
                pointer = pointer,
                windowSize = windowSize,
                popupSize = popupSize
            )

            // THEN
            assertSoftly {
                result.x shouldBe 636
                result.y shouldBe 144
                result.x + popupSize.width shouldBe windowSize.width - metrics.windowMarginPx
                tooltipRect(
                    position = result,
                    popupSize = popupSize
                ).overlaps(pointerGlyph(pointer = pointer)) shouldBe false
            }
        }

        @Test
        fun `position - should shift left below the pointer near the right edge`() {
            // GIVEN
            val pointer = IntOffset(x = 1180, y = 100)
            val windowSize = IntSize(width = 1200, height = 800)
            val popupSize = IntSize(width = 300, height = 32)

            // WHEN
            val result = position(
                pointer = pointer,
                windowSize = windowSize,
                popupSize = popupSize
            )

            // THEN
            assertSoftly {
                result.x shouldBe windowSize.width - metrics.windowMarginPx - popupSize.width
                result.y shouldBe pointer.y + metrics.clearanceBelowPx
                tooltipRect(
                    position = result,
                    popupSize = popupSize
                ).overlaps(pointerGlyph(pointer = pointer)) shouldBe false
            }
        }
    }

    @Nested
    inner class SideFallback {
        @Test
        fun `position - should use the right side in a short window`() {
            // GIVEN
            val pointer = IntOffset(x = 100, y = 20)
            val windowSize = IntSize(width = 800, height = 40)
            val popupSize = IntSize(width = 200, height = 32)

            // WHEN
            val result = position(
                pointer = pointer,
                windowSize = windowSize,
                popupSize = popupSize
            )

            // THEN
            assertSoftly {
                result.x shouldBe pointer.x + metrics.pointerWidthPx + metrics.horizontalOffsetPx
                result.y shouldBe metrics.windowMarginPx
                tooltipRect(
                    position = result,
                    popupSize = popupSize
                ).overlaps(pointerGlyph(pointer = pointer)) shouldBe false
            }
        }

        @Test
        fun `position - should use the left side when the right side does not fit`() {
            // GIVEN
            val pointer = IntOffset(x = 700, y = 20)
            val windowSize = IntSize(width = 800, height = 40)
            val popupSize = IntSize(width = 200, height = 32)

            // WHEN
            val result = position(
                pointer = pointer,
                windowSize = windowSize,
                popupSize = popupSize
            )

            // THEN
            assertSoftly {
                result.x shouldBe pointer.x - metrics.horizontalOffsetPx - popupSize.width
                result.y shouldBe metrics.windowMarginPx
                tooltipRect(
                    position = result,
                    popupSize = popupSize
                ).overlaps(pointerGlyph(pointer = pointer)) shouldBe false
            }
        }
    }

    @Nested
    inner class LastResort {
        @Test
        fun `position - should clamp a popup larger than the window`() {
            // GIVEN
            val pointer = IntOffset(x = 100, y = 50)
            val windowSize = IntSize(width = 200, height = 100)
            val popupSize = IntSize(width = 400, height = 200)

            // WHEN
            val result = position(
                pointer = pointer,
                windowSize = windowSize,
                popupSize = popupSize
            )

            // THEN
            assertSoftly {
                result.x shouldBe metrics.windowMarginPx
                result.y shouldBe metrics.windowMarginPx
            }
        }
    }

    @Test
    fun `position - should never overlap the pointer when any side can fit`() {
        // GIVEN
        val windowSize = IntSize(width = 600, height = 300)
        val popupSizes = listOf(
            IntSize(width = 120, height = 30),
            IntSize(width = 400, height = 60)
        )
        var checks = 0

        for (popupSize in popupSizes) {
            for (x in 0 until windowSize.width step 10) {
                for (y in 0 until windowSize.height step 10) {
                    val pointer = IntOffset(x = x, y = y)
                    val belowFits = pointer.y + metrics.clearanceBelowPx + popupSize.height <=
                        windowSize.height - metrics.windowMarginPx
                    val aboveFits = pointer.y - metrics.gapAbovePx - popupSize.height >= metrics.windowMarginPx
                    val rightFits = pointer.x + metrics.pointerWidthPx + metrics.horizontalOffsetPx +
                        popupSize.width <= windowSize.width - metrics.windowMarginPx
                    val leftFits = pointer.x - metrics.horizontalOffsetPx - popupSize.width >=
                        metrics.windowMarginPx

                    if (belowFits || aboveFits || rightFits || leftFits) {
                        // WHEN
                        val result = position(
                            pointer = pointer,
                            windowSize = windowSize,
                            popupSize = popupSize
                        )

                        // THEN
                        withClue("popup=$popupSize pointer=$pointer result=$result") {
                            tooltipRect(
                                position = result,
                                popupSize = popupSize
                            ).overlaps(pointerGlyph(pointer = pointer)) shouldBe false
                        }
                        checks++
                    }
                }
            }
        }

        checks shouldBeGreaterThan 0
    }

    @Test
    fun `provider - should add the anchor top left to the cursor position`() {
        // GIVEN
        val provider = PointerSafeTooltipPositionProvider(
            cursorPositionPx = androidx.compose.ui.geometry.Offset(x = 10f, y = 5f),
            metrics = metrics
        )
        val windowSize = IntSize(width = 1200, height = 800)
        val popupSize = IntSize(width = 200, height = 32)
        val expected = position(
            pointer = IntOffset(x = 60, y = 65),
            windowSize = windowSize,
            popupSize = popupSize
        )

        // WHEN
        val result = provider.calculatePosition(
            anchorBounds = IntRect(
                left = 50,
                top = 60,
                right = 60,
                bottom = 70
            ),
            windowSize = windowSize,
            layoutDirection = LayoutDirection.Ltr,
            popupContentSize = popupSize
        )

        // THEN
        result shouldBe expected
    }

    private fun position(pointer: IntOffset, windowSize: IntSize, popupSize: IntSize): IntOffset {
        return pointerSafeTooltipPosition(
            pointer = pointer,
            windowSize = windowSize,
            popupSize = popupSize,
            metrics = metrics
        )
    }

    private fun pointerGlyph(pointer: IntOffset): IntRect {
        return IntRect(
            left = pointer.x,
            top = pointer.y,
            right = pointer.x + 16,
            bottom = pointer.y + 24
        )
    }

    private fun tooltipRect(position: IntOffset, popupSize: IntSize): IntRect {
        return IntRect(
            left = position.x,
            top = position.y,
            right = position.x + popupSize.width,
            bottom = position.y + popupSize.height
        )
    }
}