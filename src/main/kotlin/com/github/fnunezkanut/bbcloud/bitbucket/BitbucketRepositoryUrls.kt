package com.github.fnunezkanut.bbcloud.bitbucket

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URI

object BitbucketRepositoryUrls {
    private const val BITBUCKET_HOST = "bitbucket.org"
    private const val BITBUCKET_API_BASE = "https://api.bitbucket.org/2.0"
    private const val HTTPS_SCHEME = "https"
    private const val HTTPS_PORT = 443
    private const val DOWNLOADS_SEGMENT = "downloads"

    /** A Downloads web URL has exactly `{workspace}/{repo}/downloads/{file}` as its path. */
    private const val DOWNLOAD_URL_SEGMENT_COUNT = 4
    private const val DOWNLOAD_URL_DOWNLOADS_INDEX = 2

    /**
     * The web address of a file in the repository Downloads, `https://bitbucket.org/{workspace}/{repoSlug}/downloads/{fileName}`.
     *
     * Every segment is percent-encoded. This is the address written into comment Markdown: Bitbucket keeps it unchanged
     * and renders it for a signed-in browser session. It does not accept the API token, so Diffy fetches the same file
     * through [repositoryDownloadApiUrl] instead.
     */
    fun repositoryDownloadWebUrl(workspace: String, repoSlug: String, fileName: String): String {
        return HttpUrl.Builder()
            .scheme(HTTPS_SCHEME)
            .host(BITBUCKET_HOST)
            .addPathSegment(workspace)
            .addPathSegment(repoSlug)
            .addPathSegment(DOWNLOADS_SEGMENT)
            .addPathSegment(fileName)
            .build()
            .toString()
    }

    /**
     * Parses [url] as a repository Downloads web address and returns the file it names, or null when it is not one.
     *
     * Only the exact shape `https://bitbucket.org/{workspace}/{repo}/downloads/{file}` is accepted: HTTPS on port 443, the
     * host `bitbucket.org` (case-insensitive), four non-empty path segments with `downloads` third, and no query or
     * fragment. Anything else is rejected, including `http://`, `www.bitbucket.org`, `api.bitbucket.org`, Bitbucket's
     * own pasted-image URLs (`/repo/{uuid}/images/...`) and a trailing slash. The file name is decoded. Never throws.
     */
    fun parseRepositoryDownloadUrl(url: String): RepositoryDownloadRef? {
        val parsed = url.trim().toHttpUrlOrNull() ?: return null
        if (parsed.scheme != HTTPS_SCHEME || !parsed.host.equals(BITBUCKET_HOST, ignoreCase = true) || parsed.port != HTTPS_PORT) {
            return null
        }
        if (parsed.encodedQuery != null || parsed.encodedFragment != null) {
            return null
        }
        val segments = parsed.pathSegments
        if (segments.size != DOWNLOAD_URL_SEGMENT_COUNT || segments.any { segment -> segment.isEmpty() }) {
            return null
        }
        if (segments[DOWNLOAD_URL_DOWNLOADS_INDEX] != DOWNLOADS_SEGMENT) {
            return null
        }
        return RepositoryDownloadRef(workspace = segments[0], repoSlug = segments[1], fileName = segments[3])
    }

    /**
     * The API address of a Downloads file, `https://api.bitbucket.org/2.0/repositories/{ws}/{repo}/downloads/{file}`.
     * Unlike the web address it accepts the access token, and answers with a redirect to a signed storage URL.
     */
    fun repositoryDownloadApiUrl(ref: RepositoryDownloadRef): String {
        return buildDownloadsUploadUrl(workspace = ref.workspace, repoSlug = ref.repoSlug).toHttpUrl()
            .newBuilder()
            .addPathSegment(ref.fileName)
            .build()
            .toString()
    }

    /**
     * The upload address of the repository Downloads, `https://api.bitbucket.org/2.0/repositories/{ws}/{repo}/downloads`.
     * A multipart `POST` with the form field `files` stores a file there.
     */
    fun buildDownloadsUploadUrl(workspace: String, repoSlug: String): String {
        return BITBUCKET_API_BASE.toHttpUrl()
            .newBuilder()
            .addPathSegment(REPOSITORIES_SEGMENT)
            .addPathSegment(workspace)
            .addPathSegment(repoSlug)
            .addPathSegment(DOWNLOADS_SEGMENT)
            .build()
            .toString()
    }

    fun workspaceFromOrganizationUrl(organizationUrl: String): String? {
        val trimmed = organizationUrl.trim()
        if (trimmed.isEmpty()) {
            return null
        }
        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            return null
        }
        if (uri.scheme != "https" || uri.host?.lowercase() != BITBUCKET_HOST) {
            return null
        }
        return uri.path
            .trim('/')
            .split('/')
            .firstOrNull()
            ?.takeIf { it.isNotEmpty() }
    }

    fun repositoryWebUrl(organizationUrl: String, repoSlug: String): String? {
        val workspace = workspaceFromOrganizationUrl(organizationUrl) ?: return null
        // Delegate to the workspace-based overload so the URL shape has a single source of truth.
        return repositoryWebUrlForWorkspace(workspace = workspace, repoSlug = repoSlug)
    }

    /**
     * The repository web URL built from an explicit [workspace] and [repoSlug], `https://bitbucket.org/<workspace>/<slug>`.
     *
     * Unlike [repositoryWebUrl] the workspace is supplied directly rather than derived from the configured organization
     * URL, so the URL follows the repository actually being viewed. The Project tabs use this with the workspace resolved
     * from the checkout's git remote, which can differ from the configured workspace (for example a checkout whose origin
     * remote names a different Bitbucket workspace). Returns null when [workspace] or [repoSlug] is blank.
     */
    fun repositoryWebUrlForWorkspace(workspace: String, repoSlug: String): String? {
        if (workspace.isBlank() || repoSlug.isBlank()) {
            return null
        }
        return "https://$BITBUCKET_HOST/${workspace.trim()}/${repoSlug.trim()}"
    }

    fun pullRequestDiffUrl(organizationUrl: String, repoSlug: String, pullRequestId: Long): String? {
        val repositoryUrl = repositoryWebUrl(organizationUrl = organizationUrl, repoSlug = repoSlug) ?: return null
        return "$repositoryUrl/pull-requests/$pullRequestId/diff"
    }

    /**
     * The pull request web page URL, `https://bitbucket.org/<workspace>/<slug>/pull-requests/<id>`.
     *
     * Unlike [pullRequestDiffUrl] this points at the pull request overview page rather than its diff, which is what the
     * worktree banner's `pr#<id>` link opens. Returns null when the organization URL is not a Bitbucket Cloud
     * organization URL or the repository slug is blank.
     */
    fun pullRequestWebUrl(organizationUrl: String, repoSlug: String, pullRequestId: Long): String? {
        val repositoryUrl = repositoryWebUrl(organizationUrl = organizationUrl, repoSlug = repoSlug) ?: return null
        return "$repositoryUrl/pull-requests/$pullRequestId"
    }

    /**
     * The pull request diff URL anchored at a single file, `…/pull-requests/{id}/diff#chg-{path}`.
     *
     * Bitbucket anchors a file in its diff view with the raw repository path. The path is therefore not URL-encoded.
     *
     * When [fileRelativePath] is null or blank, the plain diff URL is returned.
     */
    fun pullRequestDiffUrl(organizationUrl: String, repoSlug: String, pullRequestId: Long, fileRelativePath: String?): String? {
        val diffUrl = pullRequestDiffUrl(
            organizationUrl = organizationUrl,
            repoSlug = repoSlug,
            pullRequestId = pullRequestId
        ) ?: return null
        val path = fileRelativePath?.trim()?.trimStart('/')?.takeIf { it.isNotEmpty() } ?: return diffUrl
        return "$diffUrl#chg-$path"
    }

    /**
     * The workspace-wide overview page, `…/<workspace>/workspace/overview`, which is what the Other Projects tab
     * points at in its header. Unlike [repositoryWebUrl] this does not need a repository slug, since every repository
     * of the workspace is a step in that page. The workspace is only used to validate that [organizationUrl] is a
     * Bitbucket Cloud organization URL; the overview path is appended to the URL itself.
     */
    fun workspaceOverviewUrl(organizationUrl: String): String? {
        workspaceFromOrganizationUrl(organizationUrl) ?: return null
        val orgBase = organizationUrl.trim().trimEnd('/')
        return "$orgBase/workspace/overview"
    }

    /**
     * The repository slug a pull request link points at, or null when [href] is not one. Both link shapes
     * Bitbucket hands out are recognised: the API one, `/2.0/repositories/{workspace}/{repo_slug}/pullrequests/{id}`,
     * and the browser one, `https://bitbucket.org/{workspace}/{repo_slug}/pull-requests/{id}`.
     *
     * The workspace-wide pull request listing puts no repository on the pull request itself, so this is how the
     * repository behind a row is recovered. Each shape has to carry both of its markers before the segment in
     * between is read as a slug, so an unrelated link that happens to mention a repository is not mistaken for one.
     */
    fun repoSlugFromPullRequestLink(href: String): String? {
        val segments = pathSegments(href)
        val repositoriesIndex = segments.indexOf(REPOSITORIES_SEGMENT)
        if (repositoriesIndex >= 0 && segments.contains(API_PULL_REQUESTS_SEGMENT)) {
            // The workspace sits between `repositories` and the slug, so the slug is two segments further along.
            return segments.getOrNull(repositoriesIndex + WORKSPACE_THEN_SLUG_OFFSET)?.takeIf { it.isNotBlank() }
        }
        val webPullRequestsIndex = segments.indexOf(WEB_PULL_REQUESTS_SEGMENT)
        if (webPullRequestsIndex < 1) {
            return null
        }
        return segments[webPullRequestsIndex - 1].takeIf { it.isNotBlank() }
    }

    private fun pathSegments(href: String): List<String> {
        val trimmed = href.trim()
        if (trimmed.isEmpty()) {
            return emptyList()
        }
        val path = runCatching { URI(trimmed).path }.getOrNull() ?: return emptyList()
        return path.trim('/').split('/').filter { segment -> segment.isNotEmpty() }
    }

    private const val REPOSITORIES_SEGMENT = "repositories"

    private const val API_PULL_REQUESTS_SEGMENT = "pullrequests"

    private const val WEB_PULL_REQUESTS_SEGMENT = "pull-requests"

    /** How many segments separate `repositories` from the slug in the API link: the workspace sits in between. */
    private const val WORKSPACE_THEN_SLUG_OFFSET = 2
}