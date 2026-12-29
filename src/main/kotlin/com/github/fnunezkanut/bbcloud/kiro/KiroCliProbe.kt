package com.github.fnunezkanut.bbcloud.kiro

/** Checks a `kiro-cli` path. Blocking: callers run it on `Dispatchers.IO`. */
fun interface KiroCliProbe {
    fun probe(path: String): KiroCliStatus
}