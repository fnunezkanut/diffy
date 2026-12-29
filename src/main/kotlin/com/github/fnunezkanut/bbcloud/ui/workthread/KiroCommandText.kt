package com.github.fnunezkanut.bbcloud.ui.workthread

import java.nio.file.Path

/** Formats the command and output of a kiro-cli Run Command call for the Specy transcript. */
internal object KiroCommandText {
    private const val OUTPUT_PREFIX = "Output:\n"
    private const val ELLIPSIS = "…"

    /**
     * [command] without one leading `cd <projectRoot> && ` (the root may be quoted and end with `/`), trimmed. A command
     * that does not start that way is only trimmed.
     */
    fun displayCommand(command: String, projectRoot: Path): String {
        val trimmed = normalize(text = command).trim()
        val root = projectRoot.toString().trimEnd('/')
        val roots = listOf(root, "$root/")
        val prefixes = roots.flatMap { candidate -> listOf(candidate, "'$candidate'", "\"$candidate\"") }
            .map { candidate -> "cd $candidate && " }
        val prefix = prefixes.firstOrNull { candidate -> trimmed.startsWith(candidate) } ?: return trimmed
        return trimmed.removePrefix(prefix).trim()
    }

    /** The first line of [displayCommand], with `…` when more lines follow. */
    fun preview(command: String, projectRoot: Path): String {
        val lines = displayCommand(command = command, projectRoot = projectRoot).lines()
        val first = lines.first().trimEnd()
        return if (lines.size > 1) "$first $ELLIPSIS" else first
    }

    /** [output] without a leading `Output:` line and trailing blank lines; the `Exit Code:` line is kept. */
    fun displayOutput(output: String): String {
        val text = normalize(text = output)
        return text.removePrefix(OUTPUT_PREFIX).trimEnd()
    }

    private fun normalize(text: String): String {
        return text.replace("\r\n", "\n").replace('\r', '\n')
    }
}