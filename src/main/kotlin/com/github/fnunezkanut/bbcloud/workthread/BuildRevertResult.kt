package com.github.fnunezkanut.bbcloud.workthread

/**
 * The outcome of reverting a Specy build: [reverted] files were put back, [failures] maps the display path of each file
 * that was not to a short reason (never file contents).
 */
data class BuildRevertResult(val reverted: Int, val failures: Map<String, String>)