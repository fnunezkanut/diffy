package com.github.fnunezkanut.bbcloud.git.view

import com.intellij.openapi.diagnostic.logger
import kotlin.time.Instant

/**
 * Parses `git log --decorate=full --format=`[FORMAT] output into [GitLogCommit]s. A record with the wrong number of
 * fields is skipped, so one odd commit never hides the rest of the history.
 */
object GitLogOutputParser {
    private val LOG = logger<GitLogOutputParser>()

    /** Hash, parents, author name, author email, author time (epoch seconds), decorations, subject. */
    const val FORMAT = "%H%x1f%P%x1f%an%x1f%ae%x1f%at%x1f%D%x1f%s%x1e"

    private const val FIELD_COUNT = 7
    private const val HEAD_POINTER = "HEAD -> "
    private const val TAG_PREFIX = "tag: "
    private const val HEADS_PREFIX = "refs/heads/"
    private const val REMOTES_PREFIX = "refs/remotes/"
    private const val TAGS_PREFIX = "refs/tags/"
    private const val STASH_REF = "refs/stash"

    /**
     * [remoteNames] are the configured remotes. A remote name may contain `/`, so a remote ref is matched against the
     * longest known remote name first, and against its first path segment when no name matches.
     */
    fun parse(output: String, remoteNames: List<String>): List<GitLogCommit> {
        val remotesLongestFirst = remoteNames.sortedByDescending { name -> name.length }
        val commits = ArrayList<GitLogCommit>()
        for (rawRecord in output.split(GitViewRecordSeparators.RECORD)) {
            val record = rawRecord.trimStart('\n', '\r')
            if (record.isBlank()) {
                continue
            }
            val fields = record.split(GitViewRecordSeparators.FIELD)
            if (fields.size != FIELD_COUNT) {
                LOG.debug("Skipping a git log record with ${fields.size} fields")
                continue
            }
            val epochSeconds = fields[4].trim().toLongOrNull()
            if (fields[0].isBlank() || epochSeconds == null) {
                LOG.debug("Skipping a git log record without a hash or time")
                continue
            }
            commits += GitLogCommit(
                hash = fields[0].trim(),
                parents = fields[1].split(' ').filter { parent -> parent.isNotBlank() },
                authorName = fields[2],
                authorEmail = fields[3],
                authorTime = Instant.fromEpochSeconds(epochSeconds),
                subject = fields[6].trimEnd('\n', '\r'),
                decorations = parseDecorations(raw = fields[5], remotesLongestFirst = remotesLongestFirst)
            )
        }
        return commits
    }

    internal fun parseDecorations(raw: String, remotesLongestFirst: List<String>): List<GitRefDecoration> {
        if (raw.isBlank()) {
            return emptyList()
        }
        return raw.split(", ").mapNotNull { part ->
            parseDecoration(part = part.trim(), remotesLongestFirst = remotesLongestFirst)
        }
    }

    private fun parseDecoration(part: String, remotesLongestFirst: List<String>): GitRefDecoration? {
        return when {
            part == "HEAD" -> {
                GitRefDecoration.Head
            }
            part.startsWith(HEAD_POINTER) -> {
                val target = part.removePrefix(HEAD_POINTER)
                if (target.startsWith(HEADS_PREFIX)) {
                    GitRefDecoration.LocalBranch(name = target.removePrefix(HEADS_PREFIX), isHead = true)
                } else {
                    GitRefDecoration.Head
                }
            }
            part.startsWith(TAG_PREFIX) -> {
                GitRefDecoration.Tag(name = part.removePrefix(TAG_PREFIX).removePrefix(TAGS_PREFIX))
            }
            part.startsWith(TAGS_PREFIX) -> {
                GitRefDecoration.Tag(name = part.removePrefix(TAGS_PREFIX))
            }
            part.startsWith(HEADS_PREFIX) -> {
                GitRefDecoration.LocalBranch(name = part.removePrefix(HEADS_PREFIX), isHead = false)
            }
            part.startsWith(REMOTES_PREFIX) -> {
                parseRemote(shortName = part.removePrefix(REMOTES_PREFIX), remotesLongestFirst = remotesLongestFirst)
            }
            part == STASH_REF -> {
                GitRefDecoration.Stash
            }
            else -> {
                null
            }
        }
    }

    private fun parseRemote(shortName: String, remotesLongestFirst: List<String>): GitRefDecoration? {
        val (remote, branch) = splitRemoteRef(shortName = shortName, remotesLongestFirst = remotesLongestFirst) ?: return null
        return if (branch == "HEAD") {
            GitRefDecoration.RemoteHead(remote = remote)
        } else {
            GitRefDecoration.RemoteBranch(remote = remote, name = branch)
        }
    }

    /** Splits `origin/feature/x` into `origin` and `feature/x`, honoring remote names that contain `/`. */
    internal fun splitRemoteRef(shortName: String, remotesLongestFirst: List<String>): Pair<String, String>? {
        val known = remotesLongestFirst.firstOrNull { remote -> shortName.startsWith("$remote/") }
        if (known != null) {
            return known to shortName.removePrefix("$known/")
        }
        val slash = shortName.indexOf('/')
        if (slash <= 0 || slash == shortName.length - 1) {
            return null
        }
        return shortName.substring(0, slash) to shortName.substring(slash + 1)
    }
}