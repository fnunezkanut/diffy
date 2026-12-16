package com.github.fnunezkanut.bbcloud.ui.components

import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.comparables.shouldBeGreaterThan
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Guards that every production tooltip goes through [DiffyTooltip] and its [DiffyTooltipArea], so no tooltip can be
 * placed on top of the mouse pointer or the hovered control. Direct Jewel tooltip APIs, direct popup renderer use,
 * and Jewel buttons with built-in tooltips bypass the wrapper.
 */
@Tag("unit")
class TooltipUsageGuardTest {
    private val jewelTooltipImport = "org.jetbrains.jewel.ui.component.Tooltip"

    private val popupRendererImport = "org.jetbrains.jewel.ui.component.LocalPopupRenderer"

    private val placementImports = setOf(
        "androidx.compose.foundation.TooltipArea",
        "org.jetbrains.jewel.ui.component.FixedCursorPoint",
        "androidx.compose.foundation.TooltipPlacement"
    )

    private val builtInTooltipButtonImports = setOf(
        "org.jetbrains.jewel.ui.component.IconActionButton",
        "org.jetbrains.jewel.ui.component.ActionButton",
        "org.jetbrains.jewel.ui.component.SelectableIconActionButton",
        "org.jetbrains.jewel.ui.component.ToggleableIconActionButton"
    )

    @Test
    fun `src main - no file imports the Jewel Tooltip`() {
        // GIVEN the production sources
        val sources = productionSources()

        // WHEN their imports are checked
        val offenders = sources.filter { file ->
            importedNames(text = file.readText()).contains(jewelTooltipImport)
        }

        // THEN the tooltip wrapper is the only implementation
        offenders.shouldBeEmpty()
    }

    @Test
    fun `src main - only DiffyTooltipArea uses LocalPopupRenderer`() {
        // GIVEN the production sources
        val sources = productionSources()

        // WHEN their imports are checked
        val offenders = sources.filter { file ->
            file.name != "DiffyTooltipArea.kt" &&
                importedNames(text = file.readText()).contains(popupRendererImport)
        }

        // THEN tooltip popup rendering stays in one place
        offenders.shouldBeEmpty()
    }

    @Test
    fun `src main - no direct tooltip placement or TooltipArea`() {
        // GIVEN the production sources
        val sources = productionSources()

        // WHEN direct placement APIs and custom placements are found
        val offenders = sources.filter { file ->
            val text = file.readText()
            val imports = importedNames(text = text)
            val directPlacement = file.name != "PointerSafeTooltipPlacement.kt" &&
                imports.any { imported -> imported in placementImports }
            val customPlacement = text.contains("tooltipPlacement =")
            directPlacement || customPlacement
        }

        // THEN only the placement implementation and the wrapper use them
        offenders.shouldBeEmpty()
    }

    @Test
    fun `src main - DiffyTooltip is used`() {
        // GIVEN the production sources
        val sources = productionSources()

        // WHEN wrapper calls are counted
        val calls = sources.sumOf { file ->
            file.readText().split("DiffyTooltip(").size - 1
        }

        // THEN the scan sees the wrapper uses
        calls shouldBeGreaterThan 0
    }

    @Test
    fun `src main - no Jewel buttons with built-in tooltips`() {
        // GIVEN the production sources
        val sources = productionSources()

        // WHEN Jewel buttons that take a tooltip parameter are found
        val offenders = sources.flatMap { file ->
            val imports = importedNames(text = file.readText())
            builtInTooltipButtonImports
                .filter { imported -> imported in imports }
                .map { imported -> "${file.path}: $imported" }
        }

        // THEN a plain button wrapped in DiffyTooltip is used instead
        withClue("Wrap a plain Jewel button in DiffyTooltip instead of a button with a built-in tooltip") {
            offenders.shouldBeEmpty()
        }
    }

    private fun productionSources(): List<File> {
        val sources = File("src/main/kotlin").walkTopDown()
            .filter { file -> file.extension == "kt" }
            .toList()
        check(sources.isNotEmpty()) { "No production sources found from ${File(".").absolutePath}" }
        return sources
    }

    private fun importedNames(text: String): Set<String> {
        return text.lineSequence()
            .filter { line -> line.startsWith("import ") }
            .map { line -> line.removePrefix("import ") }
            .toSet()
    }
}