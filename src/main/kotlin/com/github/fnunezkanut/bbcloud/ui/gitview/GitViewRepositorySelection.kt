package com.github.fnunezkanut.bbcloud.ui.gitview

import java.nio.file.Path

/** The rule that decides which repository Visual Git shows after the repository list changes. */
object GitViewRepositorySelection {
    /**
     * Returns the repository at [rememberedRoot] when it is still in [ordered], otherwise the first entry (the default
     * repository), or null when [ordered] is empty.
     */
    fun resolve(ordered: List<GitViewRepository>, rememberedRoot: Path?): GitViewRepository? {
        val remembered = ordered.firstOrNull { repository -> repository.root == rememberedRoot }
        return remembered ?: ordered.firstOrNull()
    }
}