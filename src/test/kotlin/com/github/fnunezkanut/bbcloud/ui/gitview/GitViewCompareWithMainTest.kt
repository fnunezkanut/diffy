package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.view.GitLogCommit
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefKind
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.time.Instant

@Tag("unit")
class GitViewCompareWithMainTest {
    private fun local(name: String, hash: String = "aaa1111", isHead: Boolean = false, upstream: String? = null, upstreamBranch: String? = null): GitRefEntry {
        return GitRefEntry(
            kind = GitRefKind.LOCAL,
            fullName = "refs/heads/$name",
            shortName = name,
            remote = null,
            targetHash = hash,
            isHead = isHead,
            upstream = upstream,
            ahead = 0,
            behind = 0,
            upstreamGone = false,
            upstreamRemote = upstream?.substringBefore('/'),
            upstreamBranch = upstreamBranch
        )
    }

    private fun remote(name: String, remote: String = "origin", hash: String = "bbb2222"): GitRefEntry {
        val shortName = "$remote/$name"
        return GitRefEntry(
            kind = GitRefKind.REMOTE,
            fullName = "refs/remotes/$shortName",
            shortName = shortName,
            remote = remote,
            targetHash = hash,
            isHead = false,
            upstream = null,
            ahead = 0,
            behind = 0,
            upstreamGone = false
        )
    }

    private fun tag(name: String, hash: String = "ccc3333"): GitRefEntry {
        return GitRefEntry(
            kind = GitRefKind.TAG,
            fullName = "refs/tags/$name",
            shortName = name,
            remote = null,
            targetHash = hash,
            isHead = false,
            upstream = null,
            ahead = 0,
            behind = 0,
            upstreamGone = false
        )
    }

    @Nested
    inner class Targets {
        @Test
        fun `localBranchCompareTarget - should capture the branch tip and name`() {
            // WHEN
            val target = localBranchCompareTarget(ref = local(name = "feature/login", hash = "deadbeef"))

            // THEN
            assertSoftly {
                target.kind shouldBe CompareWithMainTargetKind.LOCAL_BRANCH
                target.commitHash shouldBe "deadbeef"
                target.label shouldBe "feature/login"
                target.branchName shouldBe "feature/login"
            }
        }

        @Test
        fun `remoteBranchCompareTarget - should keep the full label and the branch without the remote`() {
            // WHEN
            val target = remoteBranchCompareTarget(ref = remote(name = "feature/login", remote = "upstream"))

            // THEN
            assertSoftly {
                target.kind shouldBe CompareWithMainTargetKind.REMOTE_BRANCH
                target.label shouldBe "upstream/feature/login"
                target.branchName shouldBe "feature/login"
            }
        }

        @Test
        fun `commitCompareTarget - should capture the hash and the short hash label`() {
            // GIVEN
            val commit = GitLogCommit(
                hash = "0123456789abcdef",
                parents = emptyList(),
                authorName = "A",
                authorEmail = "a@example.com",
                authorTime = Instant.fromEpochSeconds(0),
                subject = "subject",
                decorations = emptyList()
            )

            // WHEN
            val target = commitCompareTarget(commit = commit)

            // THEN
            assertSoftly {
                target.kind shouldBe CompareWithMainTargetKind.COMMIT
                target.commitHash shouldBe "0123456789abcdef"
                target.label shouldBe "0123456"
                target.branchName shouldBe null
            }
        }
    }

    @Nested
    inner class Offer {
        @Test
        fun `compareWithMainOffered - should offer feature branches local and remote`() {
            // THEN
            assertSoftly {
                compareWithMainOffered(ref = local(name = "feature/login")) shouldBe true
                compareWithMainOffered(ref = remote(name = "feature/login")) shouldBe true
            }
        }

        @Test
        fun `compareWithMainOffered - should hide the main branches and the remote head`() {
            // THEN
            assertSoftly {
                compareWithMainOffered(ref = local(name = "main")) shouldBe false
                compareWithMainOffered(ref = local(name = "master")) shouldBe false
                compareWithMainOffered(ref = remote(name = "main")) shouldBe false
                compareWithMainOffered(ref = remote(name = "master")) shouldBe false
                compareWithMainOffered(ref = remote(name = "HEAD")) shouldBe false
            }
        }

        @Test
        fun `compareWithMainOffered - should hide tags`() {
            // THEN
            compareWithMainOffered(ref = tag(name = "v1.0.0")) shouldBe false
        }

        @Test
        fun `compareWithMainOffered - should offer a branch whose path ends in main`() {
            // THEN
            compareWithMainOffered(ref = remote(name = "feature/main")) shouldBe true
        }
    }

    @Nested
    inner class ResolveMainRef {
        @Test
        fun `resolveMainRef - should prefer the remote tracking ref over the local branch`() {
            // GIVEN
            val refs = listOf(local(name = "main"), remote(name = "main"))

            // WHEN
            val found = resolveMainRef(mainBranchName = "main", refs = refs, preferredRemote = "origin")

            // THEN
            found shouldBe remote(name = "main")
        }

        @Test
        fun `resolveMainRef - should use the local branch when no remote has it`() {
            // GIVEN
            val refs = listOf(local(name = "main"), remote(name = "feature/login"))

            // WHEN
            val found = resolveMainRef(mainBranchName = "main", refs = refs, preferredRemote = "origin")

            // THEN
            found shouldBe local(name = "main")
        }

        @Test
        fun `resolveMainRef - should use another remote last`() {
            // GIVEN
            val refs = listOf(remote(name = "main", remote = "upstream"))

            // WHEN
            val found = resolveMainRef(mainBranchName = "main", refs = refs, preferredRemote = "origin")

            // THEN
            found shouldBe remote(name = "main", remote = "upstream")
        }

        @Test
        fun `resolveMainRef - should return null when no ref has the name`() {
            // GIVEN
            val refs = listOf(local(name = "master"))

            // WHEN
            val found = resolveMainRef(mainBranchName = "main", refs = refs, preferredRemote = "origin")

            // THEN
            found shouldBe null
        }

        @Test
        fun `resolveMainRef - should ignore tags and the remote head`() {
            // GIVEN
            val refs = listOf(tag(name = "main"), remote(name = "HEAD"))

            // WHEN
            val found = resolveMainRef(mainBranchName = "main", refs = refs, preferredRemote = "origin")

            // THEN
            found shouldBe null
        }
    }

    @Nested
    inner class Candidates {
        @Test
        fun `mainBranchCandidates - should list both standard names in preference order`() {
            // GIVEN
            val refs = listOf(local(name = "master"), local(name = "main"), local(name = "feature/login"))

            // WHEN
            val candidates = mainBranchCandidates(refs = refs)

            // THEN
            candidates shouldContainExactly listOf("main", "master")
        }

        @Test
        fun `mainBranchCandidates - should list the only standard name`() {
            // GIVEN
            val refs = listOf(local(name = "master"), local(name = "feature/login"))

            // WHEN
            val candidates = mainBranchCandidates(refs = refs)

            // THEN
            candidates shouldContainExactly listOf("master")
        }

        @Test
        fun `mainBranchCandidates - should put develop, trunk and the head upstream first without duplicates`() {
            // GIVEN
            val refs = listOf(
                local(name = "feature/login", isHead = true, upstream = "origin/feature/login", upstreamBranch = "feature/login"),
                remote(name = "feature/login"),
                local(name = "zeta"),
                local(name = "develop"),
                remote(name = "trunk"),
                local(name = "alpha")
            )

            // WHEN
            val candidates = mainBranchCandidates(refs = refs)

            // THEN
            candidates shouldContainExactly listOf("develop", "trunk", "feature/login", "zeta", "alpha")
        }

        @Test
        fun `mainBranchCandidates - should cap the general case at thirty`() {
            // GIVEN
            val refs = (1..40).map { index -> local(name = "feature/%02d".format(index)) }

            // WHEN
            val candidates = mainBranchCandidates(refs = refs)

            // THEN
            assertSoftly {
                candidates shouldHaveSize MAX_HEURISTIC_CANDIDATES
                candidates.first() shouldBe "feature/01"
                candidates.last() shouldBe "feature/30"
            }
        }

        @Test
        fun `mainBranchCandidates - should be empty without any branch`() {
            // GIVEN
            val refs = listOf(tag(name = "v1.0.0"), remote(name = "HEAD"))

            // WHEN
            val candidates = mainBranchCandidates(refs = refs)

            // THEN
            candidates shouldHaveSize 0
        }
    }

    @Nested
    inner class ChooseByMergeCounts {
        @Test
        fun `chooseByMergeCounts - should pick the most merges`() {
            // WHEN
            val chosen = chooseByMergeCounts(
                candidates = listOf("main", "master"),
                mergeCounts = mapOf("main" to 3, "master" to 40)
            )

            // THEN
            chosen shouldBe "master"
        }

        @Test
        fun `chooseByMergeCounts - should keep the earlier candidate on a tie`() {
            // WHEN
            val chosen = chooseByMergeCounts(
                candidates = listOf("main", "master"),
                mergeCounts = mapOf("main" to 7, "master" to 7)
            )

            // THEN
            chosen shouldBe "main"
        }

        @Test
        fun `chooseByMergeCounts - should let the only candidate win with no merges`() {
            // WHEN
            val chosen = chooseByMergeCounts(candidates = listOf("master"), mergeCounts = mapOf("master" to 0))

            // THEN
            chosen shouldBe "master"
        }

        @Test
        fun `chooseByMergeCounts - should return null without evidence`() {
            // WHEN
            val chosen = chooseByMergeCounts(
                candidates = listOf("develop", "trunk"),
                mergeCounts = mapOf("develop" to 0, "trunk" to 0)
            )

            // THEN
            chosen shouldBe null
        }

        @Test
        fun `chooseByMergeCounts - should treat a missing count as zero`() {
            // WHEN
            val chosen = chooseByMergeCounts(candidates = listOf("develop", "trunk"), mergeCounts = mapOf("trunk" to 2))

            // THEN
            chosen shouldBe "trunk"
        }
    }

    @Nested
    inner class Outcome {
        @Test
        fun `compareOutcome - should diff the merge base against the target since branching`() {
            // WHEN
            val outcome = compareOutcome(
                mode = CompareWithMainMode.SINCE_BRANCHING,
                targetHash = "bbb2222",
                mainHash = "aaa1111",
                mergeBase = "ccc3333"
            )

            // THEN
            val show = outcome.shouldBeInstanceOf<CompareWithMainOutcome.ShowChanges>()
            assertSoftly {
                show.baseHash shouldBe "ccc3333"
                show.baseIsMergeBase shouldBe true
            }
        }

        @Test
        fun `compareOutcome - should report a target already in main since branching`() {
            // WHEN
            val outcome = compareOutcome(
                mode = CompareWithMainMode.SINCE_BRANCHING,
                targetHash = "AAA1111",
                mainHash = "bbb2222",
                mergeBase = "aaa1111"
            )

            // THEN
            outcome shouldBe CompareWithMainOutcome.AlreadyInMain
        }

        @Test
        fun `compareOutcome - should report the main tip as already in main since branching`() {
            // WHEN
            val outcome = compareOutcome(
                mode = CompareWithMainMode.SINCE_BRANCHING,
                targetHash = "aaa1111",
                mainHash = "aaa1111",
                mergeBase = "aaa1111"
            )

            // THEN
            outcome shouldBe CompareWithMainOutcome.AlreadyInMain
        }

        @Test
        fun `compareOutcome - should report histories without a common ancestor`() {
            // WHEN
            val outcome = compareOutcome(
                mode = CompareWithMainMode.SINCE_BRANCHING,
                targetHash = "bbb2222",
                mainHash = "aaa1111",
                mergeBase = null
            )

            // THEN
            outcome shouldBe CompareWithMainOutcome.NoCommonHistory
        }

        @Test
        fun `compareOutcome - should diff the main tip against the target with main tip`() {
            // WHEN
            val outcome = compareOutcome(
                mode = CompareWithMainMode.WITH_MAIN_TIP,
                targetHash = "bbb2222",
                mainHash = "aaa1111",
                mergeBase = null
            )

            // THEN
            val show = outcome.shouldBeInstanceOf<CompareWithMainOutcome.ShowChanges>()
            assertSoftly {
                show.baseHash shouldBe "aaa1111"
                show.baseIsMergeBase shouldBe false
            }
        }

        @Test
        fun `compareOutcome - should report the same commit with main tip`() {
            // WHEN
            val outcome = compareOutcome(
                mode = CompareWithMainMode.WITH_MAIN_TIP,
                targetHash = "AAA1111",
                mainHash = "aaa1111",
                mergeBase = null
            )

            // THEN
            outcome shouldBe CompareWithMainOutcome.SameCommit
        }
    }

    @Nested
    inner class ComparePresentation {
        private fun message(key: String, params: List<Any>): String {
            return "$key:${params.joinToString(",")}"
        }

        @Test
        fun `compareSideTitles - should use the merge base and the target titles since branching`() {
            // GIVEN
            val target = localBranchCompareTarget(ref = local(name = "feature/x", hash = "abcdef1234567"))

            // WHEN
            val titles = compareSideTitles(
                mainShortName = "main",
                baseHash = "1234567abcdef",
                mode = CompareWithMainMode.SINCE_BRANCHING,
                target = target,
                message = ::message
            )

            // THEN
            assertSoftly {
                titles.left shouldBe "gitView.compareMain.side.mergeBase:main,1234567"
                titles.right shouldBe "gitView.compareMain.side.target:feature/x,abcdef1"
            }
        }

        @Test
        fun `compareSideTitles - should use the main tip title for the main tip comparison`() {
            // GIVEN
            val target = localBranchCompareTarget(ref = local(name = "feature/x", hash = "abcdef1234567"))

            // WHEN
            val titles = compareSideTitles(
                mainShortName = "main",
                baseHash = "1234567abcdef",
                mode = CompareWithMainMode.WITH_MAIN_TIP,
                target = target,
                message = ::message
            )

            // THEN
            titles.left shouldBe "gitView.compareMain.side.mainTip:main,1234567"
        }

        @Test
        fun `compareSideTitles - should use the merge base even when the hash is short`() {
            // GIVEN
            val target = localBranchCompareTarget(ref = local(name = "feature/x", hash = "abc"))

            // WHEN
            val titles = compareSideTitles(
                mainShortName = "trunk",
                baseHash = "abc",
                mode = CompareWithMainMode.SINCE_BRANCHING,
                target = target,
                message = ::message
            )

            // THEN
            assertSoftly {
                titles.left shouldBe "gitView.compareMain.side.mergeBase:trunk,abc"
                titles.right shouldBe "gitView.compareMain.side.target:feature/x,abc"
            }
        }

        @Test
        fun `compareTabTitleKey - should name the tab of both modes`() {
            // WHEN / THEN
            assertSoftly {
                compareTabTitleKey(mode = CompareWithMainMode.SINCE_BRANCHING) shouldBe "gitView.compareMain.toolWindow.tabTitle"
                compareTabTitleKey(mode = CompareWithMainMode.WITH_MAIN_TIP) shouldBe "gitView.compareMainTip.toolWindow.tabTitle"
            }
        }

        @Test
        fun `compareHeaderKey - should name the header of both modes`() {
            // WHEN / THEN
            assertSoftly {
                compareHeaderKey(mode = CompareWithMainMode.SINCE_BRANCHING) shouldBe "gitView.compareMain.toolWindow.header"
                compareHeaderKey(mode = CompareWithMainMode.WITH_MAIN_TIP) shouldBe "gitView.compareMainTip.toolWindow.header"
            }
        }
    }

    @Nested
    inner class RefreshedTarget {
        @Test
        fun `refreshedCompareTarget - should keep a commit target unchanged`() {
            // GIVEN
            val target = CompareWithMainTarget(
                kind = CompareWithMainTargetKind.COMMIT,
                commitHash = "abc1234",
                label = "abc1234",
                branchName = null
            )

            // WHEN
            val refreshed = refreshedCompareTarget(target = target, refs = emptyList())

            // THEN
            refreshed shouldBe target
        }

        @Test
        fun `refreshedCompareTarget - should read the current tip of a local branch`() {
            // GIVEN
            val target = localBranchCompareTarget(ref = local(name = "feature/x", hash = "old1234"))
            val refs = listOf(local(name = "feature/x", hash = "new5678"))

            // WHEN
            val refreshed = refreshedCompareTarget(target = target, refs = refs)

            // THEN
            assertSoftly {
                refreshed?.commitHash shouldBe "new5678"
                refreshed?.label shouldBe "feature/x"
            }
        }

        @Test
        fun `refreshedCompareTarget - should read the remote branch by its full label`() {
            // GIVEN
            val target = remoteBranchCompareTarget(ref = remote(name = "feature/x", hash = "old1234"))
            val refs = listOf(
                local(name = "feature/x", hash = "local999"),
                remote(name = "feature/x", hash = "new5678")
            )

            // WHEN
            val refreshed = refreshedCompareTarget(target = target, refs = refs)

            // THEN
            refreshed?.commitHash shouldBe "new5678"
        }

        @Test
        fun `refreshedCompareTarget - should be null when the branch is gone`() {
            // GIVEN
            val target = localBranchCompareTarget(ref = local(name = "feature/x", hash = "old1234"))
            val refs = listOf(local(name = "feature/other", hash = "new5678"))

            // WHEN
            val refreshed = refreshedCompareTarget(target = target, refs = refs)

            // THEN
            refreshed.shouldBeNull()
        }

        @Test
        fun `refreshedCompareTarget - should ignore a tag with the same name`() {
            // GIVEN
            val target = localBranchCompareTarget(ref = local(name = "feature/x", hash = "old1234"))
            val refs = listOf(tag(name = "feature/x", hash = "tag9999"))

            // WHEN
            val refreshed = refreshedCompareTarget(target = target, refs = refs)

            // THEN
            refreshed.shouldBeNull()
        }
    }
}