package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.ui.components.DiffyPluginIcons
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.doubles.shouldBeGreaterThanOrEqual
import io.kotest.matchers.doubles.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.w3c.dom.Element
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.text.Charsets

@Tag("unit")
class GitViewIconResourcesTest {
    @Test
    fun `visual git svg assets - should exist and parse as XML`() {
        // THEN
        assertSoftly {
            ICON_RESOURCES.forEach { resource ->
                svgRoot(path = resource.path).tagName shouldBe "svg"
            }
        }
    }

    @Test
    fun `visual git svg assets - should keep their logical dimensions on their own grid`() {
        // THEN
        assertSoftly {
            ICON_RESOURCES.forEach { resource ->
                val root = svgRoot(path = resource.path)
                root.getAttribute("width") shouldBe resource.pixelSize.toString()
                root.getAttribute("height") shouldBe resource.pixelSize.toString()
                root.getAttribute("viewBox") shouldBe "0 0 ${resource.gridSize} ${resource.gridSize}"
                resource.gridSize shouldBe resource.pixelSize
            }
        }
    }

    @Test
    fun `visual git svg assets - should draw a branch graph without a transform`() {
        // THEN
        assertSoftly {
            ICON_RESOURCES.forEach { resource ->
                val root = svgRoot(path = resource.path)
                root.allElements().forEach { element ->
                    element.hasAttribute("transform") shouldBe false
                }
                root.childElementsByTag(tagName = "g") shouldBe emptyList()
                val children = root.childElements()
                children.map { element -> element.tagName } shouldBe listOf("path", "circle", "path", "circle", "circle")
                root.childElementsByTag(tagName = "path").forEach { path ->
                    path.getAttribute("stroke-width") shouldBe "2"
                }
                root.childElementsByTag(tagName = "circle").forEach { circle ->
                    circle.getAttribute("stroke-width") shouldBe "1"
                }
                children.forEach { child ->
                    child.hasAttribute("fill") shouldBe false
                }
            }
        }
    }

    @Test
    fun `visual git svg assets - should place rings and lines on the expected geometry`() {
        // THEN
        assertSoftly {
            ICON_RESOURCES.forEach { resource ->
                val expected = EXPECTED_GEOMETRY.getValue(resource.gridSize)
                val root = svgRoot(path = resource.path)
                val circles = root.childElementsByTag(tagName = "circle")
                circles.map { circle -> circle.getAttribute("cx") } shouldBe expected.circles.map { circle -> circle.cx }
                circles.map { circle -> circle.getAttribute("cy") } shouldBe expected.circles.map { circle -> circle.cy }
                circles.map { circle -> circle.getAttribute("r") } shouldBe expected.circles.map { circle -> circle.r }
                root.childElementsByTag(tagName = "path").map { path -> path.getAttribute("d") } shouldBe expected.paths
            }
        }
    }

    @Test
    fun `visual git svg assets - should use the plugin icon ring radius`() {
        // THEN
        assertSoftly {
            ICON_RESOURCES.forEach { resource ->
                val circles = svgRoot(path = resource.path).childElementsByTag(tagName = "circle")
                val expectedOuter = if (resource.gridSize == 16) 2.0 else 2.5
                circles.forEach { circle ->
                    val radius = circle.getAttribute("r").toDouble()
                    val strokeWidth = circle.getAttribute("stroke-width").toDouble()
                    radius + strokeWidth / 2 shouldBe expectedOuter
                    if (resource.gridSize == 16) {
                        radius - strokeWidth / 2 shouldBe 1.0
                    }
                }
            }
        }
    }

    @Test
    fun `visual git svg assets - should color the trunk green and the branch purple`() {
        // THEN
        assertSoftly {
            ICON_RESOURCES.forEach { resource ->
                val root = svgRoot(path = resource.path)
                val paths = root.childElementsByTag(tagName = "path")
                val circles = root.childElementsByTag(tagName = "circle")
                paths[0].getAttribute("stroke") shouldBe "#8E44AD"
                circles[0].getAttribute("stroke") shouldBe "#8E44AD"
                paths[1].getAttribute("stroke") shouldBe "#59A869"
                circles[1].getAttribute("stroke") shouldBe "#59A869"
                circles[2].getAttribute("stroke") shouldBe "#59A869"
                root.childElements().map { element -> element.getAttribute("stroke") }.toSet() shouldBe
                    setOf("#59A869", "#8E44AD")
            }
        }
    }

    @Test
    fun `visual git svg assets - should end the branch curve at the edge of the lower trunk ring`() {
        // THEN
        assertSoftly {
            ICON_RESOURCES.forEach { resource ->
                val (endX, endY) = EXPECTED_GEOMETRY.getValue(resource.gridSize).curveEnd
                val bottomRing = svgRoot(path = resource.path).childElementsByTag(tagName = "circle")[2]
                val outerRadius = bottomRing.getAttribute("r").toDouble() +
                    bottomRing.getAttribute("stroke-width").toDouble() / 2
                endX shouldBe bottomRing.getAttribute("cx").toDouble() + outerRadius
                endY shouldBe bottomRing.getAttribute("cy").toDouble()
            }
        }
    }

    @Test
    fun `visual git svg assets - should not contain the merge arrow`() {
        // THEN
        assertSoftly {
            ICON_RESOURCES.forEach { resource ->
                svgMarkup(path = resource.path) shouldNotContain OLD_ARROW_PATH_FRAGMENT
            }
        }
    }

    @Test
    fun `visual git svg assets - should use the same drawable content in every variant of a grid`() {
        // THEN
        assertSoftly {
            ICON_RESOURCES.groupBy { resource -> resource.gridSize }.values.forEach { group ->
                val expected = drawableSignature(path = group.first().path)
                group.forEach { resource ->
                    drawableSignature(path = resource.path) shouldBe expected
                }
            }
        }
    }

    @Test
    fun `visual git svg assets - should keep rings inside the 1px safe area`() {
        // THEN
        assertSoftly {
            ICON_RESOURCES.forEach { resource ->
                svgRoot(path = resource.path).childElementsByTag(tagName = "circle").forEach { circle ->
                    val outerRadius = circle.getAttribute("r").toDouble() +
                        circle.getAttribute("stroke-width").toDouble() / 2
                    val cx = circle.getAttribute("cx").toDouble()
                    val cy = circle.getAttribute("cy").toDouble()
                    cx - outerRadius shouldBeGreaterThanOrEqual 1.0
                    cx + outerRadius shouldBeLessThanOrEqual resource.gridSize - 1.0
                    cy - outerRadius shouldBeGreaterThanOrEqual 1.0
                    cy + outerRadius shouldBeLessThanOrEqual resource.gridSize - 1.0
                }
            }
        }
    }

    @Test
    fun `visual git svg assets - should not retain the blue bucket`() {
        // THEN
        assertSoftly {
            ICON_RESOURCES.forEach { resource ->
                val markup = svgMarkup(path = resource.path)
                markup shouldNotContain "#3574F0"
                markup shouldNotContain "#548AF7"
                markup shouldNotContain OLD_BUCKET_PATH_FRAGMENT
            }
        }
    }

    @Test
    fun `visual git svg assets - should use identical drawable content in light and dark variants`() {
        // THEN
        assertSoftly {
            LIGHT_DARK_PAIRS.forEach { (lightPath, darkPath) ->
                drawableSignature(path = lightPath) shouldBe drawableSignature(path = darkPath)
            }
        }
    }

    @Test
    fun `visual git file type - should use the shared swing icon`() {
        // WHEN
        val fileTypeIcon = DiffyGitViewFileType.icon

        // THEN
        fileTypeIcon shouldBe DiffyPluginIcons.gitViewIcon
    }

    private fun svgMarkup(path: String): String {
        val stream = checkNotNull(DiffyPluginIcons::class.java.getResourceAsStream(path)) {
            "Missing resource $path"
        }
        return stream.use { input -> input.reader(Charsets.UTF_8).readText() }
    }

    private fun svgRoot(path: String): Element {
        val stream = checkNotNull(DiffyPluginIcons::class.java.getResourceAsStream(path)) {
            "Missing resource $path"
        }
        return stream.use { input ->
            DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(input).documentElement
        }
    }

    private fun drawableSignature(path: String): List<ElementSignature> {
        return svgRoot(path = path).childElements().map { element -> element.signature() }
    }

    private fun Element.signature(): ElementSignature {
        val attributes = (0 until attributes.length).associate { index ->
            val attribute = attributes.item(index)
            attribute.nodeName to attribute.nodeValue
        }
        return ElementSignature(
            tagName = tagName,
            attributes = attributes,
            children = childElements().map { element -> element.signature() }
        )
    }

    private fun Element.childElements(): List<Element> {
        return (0 until childNodes.length).mapNotNull { index -> childNodes.item(index) as? Element }
    }

    private fun Element.childElementsByTag(tagName: String): List<Element> {
        return childElements().filter { element -> element.tagName == tagName }
    }

    private fun Element.allElements(): List<Element> {
        return listOf(this) + childElements().flatMap { child -> child.allElements() }
    }

    private data class IconResource(val path: String, val pixelSize: Int, val gridSize: Int)

    private data class CircleGeometry(val cx: String, val cy: String, val r: String)

    private data class GridGeometry(val circles: List<CircleGeometry>, val paths: List<String>, val curveEnd: Pair<Double, Double>)

    private data class ElementSignature(val tagName: String, val attributes: Map<String, String>, val children: List<ElementSignature>)

    companion object {
        private const val OLD_BUCKET_PATH_FRAGMENT = "M2.3 3.6h11.4"
        private const val OLD_ARROW_PATH_FRAGMENT = "M6 4 9 1v2"

        private val EXPECTED_GEOMETRY = mapOf(
            16 to GridGeometry(
                circles = listOf(
                    CircleGeometry(cx = "12", cy = "3", r = "1.5"),
                    CircleGeometry(cx = "4", cy = "3", r = "1.5"),
                    CircleGeometry(cx = "4", cy = "13", r = "1.5")
                ),
                paths = listOf("M12 4v3a6 6 0 0 1-6 6", "M4 4v8"),
                curveEnd = 6.0 to 13.0
            ),
            20 to GridGeometry(
                circles = listOf(
                    CircleGeometry(cx = "15", cy = "4", r = "2"),
                    CircleGeometry(cx = "5", cy = "4", r = "2"),
                    CircleGeometry(cx = "5", cy = "16", r = "2")
                ),
                paths = listOf("M15 5.5v3a7.5 7.5 0 0 1-7.5 7.5", "M5 5.5v9"),
                curveEnd = 7.5 to 16.0
            )
        )

        private val ICON_RESOURCES = listOf(
            IconResource(path = "/icons/gitView.svg", pixelSize = 16, gridSize = 16),
            IconResource(path = "/icons/gitView_dark.svg", pixelSize = 16, gridSize = 16),
            IconResource(path = "/icons/expui/toolbar/gitView.svg", pixelSize = 16, gridSize = 16),
            IconResource(path = "/icons/expui/toolbar/gitView_dark.svg", pixelSize = 16, gridSize = 16),
            IconResource(path = "/icons/expui/toolbar/gitView@20x20.svg", pixelSize = 20, gridSize = 20),
            IconResource(path = "/icons/expui/toolbar/gitView@20x20_dark.svg", pixelSize = 20, gridSize = 20)
        )

        private val LIGHT_DARK_PAIRS = listOf(
            "/icons/gitView.svg" to "/icons/gitView_dark.svg",
            "/icons/expui/toolbar/gitView.svg" to "/icons/expui/toolbar/gitView_dark.svg",
            "/icons/expui/toolbar/gitView@20x20.svg" to "/icons/expui/toolbar/gitView@20x20_dark.svg"
        )
    }
}