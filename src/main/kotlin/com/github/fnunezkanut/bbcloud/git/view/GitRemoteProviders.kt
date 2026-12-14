package com.github.fnunezkanut.bbcloud.git.view

/**
 * Works out which hosting service a git remote URL points at. The parse is structural and never throws. URLs may carry
 * credentials, so callers must not log them.
 */
object GitRemoteProviders {
    private val SCHEMES = setOf("https", "http", "ssh", "git", "git+ssh", "ssh+git")
    private const val SCHEME_SEPARATOR = "://"

    /** The lowercase host of [url] (scheme or SCP form), or null for local paths and unsupported schemes. */
    fun hostOf(url: String): String? {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) {
            return null
        }
        val rawHost = if (trimmed.contains(SCHEME_SEPARATOR)) schemeHost(url = trimmed) else scpHost(url = trimmed)
        val host = rawHost?.lowercase()?.trim()?.trimEnd('.')
        return host?.takeIf { value -> value.isNotEmpty() }
    }

    fun providerOf(url: String): GitRemoteProvider {
        val host = hostOf(url = url) ?: return GitRemoteProvider.OTHER
        val byDomain = providerOfDomain(host = host)
        if (byDomain != null) {
            return byDomain
        }
        return providerOfLabels(host = host)
    }

    /**
     * The provider the Remotes header stands for: the one every remote with a URL agrees on, otherwise
     * [GitRemoteProvider.OTHER] (no URL, an unknown host, or mixed services).
     */
    fun sectionProvider(remoteUrls: Map<String, List<String>>): GitRemoteProvider {
        val providers = remoteUrls.values.flatten().map { url -> providerOf(url = url) }.toSet()
        return providers.singleOrNull() ?: GitRemoteProvider.OTHER
    }

    private fun schemeHost(url: String): String? {
        val scheme = url.substringBefore(SCHEME_SEPARATOR).lowercase()
        if (scheme !in SCHEMES) {
            return null
        }
        val authority = url.substringAfter(SCHEME_SEPARATOR).substringBefore('/')
        val hostAndPort = authority.substringAfterLast('@')
        if (hostAndPort.startsWith("[")) {
            return hostAndPort.substringAfter('[').substringBefore(']')
        }
        return hostAndPort.substringBefore(':')
    }

    private fun scpHost(url: String): String? {
        val colonIndex = url.indexOf(':')
        if (colonIndex < 0) {
            return null
        }
        val slashIndex = url.indexOf('/')
        if (slashIndex in 0 until colonIndex) {
            return null
        }
        val host = url.substring(0, colonIndex).substringAfterLast('@')
        return host.takeIf { value -> value.length > 1 }
    }

    private fun providerOfDomain(host: String): GitRemoteProvider? {
        return when {
            isDomainOrSubdomain(host = host, domain = "bitbucket.org") -> {
                GitRemoteProvider.BITBUCKET
            }
            isDomainOrSubdomain(host = host, domain = "github.com") || host.endsWith(".ghe.com") -> {
                GitRemoteProvider.GITHUB
            }
            isDomainOrSubdomain(host = host, domain = "gitlab.com") -> {
                GitRemoteProvider.GITLAB
            }
            else -> {
                null
            }
        }
    }

    private fun isDomainOrSubdomain(host: String, domain: String): Boolean {
        return host == domain || host.endsWith(".$domain")
    }

    /** Self-hosted servers and SSH config aliases: `bitbucket.example.com`, `github.com-work`, `gitlab-personal`. */
    private fun providerOfLabels(host: String): GitRemoteProvider {
        val labels = host.split('.', '-').toSet()
        return when {
            "bitbucket" in labels -> {
                GitRemoteProvider.BITBUCKET
            }
            "github" in labels -> {
                GitRemoteProvider.GITHUB
            }
            "gitlab" in labels -> {
                GitRemoteProvider.GITLAB
            }
            else -> {
                GitRemoteProvider.OTHER
            }
        }
    }
}