package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.bitbucket.MentionCandidate
import javax.swing.Icon

/** The identity of a commit author as git records it; the key of the avatar lookup. */
data class GitViewAuthor(val name: String, val email: String)

/** A matched Bitbucket identity for a git author. [displayName] is null for the signed-in user match (no name is loaded). */
data class GitViewAuthorMatch(val avatarUrl: String, val displayName: String?)

/** Supplies author avatars to the Visual Git commit table. */
interface GitViewAuthorAvatarSource {
    /**
     * The matches of [authors]: the signed-in user by [gitUserEmail] first, then known Bitbucket users of [workspace]
     * (falling back to all workspaces). Called off the EDT; may do one cached Bitbucket request for the signed-in user.
     */
    suspend fun match(workspace: String?, gitUserEmail: String?, authors: Collection<GitViewAuthor>): Map<GitViewAuthor, GitViewAuthorMatch>

    /** Starts loading [urls] that are not cached yet; [onLoaded] runs after each image decodes. */
    fun prefetch(urls: Collection<String>, onLoaded: () -> Unit)

    /** The loaded avatar for [url], or null while it is not loaded (the table shows the default author icon). */
    fun loadedIconOrNull(url: String): Icon?
}

/** No avatars: every author shows the default author icon. Used for repositories without a Bitbucket remote and in tests. */
internal object NoGitViewAuthorAvatars : GitViewAuthorAvatarSource {
    override suspend fun match(workspace: String?, gitUserEmail: String?, authors: Collection<GitViewAuthor>): Map<GitViewAuthor, GitViewAuthorMatch> {
        return emptyMap()
    }

    override fun prefetch(urls: Collection<String>, onLoaded: () -> Unit) {
    }

    override fun loadedIconOrNull(url: String): Icon? {
        return null
    }
}

/**
 * Matches each of [authors] to a known Bitbucket user in [candidates] (most recently seen first). Git commits carry
 * a name and an email, while Bitbucket Cloud exposes no emails, so the match is by name, in tiers:
 * 1. display name equals the author name;
 * 2. else nickname equals the author name;
 * 3. else nickname equals the local part of the author email (before the last `@`).
 * Comparison uses [normalizeAuthorName]. Candidates without an avatar URL are ignored. When the candidates left in
 * the first tier that has any have more than one distinct avatar URL, the author is ambiguous and gets no match
 * (the default icon shows) rather than a guess. A blank name or email local part never matches.
 */
internal fun matchKnownUsers(authors: Collection<GitViewAuthor>, candidates: List<MentionCandidate>): Map<GitViewAuthor, GitViewAuthorMatch> {
    val usable = candidates.filter { candidate -> !candidate.avatarUrl.isNullOrBlank() }
    val byDisplayName = indexCandidates(candidates = usable, key = { candidate -> candidate.displayName })
    val byNickname = indexCandidates(candidates = usable, key = { candidate -> candidate.nickname.orEmpty() })
    val matches = mutableMapOf<GitViewAuthor, GitViewAuthorMatch>()
    for (author in authors) {
        matchKnownUser(author = author, byDisplayName = byDisplayName, byNickname = byNickname)?.let { match ->
            matches[author] = match
        }
    }
    return matches
}

private fun indexCandidates(candidates: List<MentionCandidate>, key: (MentionCandidate) -> String): Map<String, List<MentionCandidate>> {
    val index = mutableMapOf<String, MutableList<MentionCandidate>>()
    for (candidate in candidates) {
        val normalized = normalizeAuthorName(value = key(candidate))
        if (normalized.isEmpty()) {
            continue
        }
        index.getOrPut(normalized) { mutableListOf() }.add(candidate)
    }
    return index
}

private fun matchKnownUser(
    author: GitViewAuthor,
    byDisplayName: Map<String, List<MentionCandidate>>,
    byNickname: Map<String, List<MentionCandidate>>
): GitViewAuthorMatch? {
    val normalizedName = normalizeAuthorName(value = author.name)
    val emailLocalPart = emailLocalPart(email = author.email)
    val tiers = listOf(
        if (normalizedName.isEmpty()) null else byDisplayName[normalizedName],
        if (normalizedName.isEmpty()) null else byNickname[normalizedName],
        if (emailLocalPart.isEmpty()) null else byNickname[emailLocalPart]
    )
    for (tier in tiers) {
        if (!tier.isNullOrEmpty()) {
            return matchFromTier(candidates = tier)
        }
    }
    return null
}

private fun emailLocalPart(email: String): String {
    val trimmed = email.trim()
    return normalizeAuthorName(value = trimmed.substringBeforeLast(delimiter = '@'))
}

private fun matchFromTier(candidates: List<MentionCandidate>): GitViewAuthorMatch? {
    val distinctAvatarUrls = candidates.mapNotNull { candidate -> candidate.avatarUrl?.takeIf { url -> url.isNotBlank() } }.distinct()
    if (distinctAvatarUrls.size != 1) {
        return null
    }
    return GitViewAuthorMatch(avatarUrl = distinctAvatarUrls.single(), displayName = candidates.first().displayName)
}

/**
 * The signed-in user's match: every author whose email equals [gitUserEmail] (trimmed, case-insensitive) gets
 * [currentUserAvatarUrl]. Empty when either value is null or blank.
 */
internal fun matchCurrentUser(
    authors: Collection<GitViewAuthor>,
    gitUserEmail: String?,
    currentUserAvatarUrl: String?
): Map<GitViewAuthor, GitViewAuthorMatch> {
    val email = gitUserEmail?.trim()?.takeIf { value -> value.isNotEmpty() } ?: return emptyMap()
    val avatarUrl = currentUserAvatarUrl?.trim()?.takeIf { value -> value.isNotEmpty() } ?: return emptyMap()
    val matches = mutableMapOf<GitViewAuthor, GitViewAuthorMatch>()
    for (author in authors) {
        if (author.email.trim().equals(other = email, ignoreCase = true)) {
            matches[author] = GitViewAuthorMatch(avatarUrl = avatarUrl, displayName = null)
        }
    }
    return matches
}