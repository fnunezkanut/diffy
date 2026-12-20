package com.github.fnunezkanut.bbcloud.git.view

/**
 * Parses `git config --show-scope --get-regexp user\.(name|email)` output. Each line is
 * `<scope>\t<key>[ <value>]`. Repository scopes (`local`, `worktree`) are kept apart from the inherited scopes
 * (`system`, `global`, `command` and anything new); the last line of each group wins, matching git's precedence.
 */
object GitScopedUserConfigParser {
    private const val SCOPE_SEPARATOR = '\t'
    private const val KEY_VALUE_SEPARATOR = ' '

    fun parseScopedUserConfig(output: String): GitCommitAuthorSettings {
        var repositoryName: String? = null
        var repositoryEmail: String? = null
        var inheritedName = ""
        var inheritedEmail = ""
        for (line in output.lineSequence()) {
            val parsed = parseLine(line = line)
            if (parsed == null) {
                continue
            }
            val (scope, key, value) = parsed
            when {
                scope.isRepositoryScope() && key.equals(USER_NAME_KEY, ignoreCase = true) -> repositoryName = value
                scope.isRepositoryScope() && key.equals(USER_EMAIL_KEY, ignoreCase = true) -> repositoryEmail = value
                !scope.isRepositoryScope() && key.equals(USER_NAME_KEY, ignoreCase = true) -> inheritedName = value
                !scope.isRepositoryScope() && key.equals(USER_EMAIL_KEY, ignoreCase = true) -> inheritedEmail = value
                else -> Unit
            }
        }
        return GitCommitAuthorSettings(
            repositoryName = repositoryName,
            repositoryEmail = repositoryEmail,
            inheritedName = inheritedName,
            inheritedEmail = inheritedEmail
        )
    }

    /** One config line as `(scope, key, value)`, or null when the line is blank or malformed. */
    private fun parseLine(line: String): Triple<String, String, String>? {
        if (line.isBlank()) {
            return null
        }
        val tab = line.indexOf(SCOPE_SEPARATOR)
        if (tab <= 0 || tab == line.lastIndex) {
            return null
        }
        val scope = line.substring(startIndex = 0, endIndex = tab)
        val keyAndValue = line.substring(startIndex = tab + 1)
        val space = keyAndValue.indexOf(KEY_VALUE_SEPARATOR)
        val key = if (space < 0) keyAndValue else keyAndValue.substring(startIndex = 0, endIndex = space)
        if (key.isEmpty()) {
            return null
        }
        val value = if (space < 0) "" else keyAndValue.substring(startIndex = space + 1)
        return Triple(scope, key, value)
    }

    private fun String.isRepositoryScope(): Boolean {
        return equals(other = "local", ignoreCase = true) || equals(other = "worktree", ignoreCase = true)
    }

    private const val USER_NAME_KEY = "user.name"
    private const val USER_EMAIL_KEY = "user.email"
}