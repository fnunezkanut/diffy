package com.github.fnunezkanut.bbcloud.kiro

import java.nio.file.Path

/** Reads the session options of the `kiro-cli` at a path. Blocking: callers run it on `Dispatchers.IO`. */
fun interface KiroCliSessionOptionsReader {
    /** Returns [KiroCliSessionOptionsState.Loaded], [KiroCliSessionOptionsState.NeedsUpdate] or [KiroCliSessionOptionsState.Unavailable]. */
    fun read(path: String, cwd: Path): KiroCliSessionOptionsState
}