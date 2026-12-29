package com.github.fnunezkanut.bbcloud.workthread

/**
 * How a plan file maps to a record: [recordName] names the record and its kiro-cli sessions, and [planFileName] is null
 * when the file is the Specy name `<recordName>.plan.md`, else the file name (see [SpecyPlanName.identityOf]).
 */
data class SpecyPlanFileIdentity(val recordName: String, val planFileName: String?)