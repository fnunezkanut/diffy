package com.github.fnunezkanut.bbcloud.git

import com.github.fnunezkanut.bbcloud.git.view.isValidBranchName

/**
 * Pure naming rules of the local branch a pull request work tree is checked out on when Diffy uses a separate local
 * branch.
 *
 * The alias is `diffy/pr<prNumber>__<suffix>`, where `<suffix>` is the pull request source branch with every `/`
 * replaced by `_`, cut to [MAX_SUFFIX_CODE_POINTS] code points for readability. `pr<N>` has no hyphen on purpose, so
 * Jira-key patterns such as `[A-Z]+-[0-9]+` do not match the prefix but still find the key in the suffix. The pull
 * request number makes the name unique; the suffix does not identify the pull request.
 *
 * The slash replacement is lossy (`a/b` and `a_b` are the same suffix), so the remote branch is never parsed back out
 * of an alias. Callers that need the remote name read it from the pull request summary or the configured upstream.
 */
object PrWorktreeBranchNaming {
    /** The prefix of every separate pull request work tree branch; the PR number follows directly, with no hyphen. */
    const val PREFIX = "diffy/pr"

    /** Separates the PR number from the remote-derived suffix. */
    const val SEPARATOR = "__"

    /** The readability cap of the suffix, in Unicode code points (not UTF-16 units). */
    const val MAX_SUFFIX_CODE_POINTS = 50

    private const val REFS_HEADS_PREFIX = "refs/heads/"

    private val ANY_ALIAS = Regex("^(?:refs/heads/)?diffy/pr\\d+(?:__.+)?$")

    private val TRIMMED_TRAILING_CHARS = setOf('_', '-', '.')

    /**
     * The suffix of the alias for [sourceBranch]: every `/` replaced by `_`, cut to [MAX_SUFFIX_CODE_POINTS] code
     * points. A cut may leave a trailing `.`, `.lock`, `_` or `-`, so those are trimmed repeatedly; a name that needs
     * no cut is returned as is.
     */
    fun suffixFor(sourceBranch: String): String {
        val sanitized = sourceBranch.trim().replace('/', '_')
        if (sanitized.codePointCount(0, sanitized.length) <= MAX_SUFFIX_CODE_POINTS) {
            return sanitized
        }
        val cut = sanitized.substring(0, sanitized.offsetByCodePoints(0, MAX_SUFFIX_CODE_POINTS))
        return trimCutSuffix(value = cut)
    }

    /**
     * The alias with the full (capped) suffix, or null when [sourceBranch] has no usable suffix or the composed name
     * is not a valid local branch name.
     */
    fun fullAlias(prNumber: Long, sourceBranch: String): String? {
        val suffix = suffixFor(sourceBranch = sourceBranch)
        if (suffix.isBlank()) {
            return null
        }
        val alias = "$PREFIX$prNumber$SEPARATOR$suffix"
        if (!isValidBranchName(name = alias)) {
            return null
        }
        return alias
    }

    /** The short alias `diffy/pr<prNumber>`, used when no usable suffix exists. */
    fun shortAlias(prNumber: Long): String {
        return "$PREFIX$prNumber"
    }

    /** The local branch name to create for pull request [prNumber] with [sourceBranch]: the full alias, else the short one. */
    fun aliasFor(prNumber: Long, sourceBranch: String): String {
        return fullAlias(prNumber = prNumber, sourceBranch = sourceBranch) ?: shortAlias(prNumber = prNumber)
    }

    /**
     * True when [branchName] (with an optional `refs/heads/` prefix) is an alias of pull request [prNumber]: either
     * `diffy/pr<N>` or `diffy/pr<N>__<suffix>`. The character after the number must be the separator or the end of the
     * name, so PR 123 does not match `diffy/pr1234__...`.
     */
    fun isAliasFor(prNumber: Long, branchName: String?): Boolean {
        val branch = branchName?.removePrefix(REFS_HEADS_PREFIX)?.takeIf { name -> name.isNotBlank() } ?: return false
        val prefix = "$PREFIX$prNumber"
        if (branch == prefix) {
            return true
        }
        return branch.startsWith(prefix + SEPARATOR)
    }

    /** True when [branchName] (with an optional `refs/heads/` prefix) is a separate pull request branch of any PR. */
    fun isAnyPullRequestAlias(branchName: String?): Boolean {
        if (branchName.isNullOrBlank()) {
            return false
        }
        return ANY_ALIAS.matches(input = branchName)
    }

    /**
     * The local source branch an existing pull request work tree should use, in this order: the branch it has checked
     * out when that is the legacy source name or an alias of [prNumber] (so the setting is creation-only); the full
     * alias when it exists; the short alias when it exists; otherwise the legacy source name.
     *
     * [currentBranch] is the work tree's checked-out branch (null when detached), and [localBranchExists] reports
     * whether a candidate exists as a local branch. The remote name is never derived from the alias: callers pass the
     * pull request's [sourceBranch].
     */
    fun resolveLocalSource(prNumber: Long, sourceBranch: String, currentBranch: String?, localBranchExists: (String) -> Boolean): String {
        val current = currentBranch?.removePrefix(REFS_HEADS_PREFIX)?.takeIf { name -> name.isNotBlank() }
        if (current != null) {
            if (current == sourceBranch.trim() || isAliasFor(prNumber = prNumber, branchName = current)) {
                return current
            }
        }
        val full = fullAlias(prNumber = prNumber, sourceBranch = sourceBranch)
        if (full != null && localBranchExists(full)) {
            return full
        }
        val short = shortAlias(prNumber = prNumber)
        if (localBranchExists(short)) {
            return short
        }
        return sourceBranch.trim()
    }

    /** Trims what a readability cut can leave at the end: `.lock` (case-insensitive), then `.`, `_` or `-`, repeatedly. */
    private fun trimCutSuffix(value: String): String {
        var result = value
        while (result.isNotEmpty()) {
            if (result.endsWith(".lock", ignoreCase = true)) {
                result = result.dropLast(".lock".length)
                continue
            }
            if (result.last() in TRIMMED_TRAILING_CHARS) {
                result = result.dropLast(1)
                continue
            }
            break
        }
        return result
    }
}