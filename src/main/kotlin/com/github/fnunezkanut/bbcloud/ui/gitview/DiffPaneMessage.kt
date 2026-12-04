package com.github.fnunezkanut.bbcloud.ui.gitview

/** Why the diff pane shows a message instead of a diff. */
enum class DiffPaneMessage {
    BINARY,
    TOO_LARGE,
    SUBMODULE
}

/** Files larger than this on either side are not diffed. */
const val MAX_DIFF_BYTES: Long = 5L * 1024 * 1024

/** The number of leading bytes git scans for a NUL byte to decide that a file is binary. */
const val BINARY_SNIFF_BYTES = 8000

/**
 * Decides whether the diff pane shows a message instead of a diff. [headBytes] is the `HEAD` side (null when the file
 * is new). [workTreeSample] is the start of the working tree file (null when it is deleted) and [workTreeSize] its full
 * size. A file is binary when its IntelliJ file type is binary, or when the first [BINARY_SNIFF_BYTES] bytes of either
 * side contain a NUL byte (the rule git uses).
 */
fun diffPaneMessageFor(
    isBinaryFileType: Boolean,
    isSubmodule: Boolean,
    headBytes: ByteArray?,
    workTreeSample: ByteArray?,
    workTreeSize: Long
): DiffPaneMessage? {
    return when {
        isSubmodule -> DiffPaneMessage.SUBMODULE
        isBinaryFileType || containsNul(bytes = headBytes) || containsNul(bytes = workTreeSample) -> DiffPaneMessage.BINARY
        (headBytes?.size ?: 0) > MAX_DIFF_BYTES || workTreeSize > MAX_DIFF_BYTES -> DiffPaneMessage.TOO_LARGE
        else -> null
    }
}

private fun containsNul(bytes: ByteArray?): Boolean {
    if (bytes == null) {
        return false
    }
    val end = minOf(bytes.size, BINARY_SNIFF_BYTES)
    for (index in 0 until end) {
        if (bytes[index] == 0.toByte()) {
            return true
        }
    }
    return false
}