package com.github.fnunezkanut.bbcloud.git.view

/** How much of a pending file's change is in the index. */
enum class GitStageState {
    STAGED,
    UNSTAGED,
    PARTIAL
}

/**
 * One pending file from `git status --porcelain=v2`. [indexStatus] and [workTreeStatus] are the `X` and `Y` letters of
 * the `XY` field (`.` means unchanged). [originalPath] is set for renames and copies. [isSubmodule] is set for a
 * submodule entry.
 */
data class GitStatusEntry(
    val path: String,
    val originalPath: String?,
    val indexStatus: Char,
    val workTreeStatus: Char,
    val isUntracked: Boolean,
    val isConflicted: Boolean,
    val isSubmodule: Boolean
) {
    val stageState: GitStageState
        get() = when {
            isUntracked || isConflicted -> GitStageState.UNSTAGED
            indexStatus != UNCHANGED && workTreeStatus != UNCHANGED -> GitStageState.PARTIAL
            indexStatus != UNCHANGED -> GitStageState.STAGED
            else -> GitStageState.UNSTAGED
        }

    /** True when the working tree no longer has the file (deleted in the work tree, or staged as deleted). */
    val isDeleted: Boolean
        get() = workTreeStatus == DELETED || (indexStatus == DELETED && workTreeStatus == UNCHANGED)

    val isAdded: Boolean
        get() = isUntracked || indexStatus == ADDED

    val isRenamed: Boolean
        get() = indexStatus == RENAMED || indexStatus == COPIED

    companion object {
        const val UNCHANGED = '.'
        const val ADDED = 'A'
        const val DELETED = 'D'
        const val RENAMED = 'R'
        const val COPIED = 'C'
    }
}

/**
 * The branch headers of `git status --porcelain=v2 --branch`. [head] is null when `HEAD` is detached. [isInitial] is
 * true in a repository without commits.
 */
data class GitStatusBranchInfo(
    val head: String?,
    val headHash: String?,
    val isDetached: Boolean,
    val isInitial: Boolean,
    val upstream: String?,
    val ahead: Int,
    val behind: Int
)

/** The parsed output of one `git status` call. */
data class GitStatusSnapshot(val branch: GitStatusBranchInfo, val entries: List<GitStatusEntry>)

/** Parses `git status --porcelain=v2 -z --untracked-files=all --branch` output. */
object GitStatusPorcelainV2Parser {
    val ARGUMENTS = listOf("--porcelain=v2", "-z", "--untracked-files=all", "--branch")

    private const val NUL = '\u0000'
    private const val ORDINARY_FIELDS = 9
    private const val RENAMED_FIELDS = 10
    private const val UNMERGED_FIELDS = 11

    fun parse(output: String): GitStatusSnapshot {
        val tokens = output.split(NUL)
        val entries = ArrayList<GitStatusEntry>()
        var head: String? = null
        var headHash: String? = null
        var isDetached = false
        var isInitial = false
        var upstream: String? = null
        var ahead = 0
        var behind = 0
        var index = 0
        while (index < tokens.size) {
            val token = tokens[index]
            index++
            if (token.isEmpty()) {
                continue
            }
            when (token[0]) {
                '#' -> {
                    val header = token.removePrefix("# ")
                    when {
                        header.startsWith("branch.oid ") -> {
                            val value = header.removePrefix("branch.oid ")
                            isInitial = value == "(initial)"
                            headHash = value.takeUnless { isInitial }
                        }
                        header.startsWith("branch.head ") -> {
                            val value = header.removePrefix("branch.head ")
                            isDetached = value == "(detached)"
                            head = value.takeUnless { isDetached }
                        }
                        header.startsWith("branch.upstream ") -> {
                            upstream = header.removePrefix("branch.upstream ")
                        }
                        header.startsWith("branch.ab ") -> {
                            val parts = header.removePrefix("branch.ab ").split(' ')
                            ahead = parts.getOrNull(0)?.removePrefix("+")?.toIntOrNull() ?: 0
                            behind = parts.getOrNull(1)?.removePrefix("-")?.toIntOrNull() ?: 0
                        }
                    }
                }
                '1' -> {
                    parseChanged(token = token, fieldCount = ORDINARY_FIELDS, originalPath = null, conflicted = false)?.let(entries::add)
                }
                '2' -> {
                    val originalPath = tokens.getOrNull(index)
                    index++
                    parseChanged(token = token, fieldCount = RENAMED_FIELDS, originalPath = originalPath, conflicted = false)?.let(entries::add)
                }
                'u' -> {
                    parseChanged(token = token, fieldCount = UNMERGED_FIELDS, originalPath = null, conflicted = true)?.let(entries::add)
                }
                '?' -> {
                    entries += GitStatusEntry(
                        path = token.substring(2),
                        originalPath = null,
                        indexStatus = '?',
                        workTreeStatus = '?',
                        isUntracked = true,
                        isConflicted = false,
                        isSubmodule = false
                    )
                }
                else -> {
                    Unit
                }
            }
        }
        return GitStatusSnapshot(
            branch = GitStatusBranchInfo(
                head = head,
                headHash = headHash,
                isDetached = isDetached,
                isInitial = isInitial,
                upstream = upstream,
                ahead = ahead,
                behind = behind
            ),
            entries = entries.sortedBy { entry -> entry.path }
        )
    }

    /** The path is the last field and may contain spaces, so the record is split into at most [fieldCount] parts. */
    private fun parseChanged(token: String, fieldCount: Int, originalPath: String?, conflicted: Boolean): GitStatusEntry? {
        val fields = token.split(' ', limit = fieldCount)
        if (fields.size != fieldCount || fields[1].length != 2) {
            return null
        }
        return GitStatusEntry(
            path = fields.last(),
            originalPath = originalPath,
            indexStatus = fields[1][0],
            workTreeStatus = fields[1][1],
            isUntracked = false,
            isConflicted = conflicted,
            isSubmodule = fields[2].startsWith("S")
        )
    }
}