package com.github.fnunezkanut.bbcloud.kiro

/** Checks whether the `kiro-cli` at a path is logged in to Kiro. Blocking: callers run it on `Dispatchers.IO`. */
fun interface KiroCliLoginProbe {
    fun probe(path: String): KiroCliLoginStatus
}