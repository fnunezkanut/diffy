package com.github.fnunezkanut.bbcloud.workthread

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.time.Instant

@Tag("unit")
class WorkThreadRegistryTest {
    private var rows: List<String> = listOf("not json")
    private val registry = WorkThreadRegistry(readRows = { rows }, writeRows = { written -> rows = written })

    private fun record(name: String): WorkThreadRecord {
        return WorkThreadRecord(
            name = name,
            branchName = name,
            worktreePath = Path.of("/home/dev/.worktrees/my-repo--$name"),
            sourceCheckoutRoot = Path.of("/home/dev/my-repo"),
            repoSlug = "my-repo",
            workspace = null,
            createdAt = Instant.parse("2026-12-24T10:00:00Z"),
            startPoint = "main",
            fetchFailed = false
        )
    }

    private val path = Path.of("/home/dev/.worktrees/my-repo--first")

    @Test
    fun `register - should add records, replace by work tree path and ignore malformed rows`() {
        // GIVEN
        registry.register(record = record(name = "first"))
        registry.register(record = record(name = "second"))

        // WHEN
        registry.register(record = record(name = "first").copy(kiroSessionId = "sess_1"))

        // THEN
        assertSoftly {
            registry.all() shouldHaveSize 2
            registry.find(worktreePath = path)?.kiroSessionId shouldBe "sess_1"
            rows.first() shouldBe "not json"
        }
    }

    @Test
    fun `rename - should rename a known plan and ignore unknown ones`() {
        // GIVEN
        registry.register(record = record(name = "first").copy(kiroSessionId = "sess_1"))

        // WHEN
        val renamed = registry.rename(worktreePath = Path.of("/home/dev/.worktrees/my-repo--first/"), name = "20261228-091530.AddLoginRetry")
        val missing = registry.rename(worktreePath = Path.of("/home/dev/.worktrees/missing"), name = "x")

        // THEN
        assertSoftly {
            renamed?.name shouldBe "20261228-091530.AddLoginRetry"
            registry.find(worktreePath = path) shouldBe renamed
            registry.find(worktreePath = path)?.kiroSessionId shouldBe "sess_1"
            missing shouldBe null
            registry.all() shouldHaveSize 1
        }
    }

    @Test
    fun `updateKiroSession and updateKiroChoices - should store the last turn of a known plan and ignore unknown ones`() {
        // GIVEN
        registry.register(record = record(name = "first"))
        val missing = Path.of("/home/dev/.worktrees/missing")

        // WHEN
        registry.updateKiroSession(worktreePath = path, kiroSessionId = "sess_1")
        registry.updateKiroChoices(worktreePath = path, modelId = "opus", effort = "high", memoryReflection = true)
        registry.updateKiroSession(worktreePath = missing, kiroSessionId = "x")

        // THEN
        val stored = registry.find(worktreePath = path)
        assertSoftly {
            stored?.kiroSessionId shouldBe "sess_1"
            stored?.kiroModelId shouldBe "opus"
            stored?.kiroEffort shouldBe "high"
            stored?.kiroMemoryReflection shouldBe true
            registry.all() shouldHaveSize 1
        }
    }

    @Test
    fun `remove - should drop only the plan of that project root`() {
        // GIVEN
        registry.register(record = record(name = "first"))
        registry.register(record = record(name = "second"))

        // WHEN
        registry.remove(worktreePath = path)

        // THEN
        assertSoftly {
            registry.find(worktreePath = path) shouldBe null
            registry.all().map { stored -> stored.name } shouldBe listOf("second")
            rows.first() shouldBe "not json"
        }
    }
}