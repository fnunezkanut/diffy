package com.github.fnunezkanut.bbcloud.workthread

import com.intellij.openapi.diagnostic.logger
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import kotlin.time.Instant

/**
 * Lists the plan files of a project for "Continue existing sessions": every Markdown file directly in `.agents/plans/`,
 * newest first. It reads names and last-modified times only, never the files, because it runs every 2 seconds.
 */
class SpecyPlanList(private val listMarkdownFiles: (Path) -> List<Path>, private val lastModified: (Path) -> Instant?, private val timeZone: () -> TimeZone) {
    /** The plan files of [projectRoot], newest first; empty when the folder is missing or unreadable. */
    fun read(projectRoot: Path): List<SpecyPlanEntry> {
        val zone = timeZone()
        return listMarkdownFiles(WorkThreadPlanFile.plansFolder(projectRoot = projectRoot))
            .map { path -> entryOf(path = path, timeZone = zone) }
            .sortedWith(compareByDescending<SpecyPlanEntry> { entry -> entry.time }.thenByDescending { entry -> entry.fileName })
    }

    private fun entryOf(path: Path, timeZone: TimeZone): SpecyPlanEntry {
        val fileName = path.fileName.toString()
        val identity = SpecyPlanName.identityOf(fileName = fileName)
        val time = SpecyPlanName.timestampOf(fileName = fileName, timeZone = timeZone)
            ?: lastModified(path)
            ?: Instant.fromEpochMilliseconds(epochMilliseconds = 0)
        return SpecyPlanEntry(path = path, fileName = fileName, recordName = identity.recordName, planFileName = identity.planFileName, time = time)
    }

    companion object {
        private val LOG = logger<SpecyPlanList>()
        private const val MARKDOWN_SUFFIX = ".md"

        fun production(): SpecyPlanList {
            return SpecyPlanList(
                listMarkdownFiles = { folder -> markdownFiles(folder = folder) },
                lastModified = { path -> lastModifiedOrNull(path = path) },
                timeZone = { TimeZoneContext.System.currentTimeZone() }
            )
        }

        private fun markdownFiles(folder: Path): List<Path> {
            if (!Files.isDirectory(folder)) {
                return emptyList()
            }
            return try {
                Files.newDirectoryStream(folder).use { stream ->
                    stream.filter { path ->
                        path.fileName.toString().endsWith(MARKDOWN_SUFFIX, ignoreCase = true) &&
                            Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                    }
                }
            } catch (exception: IOException) {
                LOG.debug("Could not list the plan files", exception)
                emptyList()
            }
        }

        private fun lastModifiedOrNull(path: Path): Instant? {
            return try {
                Instant.fromEpochMilliseconds(epochMilliseconds = Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS).toMillis())
            } catch (exception: IOException) {
                LOG.debug("Could not read the last-modified time of a plan file", exception)
                null
            }
        }
    }
}