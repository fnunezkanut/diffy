package com.github.fnunezkanut.bbcloud.ui.workthread

import com.github.fnunezkanut.bbcloud.kiro.acp.KiroToolKind
import org.jetbrains.jewel.ui.icon.IconKey
import org.jetbrains.jewel.ui.icons.AllIconsKeys

/** Chooses the icon of a kiro-cli tool call row in the Specy transcript. */
internal object KiroToolIcons {
    private val MCP_TITLE = Regex("^@[^/\\s]+/\\S+$")

    /**
     * True when [title] names an MCP tool call. kiro-cli titles MCP tool calls `@<server>/<tool>`, for example
     * `@intellij-ide/execute_tool`.
     */
    fun isMcpTitle(title: String): Boolean {
        return MCP_TITLE.matches(title.trim())
    }

    /** The tool icon for an MCP call of [KiroToolKind.Other]; otherwise the icon of [kind]. */
    fun icon(kind: KiroToolKind, title: String): IconKey {
        if (kind == KiroToolKind.Other && isMcpTitle(title = title)) {
            return AllIconsKeys.General.ExternalTools
        }
        return when (kind) {
            KiroToolKind.Read -> AllIconsKeys.Actions.Show
            KiroToolKind.Edit -> AllIconsKeys.Actions.Edit
            KiroToolKind.Delete -> AllIconsKeys.General.Delete
            KiroToolKind.Move -> AllIconsKeys.Actions.MoveTo2
            KiroToolKind.Search -> AllIconsKeys.Actions.Search
            KiroToolKind.Execute -> AllIconsKeys.Debugger.Console
            KiroToolKind.Fetch -> AllIconsKeys.General.Web
            KiroToolKind.Think -> AllIconsKeys.Actions.IntentionBulb
            KiroToolKind.SwitchMode,
            KiroToolKind.Other -> AllIconsKeys.Actions.Lightning
        }
    }
}