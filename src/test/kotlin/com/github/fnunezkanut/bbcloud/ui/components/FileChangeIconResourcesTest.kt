package com.github.fnunezkanut.bbcloud.ui.components

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.w3c.dom.Element
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.text.Charsets

@Tag("unit")
class FileChangeIconResourcesTest {
    private val colors = mapOf(
        "fileAdded" to ("#1A7F37" to "#3FB950"),
        "fileModified" to ("#0969DA" to "#4493F8"),
        "fileDeleted" to ("#BC4C00" to "#F0883E"),
        "fileRenamed" to ("#8250DF" to "#A371F7"),
        "fileConflicted" to ("#CF222E" to "#F85149")
    )

    @Test
    fun `file change svg assets - should be well formed 16x16 files`() {
        // GIVEN
        val paths = colors.keys.flatMap { name -> listOf("/icons/expui/gitview/$name.svg", "/icons/expui/gitview/${name}_dark.svg") }

        // WHEN / THEN
        assertSoftly {
            paths.forEach { path ->
                val root = parse(path)
                root.getAttribute("width") shouldBe "16"
                root.getAttribute("height") shouldBe "16"
            }
        }
    }

    @Test
    fun `file change svg assets - should use the light color in the light file and the dark color in the dark file`() {
        // WHEN / THEN
        assertSoftly {
            colors.forEach { (name, pair) ->
                readText("/icons/expui/gitview/$name.svg").uppercase() shouldContain pair.first
                readText("/icons/expui/gitview/${name}_dark.svg").uppercase() shouldContain pair.second
            }
        }
    }

    private fun readText(resourcePath: String): String {
        val stream = checkNotNull(javaClass.getResourceAsStream(resourcePath)) { "Missing resource $resourcePath" }
        return stream.use { input -> input.readBytes().toString(Charsets.UTF_8) }
    }

    private fun parse(resourcePath: String): Element {
        val stream = checkNotNull(javaClass.getResourceAsStream(resourcePath)) { "Missing resource $resourcePath" }
        return stream.use { input -> DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(input).documentElement }
    }
}