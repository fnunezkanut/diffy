package com.github.fnunezkanut.bbcloud.workthread

import kotlinx.datetime.TimeZone
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime
import java.nio.file.Path
import kotlin.time.Instant

/** The build history Diffy keeps at the very end of a plan file, below a `## Metadata` heading. */
object SpecyPlanBuildMetadata {
    const val HEADING = "## Metadata"
    const val STARTED_PREFIX = "Build based on this plan started at "
    const val ENDED_PREFIX = "Build based on this plan ended at "

    private const val MARKDOWN_SUFFIX = ".md"

    /** The local date and time of [instant] in [timeZone], as `2026-12-28 10:11:05`. */
    fun formatDateTime(instant: Instant, timeZone: TimeZone): String {
        val local = instant.toLocalDateTime(timeZone)
        val year = local.year.toString().padStart(length = 4, padChar = '0')
        return "$year-${two(value = local.month.number)}-${two(value = local.day)} " +
            "${two(value = local.hour)}:${two(value = local.minute)}:${two(value = local.second)}"
    }

    /**
     * The build lines of the Metadata sections of [content] in file order: [lastStartedAt] and [lastEndedAt] are the
     * dates of the last started and ended lines, and [isStartOpen] is true when the last build line is a started line.
     */
    fun stateOf(content: String): SpecyPlanBuildState {
        var lastStartedAt: String? = null
        var lastEndedAt: String? = null
        var lastWasStart: Boolean? = null
        val lines = normalizedLines(content = content)
        metadataSections(lines = lines).forEach { section ->
            section.forEach { index ->
                val buildLine = buildLine(line = lines[index]) ?: return@forEach
                if (buildLine.startsWith(STARTED_PREFIX)) {
                    lastStartedAt = buildLine.removePrefix(STARTED_PREFIX).trim().ifEmpty { null }
                    if (lastStartedAt != null) {
                        lastWasStart = true
                    }
                } else if (buildLine.startsWith(ENDED_PREFIX)) {
                    lastEndedAt = buildLine.removePrefix(ENDED_PREFIX).trim().ifEmpty { null }
                    if (lastEndedAt != null) {
                        lastWasStart = false
                    }
                }
            }
        }
        return SpecyPlanBuildState(lastStartedAt = lastStartedAt, lastEndedAt = lastEndedAt, isStartOpen = lastWasStart == true)
    }

    /** [content] with `Build based on this plan started at [dateTime]` appended to its one Metadata section, at the end. */
    fun withStarted(content: String, dateTime: String): String {
        return withBuildLine(content = content, line = "$STARTED_PREFIX$dateTime", startedAt = null)
    }

    /**
     * [content] with `Build based on this plan ended at [dateTime]` appended to its one Metadata section, at the end.
     * When the section has no open started line, the start [startedAt] is written back first.
     */
    fun withEnded(content: String, dateTime: String, startedAt: String?): String {
        return withBuildLine(content = content, line = "$ENDED_PREFIX$dateTime", startedAt = startedAt)
    }

    /** What a plan's editor shows for its build history, with [isBuildRunning] saying whether the build runs now. */
    fun bannerOf(state: SpecyPlanBuildState, isBuildRunning: Boolean): SpecyPlanBuildBanner {
        if (state.isStartOpen && isBuildRunning) {
            return SpecyPlanBuildBanner.InProgress
        }
        val endedAt = state.lastEndedAt ?: return SpecyPlanBuildBanner.None
        return SpecyPlanBuildBanner.Built(endedAt = endedAt)
    }

    /** True when [file] is a Markdown file directly in the `.agents/plans` folder of [projectRoot]. */
    fun isPlanFileOf(projectRoot: Path, file: Path): Boolean {
        val plansFolder = WorkThreadPlanFile.plansFolder(projectRoot = projectRoot).toAbsolutePath().normalize()
        val candidate = file.toAbsolutePath().normalize()
        return candidate.parent == plansFolder && candidate.fileName.toString().endsWith(MARKDOWN_SUFFIX, ignoreCase = true)
    }

    private fun withBuildLine(content: String, line: String, startedAt: String?): String {
        val lines = normalizedLines(content = content)
        val sections = metadataSections(lines = lines)
        val metadataLines = mutableListOf<String>()
        sections.forEach { section ->
            section.drop(n = 1).forEach { index ->
                val trimmed = lines[index].trim()
                if (trimmed.isNotEmpty()) {
                    metadataLines += trimmed
                }
            }
        }
        if (startedAt != null && stateOf(content = content).isStartOpen.not()) {
            metadataLines += "$STARTED_PREFIX$startedAt"
        }
        metadataLines += line
        val body = lines.filterIndexed { index, _ -> sections.none { section -> index in section } }
            .dropLastWhile { bodyLine -> bodyLine.isBlank() }
            .joinToString(separator = "\n")
        val section = (listOf(HEADING, "") + metadataLines.flatMap { metadataLine -> listOf(metadataLine, "") })
            .dropLast(n = 1)
            .joinToString(separator = "\n")
        return if (body.isEmpty()) "$section\n" else "$body\n\n$section\n"
    }

    /** The Metadata sections of [lines] as ranges: from the `## Metadata` line to the next heading (exclusive). */
    private fun metadataSections(lines: List<String>): List<IntRange> {
        val sections = mutableListOf<IntRange>()
        var inFence = false
        var index = 0
        while (index < lines.size) {
            val trimmed = lines[index].trimStart()
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                inFence = !inFence
            } else if (!inFence && lines[index].trim() == HEADING) {
                val start = index
                var end = index + 1
                while (end < lines.size && !lines[end].trimStart().startsWith("#")) {
                    end++
                }
                sections += start until end
                index = end
                continue
            }
            index++
        }
        return sections
    }

    /** [line] without a `- ` or `* ` bullet prefix when it is a build line, else null. */
    private fun buildLine(line: String): String? {
        val trimmed = line.trim()
        val text = when {
            trimmed.startsWith("- ") || trimmed.startsWith("* ") -> trimmed.substring(startIndex = 2).trimStart()
            else -> trimmed
        }
        return text.takeIf { candidate -> candidate.startsWith(STARTED_PREFIX) || candidate.startsWith(ENDED_PREFIX) }
    }

    private fun normalizedLines(content: String): List<String> {
        return content.replace("\r\n", "\n").replace('\r', '\n').split('\n')
    }

    private fun two(value: Int): String {
        return value.toString().padStart(length = 2, padChar = '0')
    }
}