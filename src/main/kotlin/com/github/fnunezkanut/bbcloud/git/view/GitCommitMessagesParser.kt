package com.github.fnunezkanut.bbcloud.git.view

/** Parses [GitCliGitViewDataSource.commitMessagesArguments] output: full hash, full message, record separator. */
object GitCommitMessagesParser {
    private const val FIELD_COUNT = 2

    fun parse(output: String): Map<String, String> {
        val messages = linkedMapOf<String, String>()
        for (rawRecord in output.split(GitViewRecordSeparators.RECORD)) {
            val record = rawRecord.removePrefix("\n")
            if (record.isBlank()) {
                continue
            }
            val fields = record.split(GitViewRecordSeparators.FIELD, limit = FIELD_COUNT)
            if (fields.size < FIELD_COUNT) {
                continue
            }
            messages[fields[0]] = fields[1].trimEnd()
        }
        return messages
    }
}