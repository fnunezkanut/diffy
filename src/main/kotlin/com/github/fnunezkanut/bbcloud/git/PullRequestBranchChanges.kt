package com.github.fnunezkanut.bbcloud.git

/** What a pull request from one branch into another changes: commit subjects, the file list and a possibly cut diff. */
data class PullRequestBranchChanges(val commits: String, val files: String, val diff: String, val diffTruncated: Boolean)