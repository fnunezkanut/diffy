package com.github.fnunezkanut.bbcloud.ui.components

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.text.Charsets

@Tag("unit")
class GitViewSquashIconResourcesTest {
    @Test
    fun `git view squash svg assets - should declare 16x16 or 20x20 logical sizes only`() {
        // WHEN / THEN
        assertSoftly {
            svgLogicalSize("/icons/gitViewSquash.svg") shouldBe 16
            svgLogicalSize("/icons/gitViewSquash_dark.svg") shouldBe 16
            svgLogicalSize("/icons/expui/toolbar/gitViewSquash.svg") shouldBe 16
            svgLogicalSize("/icons/expui/toolbar/gitViewSquash_dark.svg") shouldBe 16
            svgLogicalSize("/icons/expui/toolbar/gitViewSquash@20x20.svg") shouldBe 20
            svgLogicalSize("/icons/expui/toolbar/gitViewSquash@20x20_dark.svg") shouldBe 20
        }
    }

    private fun svgLogicalSize(resourcePath: String): Int {
        val stream = checkNotNull(javaClass.getResourceAsStream(resourcePath)) { "Missing resource $resourcePath" }
        val markup = stream.use { input -> input.readBytes().toString(Charsets.UTF_8) }
        val match = WIDTH_ATTRIBUTE.find(markup) ?: error("No width attribute in $resourcePath")
        return match.groupValues[1].toInt()
    }

    companion object {
        private val WIDTH_ATTRIBUTE = Regex("""width="(\d+)""")
    }
}