package com.github.fnunezkanut.bbcloud.ui.components

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.text.Charsets

@Tag("unit")
class AiSparkleIconResourcesTest {
    @Test
    fun `ai sparkle svg assets - should declare 16x16, 20x20 and 32x32 logical sizes`() {
        // THEN
        assertSoftly {
            svgLogicalSize("/icons/aiSparkle.svg") shouldBe 16
            svgLogicalSize("/icons/aiSparkle_dark.svg") shouldBe 16
            svgLogicalSize("/icons/aiSparkle@20x20.svg") shouldBe 20
            svgLogicalSize("/icons/aiSparkle@20x20_dark.svg") shouldBe 20
            svgLogicalSize("/icons/aiSparkle@32x32.svg") shouldBe 32
            svgLogicalSize("/icons/aiSparkle@32x32_dark.svg") shouldBe 32
        }
    }

    @Test
    fun `ai sparkle svg assets - should match the canvas in the view box`() {
        // GIVEN
        val resources = listOf(
            "/icons/aiSparkle.svg" to 16,
            "/icons/aiSparkle_dark.svg" to 16,
            "/icons/aiSparkle@20x20.svg" to 20,
            "/icons/aiSparkle@20x20_dark.svg" to 20,
            "/icons/aiSparkle@32x32.svg" to 32,
            "/icons/aiSparkle@32x32_dark.svg" to 32
        )

        // THEN
        assertSoftly {
            resources.forEach { (resourcePath, size) ->
                svgMarkup(resourcePath) shouldContain "viewBox=\"0 0 $size $size\""
            }
        }
    }

    @Test
    fun `ai sparkle svg assets - should use plugin green for the star and plugin purple for the dot`() {
        // GIVEN
        val lightMarkups = listOf(
            svgMarkup("/icons/aiSparkle.svg"),
            svgMarkup("/icons/aiSparkle@20x20.svg"),
            svgMarkup("/icons/aiSparkle@32x32.svg")
        )
        val darkMarkups = listOf(
            svgMarkup("/icons/aiSparkle_dark.svg"),
            svgMarkup("/icons/aiSparkle@20x20_dark.svg"),
            svgMarkup("/icons/aiSparkle@32x32_dark.svg")
        )

        // THEN
        assertSoftly {
            lightMarkups.forEach { markup ->
                markup shouldContain "fill=\"#59A869\""
                markup shouldContain "fill=\"#8E44AD\""
            }
            darkMarkups.forEach { markup ->
                markup shouldContain "fill=\"#5FB870\""
                markup shouldContain "fill=\"#B57EDC\""
            }
            (lightMarkups + darkMarkups).forEach { markup ->
                countOccurrences(markup = markup, token = "<circle") shouldBe 1
                markup shouldNotContain "linearGradient"
            }
        }
    }

    @Test
    fun `ai sparkle icon key - should load the 16x16 resource`() {
        // THEN
        DiffyPluginIcons::class.java.getResource("/icons/aiSparkle.svg") shouldNotBe null
    }

    @Test
    fun `replaced ai glyphs - should no longer be packaged`() {
        // THEN
        assertSoftly {
            DiffyPluginIcons::class.java.getResource("/icons/sendToAir.svg") shouldBe null
            DiffyPluginIcons::class.java.getResource("/icons/sendToAir_dark.svg") shouldBe null
            DiffyPluginIcons::class.java.getResource("/icons/reviewWithAi.svg") shouldBe null
            DiffyPluginIcons::class.java.getResource("/icons/reviewWithAi_dark.svg") shouldBe null
        }
    }

    private fun svgMarkup(resourcePath: String): String {
        val stream = checkNotNull(DiffyPluginIcons::class.java.getResourceAsStream(resourcePath)) {
            "Missing resource $resourcePath"
        }
        return stream.reader(Charsets.UTF_8).readText()
    }

    private fun svgLogicalSize(resourcePath: String): Int {
        val match = WIDTH_ATTRIBUTE.find(svgMarkup(resourcePath)) ?: error("No width attribute in $resourcePath")
        return match.groupValues[1].toInt()
    }

    private fun countOccurrences(markup: String, token: String): Int {
        return markup.split(token).size - 1
    }

    companion object {
        private val WIDTH_ATTRIBUTE = Regex("""width="(\d+)""")
    }
}