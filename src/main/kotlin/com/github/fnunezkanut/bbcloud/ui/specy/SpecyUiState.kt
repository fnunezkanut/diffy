package com.github.fnunezkanut.bbcloud.ui.specy

/**
 * The state of the Specy panel of one project window. Specy is offered ([isAvailable]) in every kind of project with a
 * root ([hasProject]) once a working `kiro-cli` at 3.13.0 or newer is set up ([isKiroConfigured]). Nothing else is
 * needed: no Bitbucket sign-in. A missing Kiro login does not hide Specy; the plan page shows a login banner instead.
 */
internal data class SpecyUiState(val mode: SpecyMode = SpecyMode.Loading, val isKiroConfigured: Boolean = false, val hasProject: Boolean = false) {
    val isAvailable: Boolean
        get() = isSpecyAvailable(isKiroConfigured = isKiroConfigured, hasProject = hasProject)
}

/** Whether the Specy stripe button and the Pull Requests tab's Specy button are shown. */
internal fun isSpecyAvailable(isKiroConfigured: Boolean, hasProject: Boolean): Boolean {
    return isKiroConfigured && hasProject
}