package com.github.fnunezkanut.bbcloud.ui.gitview

import java.text.Normalizer

private val WHITESPACE = Regex("\\s+")

/** The Author cell text: the author name, or the email when the name is blank. */
internal fun authorCellText(authorName: String, authorEmail: String): String {
    return authorName.ifBlank { authorEmail }
}

/** The first tooltip line: "Name <email>", only the name when the email is blank, only the email when the name is blank. */
internal fun authorIdentityLine(authorName: String, authorEmail: String): String {
    return when {
        authorName.isBlank() -> authorEmail
        authorEmail.isBlank() -> authorName
        else -> "$authorName <$authorEmail>"
    }
}

/**
 * The matched Bitbucket display name to show as a second tooltip line, or null when there is no match, the match has
 * no display name (the signed-in user match in step 7.2), or it equals the git name after [normalizeAuthorName].
 */
internal fun bitbucketNameLine(authorName: String, bitbucketDisplayName: String?): String? {
    if (bitbucketDisplayName.isNullOrBlank()) {
        return null
    }
    return if (normalizeAuthorName(value = bitbucketDisplayName) == normalizeAuthorName(value = authorName)) null else bitbucketDisplayName
}

internal fun normalizeAuthorName(value: String): String {
    return Normalizer.normalize(value.trim(), Normalizer.Form.NFC).replace(WHITESPACE, " ").lowercase()
}