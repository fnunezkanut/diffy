package com.github.fnunezkanut.bbcloud.ui.components

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.text.Charsets

@Tag("unit")
class MemoryReflectionIconResourcesTest {
    @Test
    fun `memory reflection svg assets - should declare a 16x16 canvas`() {
        // GIVEN
        val resources = listOf(
            "/icons/memoryReflectionOn.svg",
            "/icons/memoryReflectionOn_dark.svg",
            "/icons/memoryReflectionOff.svg",
            "/icons/memoryReflectionOff_dark.svg"
        )

        // THEN
        assertSoftly {
            resources.forEach { resourcePath ->
                val markup = svgMarkup(resourcePath)
                markup shouldContain "width=\"16\""
                markup shouldContain "viewBox=\"0 0 16 16\""
            }
        }
    }

    @Test
    fun `memory reflection on icons - should use plugin purple`() {
        // THEN
        assertSoftly {
            svgMarkup("/icons/memoryReflectionOn.svg") shouldContain "#8E44AD"
            svgMarkup("/icons/memoryReflectionOn_dark.svg") shouldContain "#B57EDC"
        }
    }

    @Test
    fun `memory reflection off icons - should use gray with a masked slash and no purple`() {
        // GIVEN
        val light = svgMarkup("/icons/memoryReflectionOff.svg")
        val dark = svgMarkup("/icons/memoryReflectionOff_dark.svg")

        // THEN
        assertSoftly {
            light shouldContain "#6C707E"
            dark shouldContain "#CED0D6"
            listOf(light, dark).forEach { markup ->
                markup shouldContain "<mask"
                markup shouldNotContain "#8E44AD"
                markup shouldNotContain "#B57EDC"
            }
        }
    }

    @Test
    fun `memory reflection icon keys - should load the resources`() {
        // THEN
        assertSoftly {
            DiffyPluginIcons::class.java.getResource("/icons/memoryReflectionOn.svg") shouldNotBe null
            DiffyPluginIcons::class.java.getResource("/icons/memoryReflectionOff.svg") shouldNotBe null
        }
    }

    private fun svgMarkup(resourcePath: String): String {
        val stream = checkNotNull(DiffyPluginIcons::class.java.getResourceAsStream(resourcePath)) {
            "Missing resource $resourcePath"
        }
        return stream.reader(Charsets.UTF_8).readText()
    }
}