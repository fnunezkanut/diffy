package com.github.fnunezkanut.bbcloud.ui.workthread

import com.github.fnunezkanut.bbcloud.kiro.acp.KiroToolKind
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import org.jetbrains.jewel.ui.icons.AllIconsKeys
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class KiroToolIconsTest {
    @Test
    fun `isMcpTitle - should accept server and tool titles`() {
        // GIVEN
        val titles = listOf("@intellij-ide/execute_tool", "@context7/query-docs", "  @idea/read_file  ")

        // WHEN
        val results = titles.map { title -> KiroToolIcons.isMcpTitle(title = title) }

        // THEN
        assertSoftly {
            results.forEachIndexed { index, result ->
                withClue(titles[index]) { result shouldBe true }
            }
        }
    }

    @Test
    fun `isMcpTitle - should reject built-in and malformed titles`() {
        // GIVEN
        val titles = listOf(
            "Read File",
            "Run Command",
            "Mode",
            "",
            "@intellij-ide",
            "@/tool",
            "@server/",
            "intellij-ide/execute_tool",
            "@server/tool name"
        )

        // WHEN
        val results = titles.map { title -> KiroToolIcons.isMcpTitle(title = title) }

        // THEN
        assertSoftly {
            results.forEachIndexed { index, result ->
                withClue(titles[index]) { result shouldBe false }
            }
        }
    }

    @Test
    fun `icon - should use the tool icon for an MCP call`() {
        // GIVEN
        val title = "@intellij-ide/execute_tool"

        // WHEN
        val icon = KiroToolIcons.icon(kind = KiroToolKind.Other, title = title)

        // THEN
        icon shouldBe AllIconsKeys.General.ExternalTools
    }

    @Test
    fun `icon - should keep the lightning for other calls that are not MCP`() {
        // GIVEN
        val title = "Mode"

        // WHEN
        val other = KiroToolIcons.icon(kind = KiroToolKind.Other, title = title)
        val switchMode = KiroToolIcons.icon(kind = KiroToolKind.SwitchMode, title = title)

        // THEN
        assertSoftly {
            other shouldBe AllIconsKeys.Actions.Lightning
            switchMode shouldBe AllIconsKeys.Actions.Lightning
        }
    }

    @Test
    fun `icon - should keep the kind icon when the kind is known`() {
        // GIVEN
        val readTitle = "@idea/read_file"
        val executeTitle = "Run Command"

        // WHEN
        val read = KiroToolIcons.icon(kind = KiroToolKind.Read, title = readTitle)
        val execute = KiroToolIcons.icon(kind = KiroToolKind.Execute, title = executeTitle)

        // THEN
        assertSoftly {
            read shouldBe AllIconsKeys.Actions.Show
            execute shouldBe AllIconsKeys.Debugger.Console
        }
    }
}