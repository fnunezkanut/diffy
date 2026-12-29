package com.github.fnunezkanut.bbcloud.kiro

/** Reads the version that `kiro-cli --version` prints, for example `kiro-cli 3.13.0`. */
internal object KiroCliVersionParser {
    private val VERSION_LINE = Regex("^kiro-cli\\s+(\\S+)")

    /** Returns the version of the first non-blank line that starts with `kiro-cli`, or null. */
    fun parse(output: String): String? {
        val firstLine = output.lineSequence()
            .map { line -> line.trim() }
            .firstOrNull { line -> line.isNotEmpty() }
            ?: return null
        return VERSION_LINE.find(firstLine)?.groupValues?.get(1)
    }
}