package com.github.fnunezkanut.bbcloud.kiro

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

@Tag("unit")
class KiroSkillCatalogTest {
    @TempDir
    lateinit var temp: Path

    private fun skill(root: Path, folder: String, frontMatter: String): Path {
        val dir = Files.createDirectories(root.resolve(".kiro").resolve("skills").resolve(folder))
        return Files.writeString(dir.resolve("SKILL.md"), "---\n$frontMatter\n---\n\nBody\n")
    }

    @Test
    fun `load - should merge workspace and global skills, workspace first, sorted ignoring case`() {
        // GIVEN
        val project = temp.resolve("project")
        val home = temp.resolve("home")
        val workspaceReview = skill(root = project, folder = "review", frontMatter = "name: review\ndescription: Workspace review")
        skill(root = home, folder = "review", frontMatter = "name: review\ndescription: Global review")
        skill(root = home, folder = "Delegate", frontMatter = "name: Delegate\ndescription: Hands work off")
        skill(root = home, folder = "clarify", frontMatter = "name: clarify")

        // WHEN
        val skills = KiroSkillCatalog.load(projectRoot = project, userHome = home)

        // THEN
        assertSoftly {
            skills.map { it.name } shouldBe listOf("clarify", "Delegate", "review")
            skills.first { it.name == "review" } shouldBe KiroSkill(
                name = "review",
                description = "Workspace review",
                skillFile = workspaceReview,
                scope = KiroSkillScope.Workspace
            )
            skills.first { it.name == "clarify" }.description shouldBe ""
            skills.first { it.name == "Delegate" }.scope shouldBe KiroSkillScope.Global
        }
    }

    @Test
    fun `load - should skip folders without SKILL md, hidden entries and plain files`() {
        // GIVEN
        val project = temp.resolve("project")
        val home = temp.resolve("home")
        val skills = Files.createDirectories(home.resolve(".kiro").resolve("skills"))
        Files.createDirectories(skills.resolve("docs-only").resolve("references"))
        Files.writeString(skills.resolve("docs-only").resolve("README.md"), "# Docs")
        Files.writeString(skills.resolve(".DS_Store"), "x")
        Files.writeString(skills.resolve(".gitignore"), "*.tmp")
        skill(root = home, folder = ".hidden", frontMatter = "name: hidden")
        skill(root = home, folder = "plan", frontMatter = "name: plan")

        // WHEN
        val result = KiroSkillCatalog.load(projectRoot = project, userHome = home)

        // THEN
        result.map { it.name } shouldBe listOf("plan")
    }

    @Test
    fun `load - should fall back to the folder name when the front matter name is missing or invalid`() {
        // GIVEN
        val project = temp.resolve("project")
        val home = temp.resolve("home")
        skill(root = home, folder = "spaced", frontMatter = "name: has spaces\ndescription: Bad name")
        skill(root = home, folder = "unnamed", frontMatter = "description: No name")
        skill(root = home, folder = "bad name", frontMatter = "name: also bad!")

        // WHEN
        val result = KiroSkillCatalog.load(projectRoot = project, userHome = home)

        // THEN
        result.map { it.name to it.description } shouldBe listOf("spaced" to "Bad name", "unnamed" to "No name")
    }

    @Test
    fun `load - should give an empty list when no skills folders exist`() {
        // GIVEN
        val project = temp.resolve("project")
        val home = temp.resolve("home")

        // WHEN
        val result = KiroSkillCatalog.load(projectRoot = project, userHome = home)

        // THEN
        result shouldBe emptyList()
    }
}