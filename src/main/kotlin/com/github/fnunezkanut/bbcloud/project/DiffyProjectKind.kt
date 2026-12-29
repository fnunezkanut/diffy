package com.github.fnunezkanut.bbcloud.project

/**
 * The kind of IntelliJ project window Diffy runs in, decided from the project root by [DiffyProjectKindClassifier].
 * New code that behaves differently per kind of window should branch on this type instead of adding another folder
 * name or `.git` check.
 *
 * The repositories a window holds are not part of the kind: `GitRepositoryManager` reports them late, and a
 * [Normal] project can hold none, one, or several clones.
 */
sealed interface DiffyProjectKind {
    /**
     * Any project whose root is not a linked git work tree: usually a main clone such as `~/Projects/diffy` (one git
     * repository), but also a folder that holds several clones (a Multi-Project Workspace) or a folder without git.
     * A git submodule opened as a project is also [Normal], because its `.git` file points into `.git/modules`.
     */
    data object Normal : DiffyProjectKind

    /**
     * A pull request work tree that Diffy created: a linked work tree at `<workTreeDirectory>/<repoSlug>--pr-<n>`,
     * directly under the configured work tree root (see [PullRequestWorktreeLayout]).
     */
    data class PullRequestWorktree(val repoSlug: String, val prNumber: Long) : DiffyProjectKind

    /**
     * A branch work tree in Diffy's layout: a linked work tree at `<workTreeDirectory>/<repoSlug>--<name>`, directly
     * under the configured work tree root, that is not a pull request work tree (see [BranchWorktreeLayout]).
     */
    data object BranchWorktree : DiffyProjectKind

    /**
     * Any other linked work tree: work trees made with `git worktree add` or by the IDE anywhere on disk, and every
     * linked work tree when no work tree root is configured.
     */
    data object Other : DiffyProjectKind
}