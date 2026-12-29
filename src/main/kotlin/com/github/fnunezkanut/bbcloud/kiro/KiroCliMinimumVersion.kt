package com.github.fnunezkanut.bbcloud.kiro

/** The oldest kiro-cli release Diffy supports, and the check Settings uses to warn about older ones. */
internal object KiroCliMinimumVersion {
    const val VERSION = "3.13.0"

    private val MINIMUM = numericParts(version = VERSION)

    /**
     * Whether [version] (as printed by `kiro-cli --version`, for example `3.12.4`) is older than [VERSION]. Each dotted
     * part is compared by its leading digits, so `3.13.0-beta` counts as 3.13.0. A version without a leading number is
     * not reported as older, since Diffy cannot tell.
     */
    fun isOlder(version: String): Boolean {
        val parts = numericParts(version = version)
        if (parts.isEmpty()) {
            return false
        }
        val length = maxOf(parts.size, MINIMUM.size)
        for (index in 0 until length) {
            val part = parts.getOrElse(index) { 0 }
            val minimum = MINIMUM.getOrElse(index) { 0 }
            if (part != minimum) {
                return part < minimum
            }
        }
        return false
    }

    /** Whether [status] is a found kiro-cli at [VERSION] or newer, the condition for offering Specy. */
    fun isSupported(status: KiroCliStatus): Boolean {
        return status is KiroCliStatus.Found && !isOlder(version = status.version)
    }

    private fun numericParts(version: String): List<Int> {
        return version.trim()
            .removePrefix("v")
            .split('.')
            .map { part -> part.takeWhile { char -> char.isDigit() } }
            .takeWhile { digits -> digits.isNotEmpty() }
            .map { digits -> digits.toIntOrNull() ?: Int.MAX_VALUE }
    }
}