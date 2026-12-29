package com.github.fnunezkanut.bbcloud.kiro

import com.github.fnunezkanut.bbcloud.git.PullRequestBranchChanges

/** Builds the prompt that asks kiro-cli for a pull request description from the `kiro/pullRequestDescriptionInstructions.md` template. */
internal object KiroPullRequestDescriptionPrompt {
    private const val RESOURCE = "/kiro/pullRequestDescriptionInstructions.md"
    private const val TITLE_PLACEHOLDER = "{{TITLE}}"
    private const val SOURCE_PLACEHOLDER = "{{SOURCE_BRANCH}}"
    private const val DESTINATION_PLACEHOLDER = "{{DESTINATION_BRANCH}}"
    private const val COMMITS_PLACEHOLDER = "{{COMMITS}}"
    private const val FILES_PLACEHOLDER = "{{CHANGED_FILES}}"
    private const val TRUNCATED_PLACEHOLDER = "{{TRUNCATED_NOTE}}"
    private const val DIFF_PLACEHOLDER = "{{DIFF}}"
    private const val TRUNCATED_NOTE = " (cut to its first part; the file list is complete)"
    private const val BLANK_TITLE = "(not written yet)"

    /** Fills [template]. The diff is filled last, so placeholder-like text inside the changes is never expanded. */
    fun build(title: String, sourceBranch: String, destinationBranch: String, changes: PullRequestBranchChanges, template: String = loadTemplate()): String {
        return template
            .replace(oldValue = TITLE_PLACEHOLDER, newValue = title.trim().ifBlank { BLANK_TITLE })
            .replace(oldValue = SOURCE_PLACEHOLDER, newValue = sourceBranch)
            .replace(oldValue = DESTINATION_PLACEHOLDER, newValue = destinationBranch)
            .replace(oldValue = TRUNCATED_PLACEHOLDER, newValue = if (changes.diffTruncated) TRUNCATED_NOTE else "")
            .replace(oldValue = COMMITS_PLACEHOLDER, newValue = changes.commits.trimEnd())
            .replace(oldValue = FILES_PLACEHOLDER, newValue = changes.files.trimEnd())
            .replace(oldValue = DIFF_PLACEHOLDER, newValue = changes.diff.trimEnd())
    }

    private fun loadTemplate(): String {
        val stream = KiroPullRequestDescriptionPrompt::class.java.getResourceAsStream(RESOURCE)
            ?: throw IllegalStateException("The pull request description instructions resource $RESOURCE is missing")
        return stream.use { input -> input.readBytes().toString(Charsets.UTF_8) }
    }
}