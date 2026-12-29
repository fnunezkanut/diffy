package com.github.fnunezkanut.bbcloud.workthread

/** The build stripe of an open plan file: nothing, a running build, or the end of the last complete build. */
sealed interface SpecyPlanBuildBanner {
    data object None : SpecyPlanBuildBanner

    data object InProgress : SpecyPlanBuildBanner

    data class Built(val endedAt: String) : SpecyPlanBuildBanner
}