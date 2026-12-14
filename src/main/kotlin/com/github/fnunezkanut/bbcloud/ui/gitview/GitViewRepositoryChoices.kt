package com.github.fnunezkanut.bbcloud.ui.gitview

/**
 * What the repository dropdown of Visual Git shows: one label per git repository of the project, the selected index,
 * and the callback for a new choice. The dropdown is hidden unless the project has more than one repository.
 */
data class GitViewRepositoryChoices(val labels: List<String>, val selectedIndex: Int, val onSelected: (Int) -> Unit) {
    /** True when the project has more than one repository, so the repository selector row is shown. */
    val showSelector: Boolean
        get() {
            return labels.size > 1
        }

    companion object {
        val EMPTY = GitViewRepositoryChoices(labels = emptyList(), selectedIndex = 0, onSelected = {})
    }
}