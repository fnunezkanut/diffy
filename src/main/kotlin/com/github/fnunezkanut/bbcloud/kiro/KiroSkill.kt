package com.github.fnunezkanut.bbcloud.kiro

import java.nio.file.Path

/**
 * A Kiro skill found on disk: a folder under `.kiro/skills` with a `SKILL.md`. [name] is what the user types after `/`
 * in the Specy prompt; [description] is the front matter description, empty when the file has none.
 */
data class KiroSkill(val name: String, val description: String, val skillFile: Path, val scope: KiroSkillScope)