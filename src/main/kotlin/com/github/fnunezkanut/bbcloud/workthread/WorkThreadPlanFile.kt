package com.github.fnunezkanut.bbcloud.workthread

import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

/**
 * The plan file of a Specy plan: `.agents/plans/<name>.plan.md` under the project root, where the name is
 * `<yyyyMMdd-HHmmss>` or, once the user clicked Build Plan, `<yyyyMMdd-HHmmss>.<slug>` (see [SpecyPlanName]). The
 * first Plan prompt writes it. A record switched to another Markdown file of the folder ([WorkThreadRecord.planFileName])
 * uses that file instead.
 */
object WorkThreadPlanFile {
    private const val AGENTS_FOLDER = ".agents"
    private const val PLANS_FOLDER = "plans"
    private const val SUFFIX = ".plan.md"

    /** `.agents/plans` under [projectRoot], the folder of every plan file. */
    fun plansFolder(projectRoot: Path): Path {
        return projectRoot.resolve(AGENTS_FOLDER).resolve(PLANS_FOLDER)
    }

    fun path(projectRoot: Path, workThreadName: String): Path {
        return plansFolder(projectRoot = projectRoot).resolve("$workThreadName$SUFFIX")
    }

    /** The plan file of [record]: its own file name when it has one, else `<name>.plan.md`. */
    fun path(projectRoot: Path, record: WorkThreadRecord): Path {
        return path(projectRoot = projectRoot, workThreadName = record.name, planFileName = record.planFileName)
    }

    /** `.agents/plans/<planFileName>` when [planFileName] is set, else `.agents/plans/<workThreadName>.plan.md`. */
    fun path(projectRoot: Path, workThreadName: String, planFileName: String?): Path {
        if (planFileName == null) {
            return path(projectRoot = projectRoot, workThreadName = workThreadName)
        }
        return plansFolder(projectRoot = projectRoot).resolve(planFileName)
    }

    /** The file name of the plan of [workThreadName] (or [planFileName] when set). */
    fun fileName(workThreadName: String, planFileName: String?): String {
        return planFileName ?: "$workThreadName$SUFFIX"
    }

    /** `.agents/plans/<file name>`, the plan file as the transcript shows it. */
    fun label(workThreadName: String, planFileName: String?): String {
        return "$AGENTS_FOLDER/$PLANS_FOLDER/${fileName(workThreadName = workThreadName, planFileName = planFileName)}"
    }

    /**
     * Writes [content] to [path] and creates its folders, unless the file exists; an existing file is never changed.
     * Returns true when the file was created. Throws [java.io.IOException] when it cannot be written.
     */
    fun createIfMissing(path: Path, content: String): Boolean {
        Files.createDirectories(path.parent)
        return try {
            Files.writeString(path, content, Charsets.UTF_8, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
            true
        } catch (_: FileAlreadyExistsException) {
            false
        }
    }
}