package com.github.fnunezkanut.bbcloud.workthread

/** The build lines a plan's Metadata section holds, as [SpecyPlanBuildMetadata.stateOf] reads them. */
data class SpecyPlanBuildState(val lastStartedAt: String?, val lastEndedAt: String?, val isStartOpen: Boolean)