package com.github.fnunezkanut.bbcloud.git.view

/** Parses [GitCliGitViewDataSource.refsContainingArguments] output into [GitContainingRef] rows. */
object GitContainingRefParser {
    private const val FIELD_COUNT = 4

    fun parse(output: String): List<GitContainingRef> {
        return output.lineSequence().mapNotNull { line ->
            if (line.isBlank()) {
                return@mapNotNull null
            }
            val fields = line.split(GitViewRecordSeparators.FIELD, limit = FIELD_COUNT)
            if (fields.size < 3) {
                return@mapNotNull null
            }
            val annotated = fields[1] == "tag"
            val objectName = fields[2]
            val peeled = fields.getOrNull(index = 3).orEmpty()
            GitContainingRef(
                fullName = fields[0],
                targetHash = if (annotated) peeled.ifBlank { objectName } else objectName,
                annotatedTag = annotated
            )
        }.toList()
    }
}