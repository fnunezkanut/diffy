package com.github.fnunezkanut.bbcloud.ui.gitview

/** The repositories of the project in default order, and the one the Visual Git tab shows. */
data class GitViewRepositories(val all: List<GitViewRepository>, val selected: GitViewRepository?) {
    val hasRepositories: Boolean
        get() = all.isNotEmpty()
}