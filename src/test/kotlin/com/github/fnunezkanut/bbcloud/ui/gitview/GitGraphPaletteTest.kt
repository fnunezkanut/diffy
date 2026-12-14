package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.ui.graphics.Color
import com.github.fnunezkanut.bbcloud.git.view.GraphLayoutState
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class GitGraphPaletteTest {
    private fun hue(color: Color): Float {
        val max = maxOf(color.red, color.green, color.blue)
        val min = minOf(color.red, color.green, color.blue)
        val delta = max - min
        if (delta == 0f) {
            return 0f
        }
        val sector = when (max) {
            color.red -> ((color.green - color.blue) / delta).mod(6f)
            color.green -> (color.blue - color.red) / delta + 2f
            else -> (color.red - color.green) / delta + 4f
        }
        return sector * 60f
    }

    @Test
    fun `palette - should have the layout palette size and no green or purple for either theme`() {
        // GIVEN
        val palettes = listOf(GitGraphPalette.lightColors, GitGraphPalette.darkColors)

        // THEN
        assertSoftly {
            palettes.forEach { palette ->
                palette.size shouldBe GraphLayoutState.DEFAULT_PALETTE_SIZE
                palette.forEach { color ->
                    (hue(color = color) in 90f..165f) shouldBe false
                    (hue(color = color) in 260f..300f) shouldBe false
                }
                palette.contains(GitGraphPalette.trunkLight) shouldBe false
                palette.contains(GitGraphPalette.trunkDark) shouldBe false
                palette.contains(GitGraphPalette.selectedLight) shouldBe false
                palette.contains(GitGraphPalette.selectedDark) shouldBe false
            }
        }
    }

    @Test
    fun `trunk colors - should be the plugin icon green`() {
        // THEN
        assertSoftly {
            GitGraphPalette.trunkLight shouldBe Color(0xFF59A869)
            GitGraphPalette.trunkDark shouldBe Color(0xFF59A869)
        }
    }

    @Test
    fun `selected colors - should be the plugin icon purple`() {
        // THEN
        assertSoftly {
            GitGraphPalette.selectedLight shouldBe Color(0xFF8E44AD)
            GitGraphPalette.selectedDark shouldBe Color(0xFF8E44AD)
        }
    }

    @Test
    fun `laneColor - should return the reserved colors for the reserved indexes and palette colors otherwise`() {
        // GIVEN
        val palette = GitGraphPalette.lightColors
        val trunk = GitGraphPalette.trunkLight
        val selected = GitGraphPalette.selectedLight

        // WHEN
        val trunkColor = GitGraphPalette.laneColor(
            colorIndex = GraphLayoutState.TRUNK_COLOR_INDEX,
            palette = palette,
            trunk = trunk,
            selected = selected
        )
        val selectedColor = GitGraphPalette.laneColor(
            colorIndex = GraphLayoutState.SELECTED_COLOR_INDEX,
            palette = palette,
            trunk = trunk,
            selected = selected
        )
        val wrapped = GitGraphPalette.laneColor(
            colorIndex = palette.size,
            palette = palette,
            trunk = trunk,
            selected = selected
        )

        // THEN
        assertSoftly {
            trunkColor shouldBe trunk
            selectedColor shouldBe selected
            wrapped shouldBe palette.first()
            wrapped shouldNotBe trunk
            wrapped shouldNotBe selected
            (0 until palette.size).none { index ->
                val color = GitGraphPalette.laneColor(colorIndex = index, palette = palette, trunk = trunk, selected = selected)
                color == trunk || color == selected
            } shouldBe true
        }
    }
}