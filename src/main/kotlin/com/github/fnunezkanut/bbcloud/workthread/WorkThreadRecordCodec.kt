package com.github.fnunezkanut.bbcloud.workthread

import com.intellij.openapi.diagnostic.logger
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.time.Instant

/**
 * Encodes a [WorkThreadRecord] as one JSON row of `bbcloud-work-threads.xml`. Decoding never throws: a malformed row
 * returns null and is skipped. Keys of older rows (the step and its times) are ignored.
 */
internal object WorkThreadRecordCodec {
    private val LOG = logger<WorkThreadRecordCodec>()

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = false
    }

    fun encode(record: WorkThreadRecord): String {
        val row = Row(
            name = record.name,
            branchName = record.branchName,
            worktreePath = normalizedPathText(path = record.worktreePath),
            sourceCheckoutRoot = normalizedPathText(path = record.sourceCheckoutRoot),
            repoSlug = record.repoSlug,
            workspace = record.workspace,
            createdAt = record.createdAt.toString(),
            startPoint = record.startPoint,
            fetchFailed = record.fetchFailed,
            kiroSessionId = record.kiroSessionId,
            kiroModelId = record.kiroModelId,
            kiroEffort = record.kiroEffort,
            kiroMemoryReflection = record.kiroMemoryReflection,
            planFileName = record.planFileName
        )
        return json.encodeToString(Row.serializer(), row)
    }

    fun decode(row: String): WorkThreadRecord? {
        return try {
            val decoded = json.decodeFromString(Row.serializer(), row)
            if (decoded.name.isBlank() || decoded.branchName.isBlank() || decoded.worktreePath.isBlank() ||
                decoded.sourceCheckoutRoot.isBlank() || decoded.repoSlug.isBlank()
            ) {
                LOG.debug("Skipping a work thread row with blank fields")
                return null
            }
            WorkThreadRecord(
                name = decoded.name,
                branchName = decoded.branchName,
                worktreePath = Path.of(decoded.worktreePath),
                sourceCheckoutRoot = Path.of(decoded.sourceCheckoutRoot),
                repoSlug = decoded.repoSlug,
                workspace = decoded.workspace,
                createdAt = Instant.parse(decoded.createdAt),
                startPoint = decoded.startPoint,
                fetchFailed = decoded.fetchFailed,
                kiroSessionId = decoded.kiroSessionId,
                kiroModelId = decoded.kiroModelId,
                kiroEffort = decoded.kiroEffort,
                kiroMemoryReflection = decoded.kiroMemoryReflection,
                planFileName = decoded.planFileName?.takeIf { name -> name.isNotBlank() }
            )
        } catch (exception: Exception) {
            LOG.debug("Skipping a malformed work thread row", exception)
            null
        }
    }

    /** The absolute, normalized form of [path] with forward slashes, used as the registry key. */
    fun normalizedPathText(path: Path): String {
        return path.toAbsolutePath().normalize().invariantSeparatorsPathString
    }

    @Serializable
    private data class Row(
        val name: String,
        val branchName: String,
        val worktreePath: String,
        val sourceCheckoutRoot: String,
        val repoSlug: String,
        val workspace: String? = null,
        val createdAt: String,
        val startPoint: String? = null,
        val fetchFailed: Boolean = false,
        val kiroSessionId: String? = null,
        val kiroModelId: String? = null,
        val kiroEffort: String? = null,
        val kiroMemoryReflection: Boolean? = null,
        val planFileName: String? = null
    )
}