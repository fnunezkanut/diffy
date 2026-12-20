package com.github.fnunezkanut.bbcloud.git.view

/** Parses [GitCliGitViewDataSource.rewriteCommitsArguments] output into the data a rewrite needs. */
object GitRewriteCommitParser {
    private const val FIELD_COUNT = 7

    fun parse(output: String): List<GitRewriteCommit> {
        return output.split(GitViewRecordSeparators.RECORD).mapNotNull { rawRecord ->
            val record = rawRecord.removePrefix("\n")
            if (record.isBlank()) {
                return@mapNotNull null
            }
            val fields = record.split(GitViewRecordSeparators.FIELD, limit = FIELD_COUNT)
            if (fields.size < FIELD_COUNT) {
                return@mapNotNull null
            }
            GitRewriteCommit(
                hash = fields[0],
                parents = fields[1].split(' ').filter { parent -> parent.isNotEmpty() },
                treeHash = fields[2],
                authorName = fields[3],
                authorEmail = fields[4],
                authorDateRaw = fields[5],
                message = fields[6]
            )
        }
    }
}