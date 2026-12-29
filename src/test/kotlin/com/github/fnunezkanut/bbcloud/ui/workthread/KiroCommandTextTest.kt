package com.github.fnunezkanut.bbcloud.ui.workthread

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class KiroCommandTextTest {
    private val projectRoot = Path.of("/home/dev/.worktrees/my-repo--JIRA-123")

    @Test
    fun `displayCommand - should drop a cd into the work tree in its plain, quoted and trailing-slash forms`() {
        // GIVEN
        val commands = listOf(
            "cd /home/dev/.worktrees/my-repo--JIRA-123 && ls -la",
            "cd '/home/dev/.worktrees/my-repo--JIRA-123' && ls -la",
            "cd \"/home/dev/.worktrees/my-repo--JIRA-123\" && ls -la",
            "  cd /home/dev/.worktrees/my-repo--JIRA-123/ && ls -la  "
        )

        // WHEN
        val displayed = commands.map { command -> KiroCommandText.displayCommand(command = command, projectRoot = projectRoot) }

        // THEN
        displayed shouldBe listOf("ls -la", "ls -la", "ls -la", "ls -la")
    }

    @Test
    fun `displayCommand - should keep a cd into another folder and a command without cd`() {
        // GIVEN
        val other = "cd /home/dev/other && ls"
        val plain = "grep -n version build.gradle.kts"

        // WHEN
        val displayed = listOf(other, plain).map { command -> KiroCommandText.displayCommand(command = command, projectRoot = projectRoot) }

        // THEN
        displayed shouldBe listOf(other, plain)
    }

    @Test
    fun `preview - should show the first line and an ellipsis for a multi-line command`() {
        // GIVEN
        val heredoc = "cd /home/dev/.worktrees/my-repo--JIRA-123 && cat >> plan.md <<'EOF'\n## Plan\nEOF"

        // WHEN
        val preview = KiroCommandText.preview(command = heredoc, projectRoot = projectRoot)
        val single = KiroCommandText.preview(command = "ls", projectRoot = projectRoot)

        // THEN
        assertSoftly {
            preview shouldBe "cat >> plan.md <<'EOF' …"
            single shouldBe "ls"
        }
    }

    @Test
    fun `displayOutput - should drop the Output line and trailing blank lines and keep the exit code`() {
        // GIVEN
        val output = "Output:\nREADME.md\nsrc\n\nExit Code: 0\n\n"

        // WHEN
        val displayed = KiroCommandText.displayOutput(output = output)

        // THEN
        displayed shouldBe "README.md\nsrc\n\nExit Code: 0"
    }
}