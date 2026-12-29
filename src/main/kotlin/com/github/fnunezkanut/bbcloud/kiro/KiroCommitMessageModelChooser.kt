package com.github.fnunezkanut.bbcloud.kiro

/**
 * Picks the model kiro-cli writes a commit message with: the newest Claude Haiku whose version is at least
 * [MINIMUM_MAJOR].[MINIMUM_MINOR], otherwise [KiroCliSessionOptionsParser.AUTO_MODEL_ID].
 */
internal object KiroCommitMessageModelChooser {
    const val MINIMUM_MAJOR = 5
    const val MINIMUM_MINOR = 5

    private const val LOW_EFFORT = "low"
    private const val MAX_MINOR_DIGITS = 2
    private val HAIKU_VERSION = Regex("""haiku[-_ ]?(\d+)(?:[.\-_](\d+))?""", RegexOption.IGNORE_CASE)

    /** The id of the newest Haiku 5.5 or newer in [models]; a tie goes to the shorter id. `auto` when none qualifies. */
    fun choose(models: List<KiroCliModel>): String {
        val candidates = models.mapNotNull { model ->
            val version = haikuVersion(text = model.id) ?: haikuVersion(text = model.name) ?: return@mapNotNull null
            if (compareVersions(first = version, second = Pair(MINIMUM_MAJOR, MINIMUM_MINOR)) < 0) {
                return@mapNotNull null
            }
            Pair(model, version)
        }
        val best = candidates.maxWithOrNull { first, second ->
            val byVersion = compareVersions(first = first.second, second = second.second)
            if (byVersion != 0) {
                byVersion
            } else {
                second.first.id.length.compareTo(first.first.id.length)
            }
        }
        return best?.first?.id ?: KiroCliSessionOptionsParser.AUTO_MODEL_ID
    }

    /** `low` when [model] offers that effort level, otherwise null (kiro-cli keeps its default). */
    fun effortFor(model: KiroCliModel?): String? {
        return if (model?.effortLevels?.contains(LOW_EFFORT) == true) LOW_EFFORT else null
    }

    private fun haikuVersion(text: String): Pair<Int, Int>? {
        val match = HAIKU_VERSION.find(text) ?: return null
        val major = match.groupValues[1].toIntOrNull() ?: return null
        val minorText = match.groupValues[2]
        val minor = if (minorText.isEmpty() || minorText.length > MAX_MINOR_DIGITS) 0 else minorText.toInt()
        return Pair(major, minor)
    }

    private fun compareVersions(first: Pair<Int, Int>, second: Pair<Int, Int>): Int {
        val byMajor = first.first.compareTo(second.first)
        return if (byMajor != 0) byMajor else first.second.compareTo(second.second)
    }
}