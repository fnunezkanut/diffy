package com.github.fnunezkanut.bbcloud.git.view

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class GitRemoteProvidersTest {
    @Nested
    inner class HostOf {
        @Test
        fun `hostOf - should read the host of an scp style url`() {
            // GIVEN
            val url = "git@bitbucket.org:example-workspace/example-repo.git"

            // WHEN
            val host = GitRemoteProviders.hostOf(url = url)

            // THEN
            host shouldBe "bitbucket.org"
        }

        @Test
        fun `hostOf - should drop credentials and port of a scheme url`() {
            // GIVEN
            val urls = listOf(
                "ssh://git@host.example.com:7999/x/y.git",
                "https://user:secret@host.example.com/x/y.git",
                "http://HOST.example.com./x/y"
            )

            // WHEN
            val hosts = urls.map { url -> GitRemoteProviders.hostOf(url = url) }

            // THEN
            hosts shouldBe listOf("host.example.com", "host.example.com", "host.example.com")
        }

        @Test
        fun `hostOf - should read an ipv6 host`() {
            // GIVEN
            val url = "ssh://git@[::1]:22/x/y.git"

            // WHEN
            val host = GitRemoteProviders.hostOf(url = url)

            // THEN
            host shouldBe "::1"
        }

        @Test
        fun `hostOf - should return null for local paths and unsupported schemes`() {
            // GIVEN
            val urls = listOf("", "file:///tmp/repo", "/local/path", "../relative", "C:\\repo", "plain")

            // WHEN
            val hosts = urls.map { url -> GitRemoteProviders.hostOf(url = url) }

            // THEN
            hosts shouldBe listOf(null, null, null, null, null, null)
        }
    }

    @Nested
    inner class ProviderOf {
        @Test
        fun `providerOf - should detect bitbucket hosts`() {
            // GIVEN
            val urls = listOf(
                "git@bitbucket.org:x/y.git",
                "git@ssh.bitbucket.org:x/y.git",
                "https://altssh.bitbucket.org/x/y",
                "https://bitbucket.example.com/scm/x/y.git",
                "git@bitbucket-personal:x/y.git"
            )

            // WHEN
            val providers = urls.map { url -> GitRemoteProviders.providerOf(url = url) }.toSet()

            // THEN
            providers shouldBe setOf(GitRemoteProvider.BITBUCKET)
        }

        @Test
        fun `providerOf - should detect github hosts`() {
            // GIVEN
            val urls = listOf(
                "git@github.com:x/y.git",
                "ssh://git@ssh.github.com:443/x/y.git",
                "https://example.ghe.com/x/y",
                "https://github.example.com/x/y",
                "git@github.com-work:x/y.git",
                "https://GitHub.com/x/y"
            )

            // WHEN
            val providers = urls.map { url -> GitRemoteProviders.providerOf(url = url) }.toSet()

            // THEN
            providers shouldBe setOf(GitRemoteProvider.GITHUB)
        }

        @Test
        fun `providerOf - should detect gitlab hosts`() {
            // GIVEN
            val urls = listOf("git@gitlab.com:x/y.git", "https://gitlab.example.com/x/y.git")

            // WHEN
            val providers = urls.map { url -> GitRemoteProviders.providerOf(url = url) }.toSet()

            // THEN
            providers shouldBe setOf(GitRemoteProvider.GITLAB)
        }

        @Test
        fun `providerOf - should return other for unknown hosts and local paths`() {
            // GIVEN
            val urls = listOf("https://git.example.com/x/y", "/local/path", "https://notgithub.example.com/x/y")

            // WHEN
            val providers = urls.map { url -> GitRemoteProviders.providerOf(url = url) }.toSet()

            // THEN
            providers shouldBe setOf(GitRemoteProvider.OTHER)
        }
    }

    @Nested
    inner class SectionProvider {
        @Test
        fun `sectionProvider - should be other without remotes`() {
            // GIVEN
            val remotes = emptyMap<String, List<String>>()

            // WHEN
            val provider = GitRemoteProviders.sectionProvider(remoteUrls = remotes)

            // THEN
            provider shouldBe GitRemoteProvider.OTHER
        }

        @Test
        fun `sectionProvider - should use the provider all remotes share`() {
            // GIVEN
            val remotes = mapOf(
                "origin" to listOf("git@github.com:x/y.git"),
                "upstream" to listOf("https://github.com/z/y.git")
            )

            // WHEN
            val provider = GitRemoteProviders.sectionProvider(remoteUrls = remotes)

            // THEN
            provider shouldBe GitRemoteProvider.GITHUB
        }

        @Test
        fun `sectionProvider - should be other for mixed services`() {
            // GIVEN
            val remotes = mapOf(
                "origin" to listOf("git@bitbucket.org:x/y.git"),
                "mirror" to listOf("git@github.com:x/y.git")
            )

            // WHEN
            val provider = GitRemoteProviders.sectionProvider(remoteUrls = remotes)

            // THEN
            provider shouldBe GitRemoteProvider.OTHER
        }

        @Test
        fun `sectionProvider - should be other when one remote is unknown`() {
            // GIVEN
            val remotes = mapOf(
                "origin" to listOf("git@gitlab.com:x/y.git"),
                "other" to listOf("https://git.example.com/x/y")
            )

            // WHEN
            val provider = GitRemoteProviders.sectionProvider(remoteUrls = remotes)

            // THEN
            provider shouldBe GitRemoteProvider.OTHER
        }

        @Test
        fun `sectionProvider - should ignore a remote without urls`() {
            // GIVEN
            val remotes = mapOf("origin" to listOf("git@bitbucket.org:x/y.git"), "empty" to emptyList())

            // WHEN
            val provider = GitRemoteProviders.sectionProvider(remoteUrls = remotes)

            // THEN
            provider shouldBe GitRemoteProvider.BITBUCKET
        }
    }
}