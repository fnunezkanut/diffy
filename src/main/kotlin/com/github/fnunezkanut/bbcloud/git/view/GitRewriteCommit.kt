package com.github.fnunezkanut.bbcloud.git.view

/** One commit read for a history rewrite: everything `commit-tree` needs to recreate it. */
data class GitRewriteCommit(
    val hash: String,
    val parents: List<String>,
    val treeHash: String,
    val authorName: String,
    val authorEmail: String,
    /** `%ad` with `--date=raw`, for example `1797700000 +0100`. */
    val authorDateRaw: String,
    /** The raw `%B` message, exactly as stored. */
    val message: String
)