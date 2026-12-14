package com.github.fnunezkanut.bbcloud.project

import com.github.fnunezkanut.bbcloud.git.view.BranchWorktreeIndicator
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.Locale

/**
 * Computes the on-disk layout of a branch git worktree.
 *
 * The layout is `$workTreeDirectory/$repoSlug--$name`. It shares the same work tree root as
 * [PullRequestWorktreeLayout], and never produces a `--pr-<digits>` folder name.
 */
object BranchWorktreeLayout {
    /** The largest accepted work tree name length. */
    const val MAX_NAME_LENGTH = 100

    /** The largest numeric suffix tried when suggesting a free work tree name. */
    const val MAX_SUFFIX_ATTEMPTS = 99

    private const val SLUG_NAME_SEPARATOR = "--"
    private const val RESERVED_NAME_SUFFIX = "-branch"
    private const val FALLBACK_NAME = "branch"

    private val INVALID_NAME_CHARACTERS = Regex("[^A-Za-z0-9._-]")
    private val DASH_RUN = Regex("-+")

    /**
     * Converts a branch name to a safe folder name.
     *
     * Characters outside `[A-Za-z0-9._-]` become dashes, runs of dashes collapse, leading `.`/`-` and trailing
     * `-`/`.` characters are stripped, and the result is truncated to [MAX_NAME_LENGTH]. The result may be empty.
     */
    fun sanitizeName(branchName: String): String {
        val replaced = INVALID_NAME_CHARACTERS.replace(input = branchName, replacement = "-")
        val collapsed = DASH_RUN.replace(input = replaced, replacement = "-")
        val stripped = collapsed.trimStart(chars = charArrayOf('.', '-')).trimEnd(chars = charArrayOf('-', '.'))
        return stripped.take(n = MAX_NAME_LENGTH)
    }

    /** Returns the absolute, normalized `$workTreeDirectory/$repoSlug--$name` path. */
    fun worktreePath(workTreeDirectory: Path, repoSlug: String, name: String): Path {
        return workTreeDirectory
            .resolve("$repoSlug$SLUG_NAME_SEPARATOR$name")
            .toAbsolutePath()
            .normalize()
    }

    /**
     * True when [path] is a direct child of [workTreeDirectory], its folder name contains `--`, and it is not a
     * pull request work tree folder.
     */
    fun isBranchWorktreeFolder(path: Path, workTreeDirectory: Path): Boolean {
        val normalizedPath = path.toAbsolutePath().normalize()
        val normalizedRoot = workTreeDirectory.toAbsolutePath().normalize()
        val folderName = normalizedPath.fileName?.toString() ?: return false
        return normalizedPath.parent == normalizedRoot &&
            folderName.contains(SLUG_NAME_SEPARATOR) &&
            PullRequestWorktreeLayout.repoSlugFromWorktreeFolderName(folderName = folderName) == null
    }

    /** The state of a leftover file or folder at a candidate work tree path. */
    enum class LeftoverFolder {
        /** Nothing exists at the path. */
        ABSENT,

        /** An empty directory exists and can be used as is. */
        EMPTY_DIRECTORY,

        /** A non-empty directory, a plain file, or an unreadable directory exists. */
        NOT_EMPTY,

        /** A symbolic link exists. */
        SYMBOLIC_LINK
    }

    /**
     * Classifies the leftover at [path]. Symbolic links are reported first; plain files and unreadable directories
     * count as [LeftoverFolder.NOT_EMPTY].
     */
    fun leftoverFolder(path: Path): LeftoverFolder {
        if (Files.isSymbolicLink(path)) {
            return LeftoverFolder.SYMBOLIC_LINK
        }
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            return LeftoverFolder.ABSENT
        }
        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            return LeftoverFolder.NOT_EMPTY
        }
        return try {
            val isEmpty = Files.list(path).use { entries -> !entries.findAny().isPresent }
            if (isEmpty) LeftoverFolder.EMPTY_DIRECTORY else LeftoverFolder.NOT_EMPTY
        } catch (_: Exception) {
            LeftoverFolder.NOT_EMPTY
        }
    }

    /** What to do with a leftover folder before `git worktree add`. */
    enum class LeftoverAction {
        /** Leave the target alone. */
        NONE,

        /** Move the target to the operating system Trash. */
        MOVE_TO_TRASH,

        /** Delete the target permanently. */
        DELETE_PERMANENTLY
    }

    /**
     * Chooses the leftover removal action. Only a non-empty target needs removal; the Trash is preferred when it is
     * available.
     */
    fun leftoverActionFor(folder: LeftoverFolder, trashAvailable: Boolean): LeftoverAction {
        return when (folder) {
            LeftoverFolder.NOT_EMPTY -> {
                if (trashAvailable) LeftoverAction.MOVE_TO_TRASH else LeftoverAction.DELETE_PERMANENTLY
            }
            LeftoverFolder.ABSENT,
            LeftoverFolder.EMPTY_DIRECTORY,
            LeftoverFolder.SYMBOLIC_LINK -> {
                LeftoverAction.NONE
            }
        }
    }

    /** A validation problem that prevents a branch work tree name from being used. */
    enum class BranchWorktreeNameProblem {
        /** The name is blank. */
        EMPTY,

        /** The name contains characters that a branch work tree folder does not allow. */
        INVALID_CHARACTERS,

        /** The name is longer than [MAX_NAME_LENGTH]. */
        TOO_LONG,

        /** The resulting folder would look like a pull request work tree. */
        RESERVED_PULL_REQUEST_NAME,

        /** A registered work tree already uses the target path. */
        ALREADY_EXISTS,

        /** The target is a non-empty folder that is itself a git repository. */
        FOLDER_IS_REPOSITORY,

        /** The target is a symbolic link. */
        FOLDER_IS_SYMBOLIC_LINK
    }

    /**
     * Validates [name] for `$repoSlug--$name` under [workTreeDirectory].
     *
     * The checks run in the documented order. A non-empty leftover folder that is not a repository returns null: the
     * dialog must ask for removal consent instead.
     */
    fun nameProblem(
        name: String,
        repoSlug: String,
        workTreeDirectory: Path,
        registeredWorktreePaths: List<Path>,
        folderState: (Path) -> LeftoverFolder,
        isRepositoryFolder: (Path) -> Boolean
    ): BranchWorktreeNameProblem? {
        if (name.isBlank()) {
            return BranchWorktreeNameProblem.EMPTY
        }
        if (name == "." || name == ".." ||
            name.startsWith(char = '.') || name.startsWith(char = '-') ||
            INVALID_NAME_CHARACTERS.containsMatchIn(input = name)
        ) {
            return BranchWorktreeNameProblem.INVALID_CHARACTERS
        }
        if (name.length > MAX_NAME_LENGTH) {
            return BranchWorktreeNameProblem.TOO_LONG
        }
        if (PullRequestWorktreeLayout.repoSlugFromWorktreeFolderName("$repoSlug$SLUG_NAME_SEPARATOR$name") != null) {
            return BranchWorktreeNameProblem.RESERVED_PULL_REQUEST_NAME
        }

        val target = worktreePath(workTreeDirectory = workTreeDirectory, repoSlug = repoSlug, name = name)
        val targetComparable = BranchWorktreeIndicator.comparablePath(path = target)
        val targetLowerCase = target.toString().lowercase(locale = Locale.ROOT)
        val registered = registeredWorktreePaths.any { registeredPath ->
            BranchWorktreeIndicator.comparablePath(path = registeredPath) == targetComparable ||
                registeredPath.toAbsolutePath().normalize().toString().lowercase(locale = Locale.ROOT) == targetLowerCase
        }
        if (registered) {
            return BranchWorktreeNameProblem.ALREADY_EXISTS
        }

        val folder = folderState(target)
        if (folder == LeftoverFolder.SYMBOLIC_LINK) {
            return BranchWorktreeNameProblem.FOLDER_IS_SYMBOLIC_LINK
        }
        if (folder == LeftoverFolder.NOT_EMPTY && isRepositoryFolder(target)) {
            return BranchWorktreeNameProblem.FOLDER_IS_REPOSITORY
        }
        return null
    }

    /**
     * Suggests a free work tree name for [branchName].
     *
     * The sanitized branch name is the base. Reserved pull request-style names get a `-branch` suffix, and taken or
     * non-empty names get the first free numeric suffix. A suggestion never requires removing an existing folder.
     */
    fun suggestedName(
        branchName: String,
        repoSlug: String,
        workTreeDirectory: Path,
        registeredWorktreePaths: List<Path>,
        folderState: (Path) -> LeftoverFolder,
        isRepositoryFolder: (Path) -> Boolean
    ): String {
        val sanitized = sanitizeName(branchName = branchName)
        var base = sanitized.ifEmpty { FALLBACK_NAME }
        if (PullRequestWorktreeLayout.repoSlugFromWorktreeFolderName("$repoSlug$SLUG_NAME_SEPARATOR$base") != null) {
            base = base.take(n = MAX_NAME_LENGTH - RESERVED_NAME_SUFFIX.length) + RESERVED_NAME_SUFFIX
        }

        fun usable(candidate: String): Boolean {
            val problem = nameProblem(
                name = candidate,
                repoSlug = repoSlug,
                workTreeDirectory = workTreeDirectory,
                registeredWorktreePaths = registeredWorktreePaths,
                folderState = folderState,
                isRepositoryFolder = isRepositoryFolder
            )
            if (problem != null) {
                return false
            }
            val target = worktreePath(workTreeDirectory = workTreeDirectory, repoSlug = repoSlug, name = candidate)
            return folderState(target).let { folder ->
                folder == LeftoverFolder.ABSENT || folder == LeftoverFolder.EMPTY_DIRECTORY
            }
        }

        if (usable(candidate = base)) {
            return base
        }
        for (suffix in 2..MAX_SUFFIX_ATTEMPTS) {
            val suffixText = "-$suffix"
            val candidate = base.take(n = MAX_NAME_LENGTH - suffixText.length) + suffixText
            if (usable(candidate = candidate)) {
                return candidate
            }
        }
        return base
    }

    /** Returns the sanitized main checkout folder name, or `repo` when nothing is left. */
    fun fallbackRepoSlug(mainWorktreePath: Path): String {
        val folderName = mainWorktreePath.fileName?.toString() ?: mainWorktreePath.toString()
        return sanitizeName(branchName = folderName).ifEmpty { "repo" }
    }
}