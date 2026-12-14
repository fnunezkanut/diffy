package com.github.fnunezkanut.bbcloud.git.view

import com.intellij.openapi.diagnostic.logger

/** Parses `git for-each-ref --format=`[FORMAT] output into [GitRefEntry]s. */
object GitRefsOutputParser {
    private val LOG = logger<GitRefsOutputParser>()

    /** Ref name, object, peeled object (annotated tags), upstream, upstream tracking, HEAD marker, and structured upstream. */
    const val FORMAT = "%(refname)%1f%(objectname)%1f%(*objectname)%1f%(upstream:short)%1f" +
        "%(upstream:track)%1f%(HEAD)%1f%(upstream:remotename)%1f%(upstream:remoteref)%1e"

    private const val FIELD_COUNT = 8
    private const val HEADS_PREFIX = "refs/heads/"
    private const val REMOTES_PREFIX = "refs/remotes/"
    private const val TAGS_PREFIX = "refs/tags/"
    private val AHEAD = Regex("ahead (\\d+)")
    private val BEHIND = Regex("behind (\\d+)")

    fun parse(output: String, remoteNames: List<String>): List<GitRefEntry> {
        val remotesLongestFirst = remoteNames.sortedByDescending { name -> name.length }
        val refs = ArrayList<GitRefEntry>()
        for (rawRecord in output.split(GitViewRecordSeparators.RECORD)) {
            val record = rawRecord.trim('\n', '\r')
            if (record.isBlank()) {
                continue
            }
            val fields = record.split(GitViewRecordSeparators.FIELD)
            if (fields.size != FIELD_COUNT) {
                LOG.debug("Skipping a for-each-ref record with ${fields.size} fields")
                continue
            }
            val entry = toEntry(fields = fields, remotesLongestFirst = remotesLongestFirst)
            if (entry != null) {
                refs += entry
            }
        }
        return refs
    }

    private fun toEntry(fields: List<String>, remotesLongestFirst: List<String>): GitRefEntry? {
        val fullName = fields[0].trim()
        val target = fields[2].trim().ifEmpty { fields[1].trim() }
        val track = fields[4].trim()
        val upstream = fields[3].trim().ifEmpty { null }
        val ahead = AHEAD.find(track)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val behind = BEHIND.find(track)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        return when {
            fullName.startsWith(HEADS_PREFIX) -> {
                GitRefEntry(
                    kind = GitRefKind.LOCAL,
                    fullName = fullName,
                    shortName = fullName.removePrefix(HEADS_PREFIX),
                    remote = null,
                    targetHash = target,
                    isHead = fields[5].trim() == "*",
                    upstream = upstream,
                    ahead = ahead,
                    behind = behind,
                    upstreamGone = track == "[gone]",
                    upstreamRemote = fields[6].trim().ifEmpty { null },
                    upstreamBranch = fields[7].trim().removePrefix("refs/heads/").ifEmpty { null }
                )
            }
            fullName.startsWith(REMOTES_PREFIX) -> {
                val shortName = fullName.removePrefix(REMOTES_PREFIX)
                val split = GitLogOutputParser.splitRemoteRef(shortName = shortName, remotesLongestFirst = remotesLongestFirst)
                GitRefEntry(
                    kind = GitRefKind.REMOTE,
                    fullName = fullName,
                    shortName = shortName,
                    remote = split?.first,
                    targetHash = target,
                    isHead = false,
                    upstream = null,
                    ahead = 0,
                    behind = 0,
                    upstreamGone = false
                )
            }
            fullName.startsWith(TAGS_PREFIX) -> {
                GitRefEntry(
                    kind = GitRefKind.TAG,
                    fullName = fullName,
                    shortName = fullName.removePrefix(TAGS_PREFIX),
                    remote = null,
                    targetHash = target,
                    isHead = false,
                    upstream = null,
                    ahead = 0,
                    behind = 0,
                    upstreamGone = false
                )
            }
            else -> {
                null
            }
        }
    }
}