package com.github.fnunezkanut.bbcloud.workthread

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.time.Instant

@Tag("unit")
class WorkThreadRecordCodecTest {
    private val record = WorkThreadRecord(
        name = "PROJ-482_login-fix",
        branchName = "PROJ-482_login-fix",
        worktreePath = Path.of("/home/dev/projects/.worktrees/my-repo--PROJ-482_login-fix"),
        sourceCheckoutRoot = Path.of("/home/dev/projects/my-repo"),
        repoSlug = "my-repo",
        workspace = "acme-workspace",
        createdAt = Instant.parse("2026-12-24T10:00:00Z"),
        startPoint = "origin/main",
        fetchFailed = true
    )

    @Test
    fun `encode and decode - should round trip a record`() {
        // WHEN
        val decoded = WorkThreadRecordCodec.decode(row = WorkThreadRecordCodec.encode(record = record))

        // THEN
        decoded shouldBe record
    }

    @Test
    fun `encode and decode - should round trip the kiro-cli session and choices`() {
        // GIVEN
        val withKiro = record.copy(kiroSessionId = "sess_1", kiroModelId = "opus", kiroEffort = "high", kiroMemoryReflection = false)

        // WHEN
        val decoded = WorkThreadRecordCodec.decode(row = WorkThreadRecordCodec.encode(record = withKiro))

        // THEN
        decoded shouldBe withKiro
    }

    @Test
    fun `decode - should skip malformed rows`() {
        // GIVEN
        val encoded = WorkThreadRecordCodec.encode(record = record)

        // WHEN / THEN
        assertSoftly {
            WorkThreadRecordCodec.decode(row = "not json") shouldBe null
            WorkThreadRecordCodec.decode(row = encoded.replace("\"name\":\"PROJ-482_login-fix\"", "\"name\":\" \"")) shouldBe null
            WorkThreadRecordCodec.decode(row = encoded.replace("2026-12-24T10:00:00Z", "yesterday")) shouldBe null
        }
    }

    @Test
    fun `decode - should read rows written without the start point and fetch fields`() {
        // GIVEN a row from before the two fields existed
        val row = "{\"name\":\"login-fix\",\"branchName\":\"login-fix\",\"worktreePath\":\"/home/dev/.worktrees/my-repo--login-fix\"," +
            "\"sourceCheckoutRoot\":\"/home/dev/my-repo\",\"repoSlug\":\"my-repo\",\"step\":\"Plan\",\"createdAt\":\"2026-12-24T10:00:00Z\"}"

        // WHEN
        val decoded = WorkThreadRecordCodec.decode(row = row)

        // THEN
        assertSoftly {
            decoded?.name shouldBe "login-fix"
            decoded?.startPoint shouldBe null
            decoded?.fetchFailed shouldBe false
            decoded?.kiroSessionId shouldBe null
            decoded?.kiroMemoryReflection shouldBe null
        }
    }

    @Test
    fun `decode - should ignore the step and stage times of older rows and never write them`() {
        // GIVEN a row written by the earlier Specy, with its step and stage times
        val row = WorkThreadRecordCodec.encode(record = record).dropLast(1) +
            ",\"step\":\"Implement\",\"planAt\":\"2026-12-27T20:11:35Z\",\"clarifiedAt\":\"x\",\"implementedAt\":\"2026-12-27T22:30:05Z\"}"

        // WHEN
        val decoded = WorkThreadRecordCodec.decode(row = row)
        val written = decoded?.let { found -> WorkThreadRecordCodec.encode(record = found) }.orEmpty()

        // THEN
        assertSoftly {
            decoded shouldBe record
            written.contains("step") shouldBe false
            written.contains("planAt") shouldBe false
            written.contains("implementedAt") shouldBe false
        }
    }

    @Test
    fun `encode and decode - should round trip the plan file name and read older rows without it`() {
        // GIVEN
        val continued = record.copy(name = "notes", planFileName = "notes.md")
        val older = WorkThreadRecordCodec.encode(record = record)

        // WHEN
        val decoded = WorkThreadRecordCodec.decode(row = WorkThreadRecordCodec.encode(record = continued))
        val decodedOlder = WorkThreadRecordCodec.decode(row = older)

        // THEN
        assertSoftly {
            decoded shouldBe continued
            decodedOlder?.planFileName shouldBe null
            older.contains("planFileName") shouldBe false
        }
    }
}