package com.github.fnunezkanut.bbcloud.ui.gitview

/** A platform-free view of the tool window state needed to decide which windows a sidebar swap hides and restores. */
data class ToolWindowSnapshot(val id: String, val anchor: String, val split: Boolean, val visible: Boolean, val docked: Boolean)

/**
 * Pure rules for the Visual Git sidebar swap. Only visible docked or sliding windows on the sidebar tool window's
 * anchor and split are remembered; restoring skips windows that disappeared or are already visible again.
 */
object GitViewSidebarSwap {
    fun idsToRemember(sidebarId: String, sidebarAnchor: String, sidebarSplit: Boolean, windows: List<ToolWindowSnapshot>): List<String> {
        return windows
            .filter { window ->
                window.id != sidebarId &&
                    window.visible &&
                    window.docked &&
                    window.anchor == sidebarAnchor &&
                    window.split == sidebarSplit
            }
            .map { window -> window.id }
    }

    fun idsToRestore(remembered: List<String>, windows: List<ToolWindowSnapshot>): List<String> {
        val byId = windows.associateBy { window -> window.id }
        return remembered.filter { id ->
            val window = byId[id]
            window != null && !window.visible
        }
    }

    fun encode(ids: List<String>): String {
        return ids.joinToString(separator = "\n")
    }

    fun decode(value: String?): List<String> {
        if (value.isNullOrEmpty()) {
            return emptyList()
        }
        return value.split("\n").filter { entry -> entry.isNotBlank() }
    }
}