package com.github.fnunezkanut.bbcloud.workthread

import com.intellij.openapi.util.io.FileUtil
import java.nio.file.Path

/** The files one Implement turn changed, and the [baselines] (git trees) needed to show their "before" side. */
data class BuildChanges(val baselines: List<BuildBaseline>, val files: List<BuildChangedFile>) {
    /** The baseline of the repository at [repositoryRoot]; null when that repository was not snapshotted. */
    fun baselineFor(repositoryRoot: Path): BuildBaseline? {
        return baselines.firstOrNull { baseline ->
            FileUtil.pathsEqual(baseline.repositoryRoot.toString(), repositoryRoot.toString())
        }
    }
}