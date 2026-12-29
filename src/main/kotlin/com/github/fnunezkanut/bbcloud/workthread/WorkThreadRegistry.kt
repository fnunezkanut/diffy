package com.github.fnunezkanut.bbcloud.workthread

import java.nio.file.Path

/**
 * Reads and writes the Specy plans over a list of JSON rows, one per project root. Rows are keyed by the normalized
 * project root path; a malformed row is skipped on read and kept untouched on write.
 */
class WorkThreadRegistry(private val readRows: () -> List<String>, private val writeRows: (List<String>) -> Unit) {
    private val lock = Any()

    /** Stores [record], replacing a work thread with the same work tree path. */
    fun register(record: WorkThreadRecord) {
        val key = WorkThreadRecordCodec.normalizedPathText(path = record.worktreePath)
        synchronized(lock) {
            val kept = readRows().filterNot { row -> keyOf(row = row) == key }
            writeRows(kept + WorkThreadRecordCodec.encode(record = record))
        }
    }

    /** Removes the plan record of [worktreePath]; the plan file and its kiro-cli sessions are not touched. */
    fun remove(worktreePath: Path) {
        val key = WorkThreadRecordCodec.normalizedPathText(path = worktreePath)
        synchronized(lock) {
            val rows = readRows()
            val kept = rows.filterNot { row -> keyOf(row = row) == key }
            if (kept.size != rows.size) {
                writeRows(kept)
            }
        }
    }

    /** The work thread whose work tree is [worktreePath], or null. */
    fun find(worktreePath: Path): WorkThreadRecord? {
        val key = WorkThreadRecordCodec.normalizedPathText(path = worktreePath)
        return all().firstOrNull { record -> WorkThreadRecordCodec.normalizedPathText(path = record.worktreePath) == key }
    }

    /** Stores the kiro-cli session of the plan; does nothing when the plan is unknown. */
    fun updateKiroSession(worktreePath: Path, kiroSessionId: String?) {
        val record = find(worktreePath = worktreePath) ?: return
        register(record = record.copy(kiroSessionId = kiroSessionId))
    }

    /** Renames the plan of [worktreePath] to [name] (see [SpecyPlanName.withSlug]); does nothing when unknown. */
    fun rename(worktreePath: Path, name: String): WorkThreadRecord? {
        val record = find(worktreePath = worktreePath) ?: return null
        val renamed = record.copy(name = name)
        register(record = renamed)
        return renamed
    }

    /** Stores the kiro-cli model, effort and memory reflection the last turn used; does nothing when unknown. */
    fun updateKiroChoices(worktreePath: Path, modelId: String?, effort: String?, memoryReflection: Boolean?) {
        val record = find(worktreePath = worktreePath) ?: return
        register(record = record.copy(kiroModelId = modelId, kiroEffort = effort, kiroMemoryReflection = memoryReflection))
    }

    fun all(): List<WorkThreadRecord> {
        return readRows().mapNotNull { row -> WorkThreadRecordCodec.decode(row = row) }
    }

    private fun keyOf(row: String): String? {
        val record = WorkThreadRecordCodec.decode(row = row) ?: return null
        return WorkThreadRecordCodec.normalizedPathText(path = record.worktreePath)
    }

    companion object {
        fun getInstance(): WorkThreadRegistry {
            return WorkThreadRegistry(
                readRows = { DiffyWorkThreadRegistryState.getInstance().state.threads.toList() },
                writeRows = { rows ->
                    val state = DiffyWorkThreadRegistryState.getInstance()
                    // Assigning a new list marks the state as modified, so the platform saves it.
                    state.state.threads = rows.toMutableList()
                    state.markChanged()
                }
            )
        }
    }
}