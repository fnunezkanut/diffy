package com.github.fnunezkanut.bbcloud.kiro

/** Builds the prompt that asks kiro-cli for a commit message from the `kiro/commitMessageInstructions.md` template. */
internal object KiroCommitMessagePrompt {
    private const val RESOURCE = "/kiro/commitMessageInstructions.md"
    private const val FILES_PLACEHOLDER = "{{STAGED_FILES}}"
    private const val DIFF_PLACEHOLDER = "{{STAGED_DIFF}}"
    private const val TRUNCATED_PLACEHOLDER = "{{TRUNCATED_NOTE}}"
    private const val TRUNCATED_NOTE = " (cut to its first part; the file list is complete)"

    /**
     * Fills [template] with [files] and [diff]. The diff is filled last, so placeholder-like text inside the staged
     * changes is never expanded.
     */
    fun build(files: String, diff: String, diffTruncated: Boolean, template: String = loadTemplate()): String {
        return template
            .replace(oldValue = TRUNCATED_PLACEHOLDER, newValue = if (diffTruncated) TRUNCATED_NOTE else "")
            .replace(oldValue = FILES_PLACEHOLDER, newValue = files.trimEnd())
            .replace(oldValue = DIFF_PLACEHOLDER, newValue = diff.trimEnd())
    }

    private fun loadTemplate(): String {
        val stream = KiroCommitMessagePrompt::class.java.getResourceAsStream(RESOURCE)
            ?: throw IllegalStateException("The commit message instructions resource $RESOURCE is missing")
        return stream.use { input -> input.readBytes().toString(Charsets.UTF_8) }
    }
}