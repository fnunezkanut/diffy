package com.github.fnunezkanut.bbcloud.git.view

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class PullRequestMergeSubjectsTest {
    @Nested
    inner class Recognized {
        @Test
        fun `bitbucket cloud subject - is a pull request merge`() {
            // GIVEN
            val subject = "Merged in feature/login (pull request #42)"

            // WHEN
            val result = PullRequestMergeSubjects.isPullRequestMerge(subject = subject)

            // THEN
            result shouldBe true
        }

        @Test
        fun `bitbucket data center subject - is a pull request merge`() {
            // GIVEN
            val subject = "Merge pull request #7 in PROJ/widgets from feature/login to main"

            // WHEN
            val result = PullRequestMergeSubjects.isPullRequestMerge(subject = subject)

            // THEN
            result shouldBe true
        }

        @Test
        fun `github subject - is a pull request merge`() {
            // GIVEN
            val subject = "Merge pull request #123 from acme/feature-login"

            // WHEN
            val result = PullRequestMergeSubjects.isPullRequestMerge(subject = subject)

            // THEN
            result shouldBe true
        }

        @Test
        fun `gitlab subject with quoted target - is a pull request merge`() {
            // GIVEN
            val subject = "Merge branch 'feature/login' into 'main'"

            // WHEN
            val result = PullRequestMergeSubjects.isPullRequestMerge(subject = subject)

            // THEN
            result shouldBe true
        }
    }

    @Nested
    inner class NotRecognized {
        @Test
        fun `plain merge of a branch - is not a pull request merge`() {
            PullRequestMergeSubjects.isPullRequestMerge(subject = "Merge branch 'feature/login'") shouldBe false
        }

        @Test
        fun `main merged into a branch - is not a pull request merge`() {
            PullRequestMergeSubjects.isPullRequestMerge(subject = "Merge branch 'main' into feature/login") shouldBe false
            PullRequestMergeSubjects.isPullRequestMerge(subject = "Merged main into feature/login") shouldBe false
        }

        @Test
        fun `remote tracking merge - is not a pull request merge`() {
            PullRequestMergeSubjects.isPullRequestMerge(subject = "Merge remote-tracking branch 'origin/main'") shouldBe false
        }

        @Test
        fun `subject that only mentions a pull request - is not a pull request merge`() {
            PullRequestMergeSubjects.isPullRequestMerge(subject = "Fix login (pull request comments)") shouldBe false
        }

        @Test
        fun `empty subject - is not a pull request merge`() {
            PullRequestMergeSubjects.isPullRequestMerge(subject = "") shouldBe false
        }

        @Test
        fun `revert of a pull request merge - is not a pull request merge`() {
            PullRequestMergeSubjects.isPullRequestMerge(subject = "Revert \"Merged in x (pull request #1)\"") shouldBe false
        }
    }
}