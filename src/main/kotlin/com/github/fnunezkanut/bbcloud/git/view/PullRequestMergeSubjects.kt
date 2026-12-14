package com.github.fnunezkanut.bbcloud.git.view

/**
 * Recognizes the commit subjects that Bitbucket Cloud, Bitbucket Data Center, GitHub and GitLab write when a pull
 * request is merged with a merge commit. Squash and fast-forward merges have other subjects and are not recognized.
 */
object PullRequestMergeSubjects {
    private val PATTERNS: List<Regex> = listOf(
        // Bitbucket Cloud
        Regex("""^Merged in \S.* \(pull request #\d+\)"""),
        // Bitbucket Data Center
        Regex("""^Merge pull request #\d+ in \S+ from \S+ to \S+"""),
        // GitHub
        Regex("""^Merge pull request #\d+ from \S+"""),
        // GitLab (the target is quoted, unlike a plain git merge)
        Regex("""^Merge branch '[^']+' into '[^']+'$""")
    )

    fun isPullRequestMerge(subject: String): Boolean {
        val trimmed = subject.trim()
        return PATTERNS.any { pattern -> pattern.containsMatchIn(trimmed) }
    }
}