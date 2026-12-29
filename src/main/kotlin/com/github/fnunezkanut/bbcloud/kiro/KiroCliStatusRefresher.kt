package com.github.fnunezkanut.bbcloud.kiro

/** Autodetects the `kiro-cli` path when none is stored, then checks it. Blocking: run it on `Dispatchers.IO`. */
internal class KiroCliStatusRefresher(private val settings: KiroCliSettings, private val probe: KiroCliProbe) {
    fun refresh(): KiroCliStatus {
        settings.autodetectIfUnset()
        val path = settings.resolvedPath() ?: return KiroCliStatus.NotSet
        return probe.probe(path = path)
    }
}