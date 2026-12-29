package com.github.fnunezkanut.bbcloud.workthread

import com.intellij.openapi.application.PathManager
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.util.io.NioFiles
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/**
 * Keeps the files attached to Specy prompts where kiro-cli can read them later. A file inside the project stays where it is;
 * a file from outside is copied into `<tempRoot>/diffy-specy-attachments/<plan timestamp>/`, so the project stays clean.
 */
class SpecyPromptAttachmentStore(
    private val tempRoot: Path,
    private val copy: (Path, Path) -> Unit = { source, target -> Files.copy(source, target) },
    private val size: (Path) -> Long = { Files.size(it) }
) {
    /** The folder holding the copies for the plan file [planFileName]. */
    fun folder(planFileName: String): Path {
        return tempRoot.resolve(FOLDER_NAME).resolve(folderName(planFileName = planFileName))
    }

    /**
     * The folder name of a plan file: its `yyyyMMdd-HHmmss` prefix (with the optional `-n`), so renaming the plan keeps the
     * folder, or the file name without `.plan.md` or `.md` for older names.
     */
    fun folderName(planFileName: String): String {
        val prefix = TIMESTAMP_PREFIX.find(planFileName)
        if (prefix != null) {
            return prefix.value
        }
        return planFileName.removeSuffix(".plan.md").removeSuffix(".md")
    }

    /** Deletes the folder of [planFileName] unless one of [otherPlanFileNames] shares it. Failures only log. */
    fun deleteFolder(planFileName: String, otherPlanFileNames: List<String>) {
        val name = folderName(planFileName = planFileName)
        if (otherPlanFileNames.any { folderName(planFileName = it) == name }) {
            return
        }
        val folder = folder(planFileName = planFileName)
        try {
            if (Files.exists(folder)) {
                NioFiles.deleteRecursively(folder)
            }
        } catch (e: IOException) {
            LOG.warn("Could not delete the attachments folder of a deleted plan", e)
        }
    }

    /**
     * Resolves [files] to the paths kiro-cli reads. Call it off the EDT: it copies files.
     */
    fun prepare(projectRoot: Path, planFileName: String, files: List<Path>): SpecyAttachmentPrepareResult {
        val root = projectRoot.toAbsolutePath().normalize()
        val kept = mutableListOf<SpecyPromptAttachment>()
        var missing = 0
        var tooLarge = 0
        var failed = 0
        for (file in files) {
            val source = file.toAbsolutePath().normalize()
            val name = source.fileName.toString()
            try {
                if (!Files.isRegularFile(source)) {
                    missing++
                } else if (source.startsWith(root)) {
                    kept.add(attachment(path = source, name = name))
                } else if (size(source) > SpecyPromptAttachmentPolicy.MAX_COPY_BYTES) {
                    tooLarge++
                } else {
                    val target = uniqueTarget(folder = folder(planFileName = planFileName), name = name)
                    Files.createDirectories(target.parent)
                    copy(source, target)
                    kept.add(attachment(path = target, name = name))
                    deleteDropTempFile(source = source)
                }
            } catch (e: IOException) {
                LOG.debug("Could not copy a prompt attachment", e)
                failed++
            }
        }
        LOG.debug("Prepared ${kept.size} prompt attachments (missing $missing, too large $tooLarge, failed $failed)")
        return SpecyAttachmentPrepareResult(
            attachments = kept,
            skippedMissing = missing,
            skippedTooLarge = tooLarge,
            failed = failed
        )
    }

    private fun attachment(path: Path, name: String): SpecyPromptAttachment {
        return SpecyPromptAttachment(
            path = path,
            displayName = name,
            mimeType = SpecyPromptAttachmentPolicy.mimeTypeOf(fileName = name)
        )
    }

    private fun uniqueTarget(folder: Path, name: String): Path {
        var candidate = folder.resolve(name)
        val stem = name.substringBeforeLast(delimiter = ".", missingDelimiterValue = name).ifEmpty { name }
        val extension = if (stem.length < name.length) name.substring(stem.length) else ""
        var counter = 2
        while (Files.exists(candidate)) {
            candidate = folder.resolve("$stem ($counter)$extension")
            counter++
        }
        return candidate
    }

    // Best effort: temp PNGs made for dropped or pasted image data are only needed until they are copied.
    private fun deleteDropTempFile(source: Path) {
        if (source.fileName.toString().startsWith(DROP_TEMP_PREFIX)) {
            try {
                Files.deleteIfExists(source)
            } catch (e: IOException) {
                LOG.debug("Could not delete a temporary dropped image", e)
            }
        }
    }

    companion object {
        const val DROP_TEMP_PREFIX = "diffy-specy-"
        private const val FOLDER_NAME = "diffy-specy-attachments"
        private val TIMESTAMP_PREFIX = Regex("^\\d{8}-\\d{6}(-\\d+)?")
        private val LOG = logger<SpecyPromptAttachmentStore>()

        fun production(): SpecyPromptAttachmentStore {
            return SpecyPromptAttachmentStore(tempRoot = Path.of(PathManager.getTempPath()))
        }
    }
}