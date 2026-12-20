package com.github.fnunezkanut.bbcloud.ui.gitview

/** What the user chose in the commit author dialog. */
sealed interface CommitAuthorRequest {
    /** Remove this repository's `user.name` / `user.email` so git uses the global identity. */
    data object UseInherited : CommitAuthorRequest

    /** Write [name] and [email] to this repository's config. */
    data class Override(val name: String, val email: String) : CommitAuthorRequest
}

/** Why the typed repository name and email cannot be saved. */
enum class CommitAuthorProblem {
    NAME_BLANK,
    EMAIL_BLANK,
    EMAIL_INVALID,
    LINE_BREAK
}

/**
 * The first problem with the typed repository identity, or null when it can be saved. The rules match IntelliJ's
 * own Git user name dialog: both parts are required and the email must contain `@`.
 */
fun commitAuthorProblem(name: String, email: String): CommitAuthorProblem? {
    val trimmedName = name.trim()
    val trimmedEmail = email.trim()
    return when {
        trimmedName.isBlank() -> {
            CommitAuthorProblem.NAME_BLANK
        }
        trimmedEmail.isBlank() -> {
            CommitAuthorProblem.EMAIL_BLANK
        }
        name.contains('\n') || name.contains('\r') || email.contains('\n') || email.contains('\r') -> {
            CommitAuthorProblem.LINE_BREAK
        }
        !trimmedEmail.contains('@') -> {
            CommitAuthorProblem.EMAIL_INVALID
        }
        else -> {
            null
        }
    }
}