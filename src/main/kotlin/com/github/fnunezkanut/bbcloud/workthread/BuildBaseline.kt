package com.github.fnunezkanut.bbcloud.workthread

import java.nio.file.Path

/**
 * The git trees of one repository around a Specy build: [treeHash] is the working tree the build started from and
 * [afterTreeHash] the working tree when the build ended (set by [BuildChangesRecorder.compare]; the revert uses it to
 * find files edited after the build).
 */
data class BuildBaseline(val repositoryRoot: Path, val treeHash: String, val afterTreeHash: String? = null)