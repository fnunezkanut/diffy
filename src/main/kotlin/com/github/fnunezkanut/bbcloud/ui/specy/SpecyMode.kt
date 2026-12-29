package com.github.fnunezkanut.bbcloud.ui.specy

/** What the Specy panel shows. */
internal sealed interface SpecyMode {
    /** Specy has not been shown yet, or kiro-cli is not set up. */
    data object Loading : SpecyMode

    /** A window without a project root: there is nothing to plan on. */
    data object NoProject : SpecyMode

    /** The project's plan page, from [session]. */
    data class WorkThread(val session: SpecyWorkThreadSession) : SpecyMode
}