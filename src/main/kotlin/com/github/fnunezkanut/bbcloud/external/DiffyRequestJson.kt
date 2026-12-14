package com.github.fnunezkanut.bbcloud.external

import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser

/** JSON helpers shared by the request validators of the browser endpoints. */
internal object DiffyRequestJson {
    private val REPO_SLUG_PATTERN = Regex("^[A-Za-z0-9._-]+$")

    fun parseObject(body: String): JsonObject? {
        return try {
            JsonParser.parseString(body) as? JsonObject
        } catch (exception: JsonParseException) {
            null
        }
    }

    fun stringField(root: JsonObject, name: String): String? {
        val element = root.get(name) ?: return null
        if (!element.isJsonPrimitive || !element.asJsonPrimitive.isString) {
            return null
        }
        return element.asString
    }

    /** A repository slug is a single path segment of letters, digits, dots, underscores and hyphens, and not `.` or `..`. */
    fun isValidRepoSlug(repoSlug: String): Boolean {
        return REPO_SLUG_PATTERN.matches(repoSlug) && repoSlug != "." && repoSlug != ".."
    }
}