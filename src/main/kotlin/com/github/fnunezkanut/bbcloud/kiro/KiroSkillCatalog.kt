package com.github.fnunezkanut.bbcloud.kiro

import com.intellij.openapi.diagnostic.logger
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.Path

/**
 * The Kiro skills the Specy prompt offers after `/`: every folder under `<project>/.kiro/skills` (workspace) and
 * `~/.kiro/skills` (global) that holds a `SKILL.md`. A workspace skill wins over a global one with the same name. The
 * list is sorted by name, ignoring case. Does disk I/O; call it off the EDT.
 */
object KiroSkillCatalog {
    /** At most this much of each `SKILL.md` is read; the front matter is at the top. */
    const val MAX_SKILL_FILE_BYTES = 16 * 1024

    private const val SKILL_FILE = "SKILL.md"
    private val VALID_NAME = Regex("[A-Za-z0-9][A-Za-z0-9._-]*")
    private val LOG = logger<KiroSkillCatalog>()

    /** The skills of [projectRoot] and of the user whose home folder is [userHome]. */
    fun load(projectRoot: Path, userHome: Path): List<KiroSkill> {
        return merge(projectRoot = projectRoot, userHome = userHome)
    }

    /** The skills of the current user for [projectRoot], with the home folder from `user.home`. */
    fun loadForCurrentUser(projectRoot: Path): List<KiroSkill> {
        val home = System.getProperty("user.home")?.takeIf { it.isNotBlank() }
        if (home == null) {
            LOG.debug("No user home folder; only workspace Kiro skills are listed")
        }
        return merge(projectRoot = projectRoot, userHome = home?.let { Path.of(it) })
    }

    private fun merge(projectRoot: Path, userHome: Path?): List<KiroSkill> {
        val workspace = scan(root = projectRoot.resolve(".kiro").resolve("skills"), scope = KiroSkillScope.Workspace)
        val global = userHome?.let { scan(root = it.resolve(".kiro").resolve("skills"), scope = KiroSkillScope.Global) }.orEmpty()
        LOG.debug("Found Kiro skills: workspace ${workspace.size}, global ${global.size}")
        val byName = LinkedHashMap<String, KiroSkill>()
        (workspace + global).forEach { skill -> byName.putIfAbsent(skill.name, skill) }
        return byName.values.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { skill -> skill.name })
    }

    private fun scan(root: Path, scope: KiroSkillScope): List<KiroSkill> {
        val folders = try {
            if (!Files.isDirectory(root)) {
                return emptyList()
            }
            Files.newDirectoryStream(root).use { stream -> stream.toList() }
        } catch (exception: IOException) {
            LOG.debug("Could not list a Kiro skills folder (${scope.name})", exception)
            return emptyList()
        } catch (exception: SecurityException) {
            LOG.debug("Could not list a Kiro skills folder (${scope.name})", exception)
            return emptyList()
        }
        return folders.mapNotNull { folder -> skillIn(folder = folder, scope = scope) }
    }

    private fun skillIn(folder: Path, scope: KiroSkillScope): KiroSkill? {
        val folderName = folder.fileName?.toString() ?: return null
        if (folderName.startsWith(".")) {
            return null
        }
        return try {
            val file = folder.resolve(SKILL_FILE)
            if (!Files.isDirectory(folder) || !Files.isRegularFile(file)) {
                return null
            }
            val frontMatter = KiroSkillFrontMatterParser.parse(text = readHead(file = file))
            val name = listOfNotNull(frontMatter?.name, folderName).firstOrNull { candidate -> VALID_NAME.matches(candidate) }
            if (name == null) {
                LOG.debug("Skipped a Kiro skill without a usable name (${scope.name})")
                return null
            }
            KiroSkill(name = name, description = frontMatter?.description.orEmpty(), skillFile = file, scope = scope)
        } catch (exception: IOException) {
            LOG.debug("Could not read a Kiro skill (${scope.name})", exception)
            null
        } catch (exception: SecurityException) {
            LOG.debug("Could not read a Kiro skill (${scope.name})", exception)
            null
        }
    }

    /** The first [MAX_SKILL_FILE_BYTES] of [file] as UTF-8; a character cut at the end is dropped. */
    private fun readHead(file: Path): String {
        val bytes = Files.newInputStream(file).use { input -> input.readNBytes(MAX_SKILL_FILE_BYTES) }
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPLACE)
            .onUnmappableCharacter(CodingErrorAction.REPLACE)
        return decoder.decode(ByteBuffer.wrap(bytes)).toString()
    }
}