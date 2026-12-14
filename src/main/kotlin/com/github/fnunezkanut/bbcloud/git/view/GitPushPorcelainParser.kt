package com.github.fnunezkanut.bbcloud.git.view

/** Parses the per-ref status lines of `git push --porcelain`; other output (remote messages, progress) is ignored. */
object GitPushPorcelainParser {
    private val STATUS_LINE = Regex("^([ +\\-*!=])\t([^\t]+)\t(.*)$")
    private const val HEADS_PREFIX = "refs/heads/"

    fun parse(combinedOutput: String): List<GitPushRefStatus> {
        return combinedOutput.lineSequence()
            .map { line -> line.trimEnd('\r') }
            .mapNotNull { line -> STATUS_LINE.matchEntire(line) }
            .map { match ->
                val flag = match.groupValues[1].single()
                val from = match.groupValues[2].substringBefore(':')
                GitPushRefStatus(
                    localBranch = from.removePrefix(HEADS_PREFIX),
                    accepted = flag != '!',
                    upToDate = flag == '=',
                    summary = match.groupValues[3]
                )
            }
            .toList()
    }
}