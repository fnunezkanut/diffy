package com.github.fnunezkanut.bbcloud.git.view

private const val MAX_BRANCH_NAME_LENGTH = 255

/** ASCII control characters and space, plus the characters git refuses in ref names: `~`, `^`, `:`, `?`, `*`, `[` and backslash. */
private val INVALID_REF_CHARS = Regex("[\\x00-\\x20\\x7F~^:?*\\[\\\\]")

/**
 * True when [name] can be a local branch name: the subset of git's `check-ref-format --branch` rules that can be checked
 * without a process. The data source still refuses blank and option-like values, and git remains the final authority.
 */
fun isValidBranchName(name: String): Boolean {
    if (name.isBlank() || name.length > MAX_BRANCH_NAME_LENGTH) {
        return false
    }
    if (name == "@" || name.startsWith("-") || name.startsWith("/") || name.endsWith("/")) {
        return false
    }
    if (name.startsWith(".") || name.endsWith(".")) {
        return false
    }
    if (name.contains("..") || name.contains("//") || name.contains("@{")) {
        return false
    }
    if (name.endsWith(".lock", ignoreCase = true)) {
        return false
    }
    if (name.split("/").any { component -> component.startsWith(".") || component.endsWith(".lock", ignoreCase = true) }) {
        return false
    }
    return !INVALID_REF_CHARS.containsMatchIn(name)
}