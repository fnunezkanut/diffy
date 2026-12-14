package com.github.fnunezkanut.bbcloud.git.view

/**
 * True when [name] passes the same conservative, process-free ref checks as a local branch. The one difference is git's
 * special case: `@` is valid as a tag name but not as a branch name. Git remains the final authority for names and
 * duplicates.
 */
fun isValidTagName(name: String): Boolean {
    return name == "@" || isValidBranchName(name = name)
}