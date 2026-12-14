package com.github.fnunezkanut.bbcloud.external

/** The two values a clone request carries, after validation. [workspace] is the configured spelling. */
data class DiffyCloneRequest(val workspace: String, val repoSlug: String)

/** The result of validating a clone request body. */
sealed interface DiffyCloneRequestValidation {
    data class Valid(val request: DiffyCloneRequest) : DiffyCloneRequestValidation

    /** [message] is a short English reason that the extension shows to the user. */
    data class Rejected(val message: String) : DiffyCloneRequestValidation
}

/**
 * Validates the JSON body of a `POST /api/diffy/clone` request. The check is pure: it reads no settings and does no I/O,
 * so the caller supplies the configured workspace slug. Only `workspace` and `repo` are read. The workspace is compared
 * ignoring case, and the result carries the configured spelling.
 */
object DiffyCloneRequestValidator {
    fun validate(body: String, configuredWorkspace: String?): DiffyCloneRequestValidation {
        val root = DiffyRequestJson.parseObject(body = body)
            ?: return DiffyCloneRequestValidation.Rejected(message = DiffyOpenRequestValidator.INVALID_REQUEST)

        val expectedWorkspace = configuredWorkspace?.takeIf { it.isNotBlank() }
        val workspace = DiffyRequestJson.stringField(root = root, name = "workspace")
        if (expectedWorkspace == null || workspace == null || !workspace.equals(other = expectedWorkspace, ignoreCase = true)) {
            return DiffyCloneRequestValidation.Rejected(message = DiffyOpenRequestValidator.WRONG_WORKSPACE)
        }

        val repoSlug = DiffyRequestJson.stringField(root = root, name = "repo")
        if (repoSlug == null || !DiffyRequestJson.isValidRepoSlug(repoSlug = repoSlug)) {
            return DiffyCloneRequestValidation.Rejected(message = DiffyOpenRequestValidator.INVALID_REPO)
        }

        return DiffyCloneRequestValidation.Valid(
            request = DiffyCloneRequest(workspace = expectedWorkspace, repoSlug = repoSlug)
        )
    }
}