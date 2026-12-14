package com.github.fnunezkanut.bbcloud.git.view

/** Parses `git remote -v` output into the distinct URLs of each remote. */
object GitRemoteVerboseParser {
    private val SUFFIXES = listOf(" (fetch)", " (push)")

    fun parse(output: String): Map<String, List<String>> {
        val urlsByRemote = LinkedHashMap<String, MutableList<String>>()
        for (line in output.lineSequence()) {
            val tabIndex = line.indexOf('\t')
            if (tabIndex <= 0) {
                continue
            }
            val name = line.substring(0, tabIndex).trim()
            val url = stripSuffix(text = line.substring(tabIndex + 1))
            if (name.isEmpty() || url.isEmpty()) {
                continue
            }
            val urls = urlsByRemote.getOrPut(name) { mutableListOf() }
            if (url !in urls) {
                urls += url
            }
        }
        return urlsByRemote
    }

    /** The push URL of each remote, falling back to its fetch URL when it has no `(push)` line. */
    fun parsePushUrls(output: String): Map<String, String> {
        val fetchUrls = LinkedHashMap<String, String>()
        val pushUrls = LinkedHashMap<String, String>()
        for (line in output.lineSequence()) {
            val tabIndex = line.indexOf('\t')
            if (tabIndex <= 0) {
                continue
            }
            val name = line.substring(0, tabIndex).trim()
            val rawUrl = line.substring(tabIndex + 1).trimEnd()
            val isPush = rawUrl.endsWith(" (push)")
            val url = stripSuffix(text = rawUrl)
            if (name.isEmpty() || url.isEmpty()) {
                continue
            }
            if (isPush) {
                pushUrls.putIfAbsent(name, url)
            } else {
                fetchUrls.putIfAbsent(name, url)
            }
        }
        val names = LinkedHashSet<String>().apply {
            addAll(fetchUrls.keys)
            addAll(pushUrls.keys)
        }
        val result = LinkedHashMap<String, String>()
        for (name in names) {
            val url = pushUrls[name] ?: fetchUrls[name]
            if (url != null) {
                result[name] = url
            }
        }
        return result
    }

    private fun stripSuffix(text: String): String {
        val trimmed = text.trimEnd()
        val suffix = SUFFIXES.firstOrNull { candidate -> trimmed.endsWith(candidate) } ?: return trimmed.trim()
        return trimmed.removeSuffix(suffix).trim()
    }
}