package com.github.fnunezkanut.bbcloud.git

import java.nio.file.Path
import java.nio.file.Paths

/**
 * One block of `git worktree list --porcelain`. The first entry is always the main worktree. [branchName] is the short
 * branch name (without `refs/heads/`), null for a detached or bare entry. [isLocked] is the `git worktree lock` flag and
 * [isPrunable] means the worktree folder no longer exists.
 */
data class WorktreeEntry(
    val path: Path,
    val head: String?,
    val branchName: String?,
    val isBare: Boolean,
    val isDetached: Boolean,
    val isLocked: Boolean,
    val lockReason: String?,
    val isPrunable: Boolean
)

/**
 * Parses the output of `git worktree list --porcelain` to decide whether a path is already a registered worktree.
 *
 * The porcelain format lists each worktree as a block of attribute lines; the first line of every block is
 * `worktree <absolute-path>`. Comparing those paths (normalized to absolute, normalized form) against a candidate
 * path tells us whether `git worktree add` would collide with an existing registration, which drives the idempotent
 * reconciliation in [DiffyWorktreeService]. Kept pure so the parsing is unit-testable with sample porcelain strings.
 */
object WorktreeListOutput {
    /**
     * Returns every worktree block of [porcelainOutput] in git's order (main worktree first). Blocks without a usable
     * `worktree` line are skipped. Paths that contain a newline are not supported by the newline-separated format.
     */
    fun entries(porcelainOutput: String): List<WorktreeEntry> {
        return porcelainOutput.split(BLOCK_SEPARATOR).mapNotNull { block ->
            val lines = block.lineSequence().map { line -> line.trim() }.filter { line -> line.isNotEmpty() }.toList()
            val worktreeLine = lines.firstOrNull { line -> line.startsWith(WORKTREE_PREFIX) } ?: return@mapNotNull null
            val path = parseWorktreePath(worktreeLine) ?: return@mapNotNull null
            val lockedLine = lines.firstOrNull { line -> line == LOCKED || line.startsWith("$LOCKED ") }
            WorktreeEntry(
                path = path,
                head = lines.firstOrNull { line -> line.startsWith(HEAD_PREFIX) }?.removePrefix(HEAD_PREFIX)?.trim(),
                branchName = lines.firstOrNull { line -> line.startsWith(BRANCH_PREFIX) }
                    ?.removePrefix(BRANCH_PREFIX)
                    ?.removePrefix(HEADS_PREFIX)
                    ?.trim(),
                isBare = lines.any { line -> line == BARE },
                isDetached = lines.any { line -> line == DETACHED },
                isLocked = lockedLine != null,
                lockReason = lockedLine?.removePrefix(LOCKED)?.trim()?.ifEmpty { null },
                isPrunable = lines.any { line -> line == PRUNABLE || line.startsWith("$PRUNABLE ") }
            )
        }
    }

    fun containsWorktree(porcelainOutput: String, worktreePath: Path): Boolean {
        val target = worktreePath.toAbsolutePath().normalize()
        return registeredWorktreePaths(porcelainOutput).any { registered -> registered == target }
    }

    /**
     * Returns the normalized path of the first worktree whose block carries `branch refs/heads/<branchName>`, or null
     * when the branch is not checked out in any worktree (detached and bare entries have no `branch` line).
     */
    fun worktreeForBranch(porcelainOutput: String, branchName: String): Path? {
        val expectedBranchLine = "$BRANCH_PREFIX$HEADS_PREFIX$branchName"
        val blocks = porcelainOutput.split(BLOCK_SEPARATOR)
        for (block in blocks) {
            val lines = block.lineSequence().map { line -> line.trim() }.toList()
            val worktreeLine = lines.firstOrNull { line -> line.startsWith(WORKTREE_PREFIX) } ?: continue
            if (lines.any { line -> line == expectedBranchLine }) {
                return parseWorktreePath(worktreeLine)
            }
        }
        return null
    }

    /** Returns the normalized absolute path of every worktree registered in [porcelainOutput]. */
    fun registeredPaths(porcelainOutput: String): List<Path> {
        return registeredWorktreePaths(porcelainOutput)
    }

    private fun registeredWorktreePaths(porcelainOutput: String): List<Path> {
        return porcelainOutput.lineSequence()
            .map { line -> line.trim() }
            .filter { line -> line.startsWith(WORKTREE_PREFIX) }
            .mapNotNull { line -> parseWorktreePath(line) }
            .toList()
    }

    private fun parseWorktreePath(line: String): Path? {
        val rawPath = line.removePrefix(WORKTREE_PREFIX).trim()
        if (rawPath.isEmpty()) {
            return null
        }
        return try {
            Paths.get(rawPath).toAbsolutePath().normalize()
        } catch (_: Exception) {
            null
        }
    }

    private const val WORKTREE_PREFIX = "worktree "
    private const val BRANCH_PREFIX = "branch "
    private const val HEAD_PREFIX = "HEAD "
    private const val BARE = "bare"
    private const val DETACHED = "detached"
    private const val LOCKED = "locked"
    private const val PRUNABLE = "prunable"
    private const val HEADS_PREFIX = "refs/heads/"
    private val BLOCK_SEPARATOR = Regex("\\r?\\n\\s*\\r?\\n")
}