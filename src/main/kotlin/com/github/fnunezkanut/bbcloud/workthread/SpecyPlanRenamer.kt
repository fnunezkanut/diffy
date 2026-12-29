package com.github.fnunezkanut.bbcloud.workthread

import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.WriteIntentReadAction
import com.intellij.openapi.application.writeAction
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.vfs.LocalFileSystem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/**
 * Renames a plan when the user clicks Build Plan: `<timestamp>.plan.md` becomes `<timestamp>.<slug>.plan.md`, with
 * the slug from the plan ([SpecyPlanName.slugFromPlan]), and the record is renamed to match. An existing file is never
 * overwritten; a taken name gets a number at the end of the slug.
 */
class SpecyPlanRenamer(
    private val readPlan: (Path) -> String?,
    private val planFileExists: (Path) -> Boolean,
    private val moveFile: suspend (from: Path, to: Path) -> Unit,
    private val renameRecord: (worktreePath: Path, name: String) -> WorkThreadRecord?
) {
    /** The name [record] gets: its own when it already has a slug, or when its plan file has no Specy name. */
    fun targetName(record: WorkThreadRecord, projectRoot: Path): String {
        if (record.isImplementing || record.planFileName != null) {
            return record.name
        }
        val slug = readPlan(WorkThreadPlanFile.path(projectRoot = projectRoot, workThreadName = record.name))
            ?.let { content -> SpecyPlanName.slugFromPlan(content = content) }
            ?: SpecyPlanName.slugFromPlan(content = "")
        return SpecyPlanName.freeSlugName(base = record.name, slug = slug) { candidate ->
            planFileExists(WorkThreadPlanFile.path(projectRoot = projectRoot, workThreadName = candidate))
        }
    }

    /** Moves the plan file of [record] to [name] and renames the record. Throws [IOException] when the move fails. */
    suspend fun rename(record: WorkThreadRecord, projectRoot: Path, name: String): WorkThreadRecord {
        if (name == record.name) {
            return record
        }
        val from = WorkThreadPlanFile.path(projectRoot = projectRoot, workThreadName = record.name)
        val to = WorkThreadPlanFile.path(projectRoot = projectRoot, workThreadName = name)
        moveFile(from, to)
        LOG.info("Renamed the plan for Implement")
        return renameRecord(record.worktreePath, name) ?: record.copy(name = name)
    }

    companion object {
        private val LOG = logger<SpecyPlanRenamer>()

        fun production(): SpecyPlanRenamer {
            return SpecyPlanRenamer(
                readPlan = { path -> readOrNull(path = path) },
                planFileExists = { path -> Files.exists(path) },
                moveFile = { from, to -> moveThroughVfs(from = from, to = to) },
                renameRecord = { worktreePath, name -> WorkThreadRegistry.getInstance().rename(worktreePath = worktreePath, name = name) }
            )
        }

        private fun readOrNull(path: Path): String? {
            return try {
                if (Files.isRegularFile(path)) Files.readString(path) else null
            } catch (exception: IOException) {
                LOG.debug("Could not read the plan file to rename it", exception)
                null
            }
        }

        /**
         * Renames the file through the VFS, so an open editor tab follows it; saves pending edits first. Falls back to a
         * plain move when the VFS does not know the file.
         */
        private suspend fun moveThroughVfs(from: Path, to: Path) {
            val file = withContext(Dispatchers.IO) { LocalFileSystem.getInstance().refreshAndFindFileByNioFile(from) }
            if (file == null) {
                withContext(Dispatchers.IO) { Files.move(from, to) }
                return
            }
            val newName = to.fileName.toString()
            withContext(Dispatchers.EDT) {
                val manager = FileDocumentManager.getInstance()
                val document = manager.getCachedDocument(file)
                if (document != null) {
                    // saveDocument fires beforeAnyDocumentSaving, whose bridge calls invokeAndWait from a write action.
                    WriteIntentReadAction.run { manager.saveDocument(document) }
                }
                writeAction {
                    file.rename(SpecyPlanRenamer::class.java, newName)
                }
            }
        }
    }
}