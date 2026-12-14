package com.github.fnunezkanut.bbcloud.ui.components

/**
 * Replaces a leading [userHome] in [path] with `~`. Only whole path segments match, so `/Users/me` does not shorten
 * `/Users/me-other/app`. Both arguments use forward slashes.
 */
fun shortenHomePath(path: String, userHome: String): String {
    val home = userHome.trimEnd('/')
    if (home.isEmpty()) {
        return path
    }
    if (path == home) {
        return "~"
    }
    if (path.startsWith("$home/")) {
        return "~" + path.removePrefix(home)
    }
    return path
}