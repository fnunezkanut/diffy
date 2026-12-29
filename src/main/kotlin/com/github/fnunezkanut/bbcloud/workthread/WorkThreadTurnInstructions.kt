package com.github.fnunezkanut.bbcloud.workthread

import java.nio.file.Path

/**
 * The instructions sent to kiro-cli for each kind of work thread turn, from the plugin's own resources: Plan and Clarify
 * share `workthread/planInstructions.md` (a Plan turn writes the plan and asks its questions; a Clarify turn applies
 * the user's reply), and Implement uses `implementInstructions.md`. They do not depend on any Kiro skill. The plan
 * prompt is not part of them: it is in the plan file, which the instructions say to read first. Each template starts
 * with a `<!-- diffy:turn=<kind> -->` marker ([TURN_KIND] in the shared template) and the user's text of a Clarify or
 * Implement turn is wrapped in [USER_TEXT_START] / [USER_TEXT_END], so [replayDisplay] can show a replayed session's
 * messages. When kiro-cli gets the IDE's MCP server ([com.github.fnunezkanut.bbcloud.kiro.IdeMcpServers]), the Implement
 * template's [IDE_TOOLS_SECTION] becomes `workthread/ideToolsImplement.md`, which asks it to read and edit files with
 * the IDE's tools; otherwise that section is empty. Plan and Clarify never get it.
 *
 * The user can replace a template with their own text from Settings ([WorkThreadInstructionsStore]). The editable text
 * has no marker line: [load] always adds the marker itself, and appends [USER_TEXT_SECTION] (and, for Implement,
 * [IDE_TOOLS_SECTION]) when the user's text leaves them out, so the user's replies and the IDE tools still reach kiro-cli.
 *
 * When the user's prompt starts with a Kiro skill (`/<name>`), [withSkillCommand] puts `/<name> ` in front of the built
 * text, the way JetBrains Air sends a picked command, and kiro-cli expands the skill itself; the turn text follows as
 * the skill's context. Checked live on 2026-12-29 with kiro-cli 3.13: a prompt of `/probe-skill <!-- diffy:turn=plan -->`
 * followed by more text ran the workspace skill `probe-skill`, and `session/load` replays the user message exactly as
 * sent, still starting with `/probe-skill`. So [replayDisplay] skips one leading `/<token>` before it reads the marker.
 */
object WorkThreadTurnInstructions {
    const val PLAN_FILE = "{{PLAN_FILE}}"
    const val PROJECT_ROOT = "{{PROJECT_ROOT}}"
    const val PROMPT_HEADING = "{{PROMPT_HEADING}}"
    const val USER_TEXT_SECTION = "{{USER_TEXT_SECTION}}"
    const val TURN_KIND = "{{TURN_KIND}}"
    const val IDE_TOOLS_SECTION = "{{IDE_TOOLS_SECTION}}"
    const val USER_TEXT_START = "<!-- diffy:user-text -->"
    const val USER_TEXT_END = "<!-- /diffy:user-text -->"
    const val ATTACHMENTS_START = "<!-- diffy:attachments -->"
    const val ATTACHMENTS_END = "<!-- /diffy:attachments -->"
    private const val ATTACHMENTS_INTRO = "The user attached these files to this message. Read them before you answer " +
        "(images are also attached to this message). Where a file matters for the implementation, mention its path in the plan."
    const val MARKER_PREFIX = "<!-- diffy:turn="

    private const val MARKER_SUFFIX = " -->"
    private const val IDE_TOOLS_IMPLEMENT_RESOURCE = "/workthread/ideToolsImplement.md"
    private val EXTRA_BLANK_LINES = Regex("\n{3,}")
    private val LEADING_COMMAND = Regex("^\\s*/[A-Za-z0-9._-]+[ \t]+")

    /**
     * The template for a turn of [kind]: the shipped resource, or [customText] behind the turn marker when it is not
     * null or blank.
     */
    fun load(kind: WorkThreadTurnKind, customText: String? = null): String {
        if (customText.isNullOrBlank()) {
            val template = readResource(path = WorkThreadInstructionTemplate.of(kind = kind).resourcePath)
            return template.replace(TURN_KIND, kind.name.lowercase())
        }
        val body = withRequiredPlaceholders(
            template = WorkThreadInstructionTemplate.of(kind = kind),
            body = withoutMarkerLine(text = normalizeLineEndings(text = customText)).trim('\n')
        )
        return "$MARKER_PREFIX${kind.name.lowercase()}$MARKER_SUFFIX\n\n$body\n"
    }

    /** The shipped text of [template] without its marker line: what Settings shows and Reset to default restores. */
    fun defaultEditableText(template: WorkThreadInstructionTemplate): String {
        return withoutMarkerLine(text = normalizeLineEndings(text = readResource(path = template.resourcePath)))
    }

    /** Whether [text] is the shipped text of [template], ignoring line endings and surrounding whitespace. */
    fun isDefault(template: WorkThreadInstructionTemplate, text: String): Boolean {
        return normalizeLineEndings(text = text).trim() == defaultEditableText(template = template).trim()
    }

    /**
     * [template] with every placeholder replaced; [userText] is left out when it is null or blank. [ideTools] true adds
     * the IDE tools section to an Implement turn (ignored for Plan and Clarify). Runs of blank lines left by empty
     * sections are collapsed to one. [attachments] are the files the user attached to the message; they are listed after
     * the user text.
     */
    fun build(
        kind: WorkThreadTurnKind,
        template: String,
        planFile: Path,
        projectRoot: Path,
        userText: String?,
        ideTools: Boolean,
        attachments: List<Path> = emptyList()
    ): String {
        return template
            .replace(IDE_TOOLS_SECTION, ideToolsSection(kind = kind, ideTools = ideTools))
            .replace(PLAN_FILE, planFile.toAbsolutePath().normalize().toString())
            .replace(PROJECT_ROOT, projectRoot.toAbsolutePath().normalize().toString())
            .replace(PROMPT_HEADING, WorkThreadPlanFileContent.PROMPT_HEADING)
            .replace(USER_TEXT_SECTION, userAndAttachmentsSection(kind = kind, userText = userText, attachments = attachments))
            .replace(EXTRA_BLANK_LINES, "\n\n")
    }

    /**
     * [text] as kiro-cli gets it: unchanged when [skillName] is null, else `/<skillName> ` and then [text], so kiro-cli
     * runs the skill as a slash command with the turn's text as its context.
     */
    fun withSkillCommand(skillName: String?, text: String): String {
        if (skillName == null) {
            return text
        }
        return "/$skillName $text"
    }

    /**
     * How a replayed user message is shown: text without a marker (sessions from before the markers) or with the plan
     * marker is the plan prompt; a Clarify or Implement message is the user's text when it has one, else automatic.
     */
    fun replayDisplay(sentText: String): TurnDisplay {
        val kind = markedKind(sentText = withoutLeadingCommand(text = sentText)) ?: return TurnDisplay.PlanPrompt
        if (kind == WorkThreadTurnKind.Plan) {
            return TurnDisplay.PlanPrompt
        }
        val start = sentText.indexOf(USER_TEXT_START)
        val end = sentText.indexOf(USER_TEXT_END, startIndex = start + 1)
        if (start < 0 || end < 0) {
            return TurnDisplay.Automatic(kind = kind)
        }
        val text = sentText.substring(start + USER_TEXT_START.length, end).trim('\n', '\r')
        return TurnDisplay.UserText(kind = kind, text = text)
    }

    /** [text] without one leading `/<token> ` (a Kiro skill command) when the marker follows it; else [text]. */
    private fun withoutLeadingCommand(text: String): String {
        val match = LEADING_COMMAND.find(text) ?: return text
        val rest = text.substring(match.range.last + 1)
        return if (rest.startsWith(MARKER_PREFIX)) rest else text
    }

    private fun normalizeLineEndings(text: String): String {
        return text.replace("\r\n", "\n").replace('\r', '\n')
    }

    /** [text] without a leading marker line and the blank lines after it. */
    private fun withoutMarkerLine(text: String): String {
        val trimmed = text.trimStart('\n')
        val firstLine = trimmed.lineSequence().first().trim()
        if (!firstLine.startsWith(MARKER_PREFIX)) {
            return trimmed
        }
        return trimmed.substringAfter('\n', missingDelimiterValue = "").trimStart('\n')
    }

    private fun withRequiredPlaceholders(template: WorkThreadInstructionTemplate, body: String): String {
        val required = when (template) {
            WorkThreadInstructionTemplate.Plan -> listOf(USER_TEXT_SECTION)
            WorkThreadInstructionTemplate.Implement -> listOf(USER_TEXT_SECTION, IDE_TOOLS_SECTION)
        }
        return required.fold(body) { text, placeholder ->
            if (text.contains(placeholder)) text else "$text\n\n$placeholder"
        }
    }

    private fun markedKind(sentText: String): WorkThreadTurnKind? {
        val firstLine = sentText.trimStart().lineSequence().firstOrNull()?.trim() ?: return null
        if (!firstLine.startsWith(MARKER_PREFIX) || !firstLine.endsWith(MARKER_SUFFIX)) {
            return null
        }
        val name = firstLine.removePrefix(MARKER_PREFIX).removeSuffix(MARKER_SUFFIX).trim()
        return WorkThreadTurnKind.entries.firstOrNull { kind -> kind.name.equals(name, ignoreCase = true) }
    }

    private fun userAndAttachmentsSection(kind: WorkThreadTurnKind, userText: String?, attachments: List<Path>): String {
        return listOf(userTextSection(kind = kind, userText = userText), attachmentsSection(attachments = attachments))
            .filter { section -> section.isNotEmpty() }
            .joinToString(separator = "\n\n")
    }

    private fun attachmentsSection(attachments: List<Path>): String {
        if (attachments.isEmpty()) {
            return ""
        }
        val lines = attachments.joinToString(separator = "\n") { path -> "- ${path.toAbsolutePath().normalize()}" }
        return "$ATTACHMENTS_START\n$ATTACHMENTS_INTRO\n$lines\n$ATTACHMENTS_END"
    }

    private fun userTextSection(kind: WorkThreadTurnKind, userText: String?): String {
        val text = userText?.trim().orEmpty()
        if (text.isEmpty()) {
            return ""
        }
        val label = when (kind) {
            WorkThreadTurnKind.Implement -> "Additional instructions from the user (they take precedence over the plan where they conflict):"
            WorkThreadTurnKind.Clarify,
            WorkThreadTurnKind.Plan -> "The user's reply:"
        }
        return "$label\n\n$USER_TEXT_START\n$text\n$USER_TEXT_END"
    }

    private fun ideToolsSection(kind: WorkThreadTurnKind, ideTools: Boolean): String {
        if (!ideTools || kind != WorkThreadTurnKind.Implement) {
            return ""
        }
        return readResource(path = IDE_TOOLS_IMPLEMENT_RESOURCE).trim()
    }

    private fun readResource(path: String): String {
        val stream = WorkThreadTurnInstructions::class.java.getResourceAsStream(path)
            ?: throw IllegalStateException("The turn instructions resource $path is missing")
        return stream.use { input -> input.readBytes().toString(Charsets.UTF_8) }
    }
}