package com.github.fnunezkanut.bbcloud.git.view

import kotlin.time.Instant

/** One entry of `git stash list`: its selector (`stash@{0}`), commit, creation time, and message. */
data class GitStashEntry(val selector: String, val hash: String, val time: Instant, val message: String)

/** Parses `git stash list --format=`[FORMAT] output. */
object GitStashListParser {
    const val FORMAT = "%gd%x1f%H%x1f%at%x1f%gs%x1e"

    private const val FIELD_COUNT = 4

    fun parse(output: String): List<GitStashEntry> {
        return output.split(GitViewRecordSeparators.RECORD).mapNotNull { rawRecord ->
            val record = rawRecord.trim('\n', '\r')
            val fields = record.split(GitViewRecordSeparators.FIELD)
            val epochSeconds = fields.getOrNull(2)?.trim()?.toLongOrNull()
            if (record.isBlank() || fields.size != FIELD_COUNT || epochSeconds == null) {
                null
            } else {
                GitStashEntry(
                    selector = fields[0].trim(),
                    hash = fields[1].trim(),
                    time = Instant.fromEpochSeconds(epochSeconds),
                    message = fields[3]
                )
            }
        }
    }
}