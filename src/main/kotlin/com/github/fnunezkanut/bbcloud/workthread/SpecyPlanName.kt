package com.github.fnunezkanut.bbcloud.workthread

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.number
import kotlinx.datetime.offsetIn
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * The names of Specy plans. A plan starts as `<yyyyMMdd-HHmmss>` (the local time of its first prompt), so its file is
 * `<yyyyMMdd-HHmmss>.plan.md` and its kiro-cli session `<yyyyMMdd-HHmmss>.plan`. When the user clicks Build Plan the
 * name gains a summary slug of at most [MAX_SLUG_LENGTH] ASCII letters and digits: `<yyyyMMdd-HHmmss>.<slug>`. Any other
 * name belongs to an older Specy record, which Specy ignores.
 */
object SpecyPlanName {
    const val MAX_SLUG_LENGTH = 30

    private const val FALLBACK_SLUG = "plan"
    private val CURRENT_NAME = Regex("""^\d{8}-\d{6}(-\d+)?(\.[A-Za-z0-9]{1,$MAX_SLUG_LENGTH})?$""")
    private val SLUG_COMMENT = Regex("""<!--\s*diffy:slug=([^>]*?)\s*-->""")
    private val TIMESTAMP_PREFIX = Regex("""^(\d{4})(\d{2})(\d{2})-(\d{2})(\d{2})(\d{2})(?=[-.]|$)""")
    private val UNIX_PREFIX = Regex("""^plan_(\d{9,11})_""")
    private const val PLAN_SUFFIX = ".plan.md"
    private const val MARKDOWN_SUFFIX = ".md"
    private const val MAX_HOUR = 23
    private const val MAX_MINUTE_OR_SECOND = 59
    private const val SECONDS_PER_MINUTE = 60L
    private const val SECONDS_PER_HOUR = 3_600L
    private const val SECONDS_PER_DAY = 86_400L

    /** `yyyyMMdd-HHmmss` of [now] in [timeZone]. */
    fun initialBase(now: Instant, timeZone: TimeZone): String {
        val local = now.toLocalDateTime(timeZone)
        val date = "${local.year.toString().padStart(length = 4, padChar = '0')}${two(value = local.month.number)}${two(value = local.day)}"
        return "$date-${two(value = local.hour)}${two(value = local.minute)}${two(value = local.second)}"
    }

    /** [base], or `<base>-2`, `<base>-3` … : the first one for which [isTaken] is false. */
    fun freeBase(base: String, isTaken: (String) -> Boolean): String {
        if (!isTaken(base)) {
            return base
        }
        var suffix = 2
        while (isTaken("$base-$suffix")) {
            suffix++
        }
        return "$base-$suffix"
    }

    /** True for a name in the current timestamp (and optional slug) format. */
    fun isCurrent(name: String): Boolean {
        return CURRENT_NAME.matches(name)
    }

    /** True once the plan was renamed with its slug, that is once Build Plan was clicked. */
    fun hasSlug(name: String): Boolean {
        return isCurrent(name = name) && name.contains('.')
    }

    /** `<base>.<slug>`. */
    fun withSlug(base: String, slug: String): String {
        return "$base.$slug"
    }

    /**
     * `<base>.<slug>`, or with a number at the end of the slug (`<slug>2`, `<slug>3` …, cut so it stays within
     * [MAX_SLUG_LENGTH]) when [isTaken] says the name is used already.
     */
    fun freeSlugName(base: String, slug: String, isTaken: (String) -> Boolean): String {
        val first = withSlug(base = base, slug = slug)
        if (!isTaken(first)) {
            return first
        }
        var number = 2
        while (true) {
            val suffix = number.toString()
            val candidate = withSlug(base = base, slug = slug.take(n = MAX_SLUG_LENGTH - suffix.length) + suffix)
            if (!isTaken(candidate)) {
                return candidate
            }
            number++
        }
    }

    /** [raw] with everything but ASCII letters and digits dropped, cut to [MAX_SLUG_LENGTH]; null when nothing is left. */
    fun normalizeSlug(raw: String): String? {
        val kept = raw.filter { character -> character in 'A'..'Z' || character in 'a'..'z' || character in '0'..'9' }
        return kept.take(n = MAX_SLUG_LENGTH).ifEmpty { null }
    }

    /**
     * The slug of a plan file's [content]: the `<!-- diffy:slug=... -->` comment the planning turn writes, else the first
     * heading after the prompt section, else `plan`.
     */
    fun slugFromPlan(content: String): String {
        val fromComment = SLUG_COMMENT.find(content)?.groupValues?.get(1)?.let { raw -> normalizeSlug(raw = raw) }
        if (fromComment != null) {
            return fromComment
        }
        val lines = content.replace("\r\n", "\n").lines()
        val promptIndex = lines.indexOfFirst { line -> line.trim() == WorkThreadPlanFileContent.PROMPT_HEADING }
        val heading = lines.drop(n = promptIndex + 1)
            .firstOrNull { line -> line.trimStart().startsWith("#") }
            ?.trimStart()
            ?.trimStart('#')
        return heading?.let { text -> normalizeSlug(raw = text) } ?: FALLBACK_SLUG
    }

    /**
     * The record of a plan file named [fileName]: a Specy name (`<name>.plan.md` where `<name>` is [isCurrent]) gives
     * `<name>` and no plan file name; any other Markdown file keeps its own file name, and its record is named after the
     * file without `.md`.
     */
    fun identityOf(fileName: String): SpecyPlanFileIdentity {
        val stem = fileName.removeSuffix(PLAN_SUFFIX)
        if (fileName.endsWith(PLAN_SUFFIX) && isCurrent(name = stem)) {
            return SpecyPlanFileIdentity(recordName = stem, planFileName = null)
        }
        val recordName = fileName.dropLast(n = MARKDOWN_SUFFIX.length).ifEmpty { fileName }
        return SpecyPlanFileIdentity(recordName = recordName, planFileName = fileName)
    }

    /**
     * The date in a plan file name: a leading `yyyyMMdd-HHmmss` (Specy names) in [timeZone], or the Unix seconds of a
     * `plan_<seconds>_…` name; null when the name has neither or the date is invalid.
     */
    fun timestampOf(fileName: String, timeZone: TimeZone): Instant? {
        val local = TIMESTAMP_PREFIX.find(fileName)
        if (local != null) {
            val parts = local.groupValues.drop(n = 1).map { value -> value.toInt() }
            val (hour, minute, second) = parts.drop(n = 3)
            if (hour > MAX_HOUR || minute > MAX_MINUTE_OR_SECOND || second > MAX_MINUTE_OR_SECOND) {
                return null
            }
            val date = try {
                LocalDate(year = parts[0], month = parts[1], day = parts[2])
            } catch (_: IllegalArgumentException) {
                return null
            }
            val localSeconds = date.toEpochDays() * SECONDS_PER_DAY + hour * SECONDS_PER_HOUR + minute * SECONDS_PER_MINUTE + second
            return localToInstant(localSeconds = localSeconds, timeZone = timeZone)
        }
        val seconds = UNIX_PREFIX.find(fileName)?.groupValues?.get(1)?.toLongOrNull() ?: return null
        return Instant.fromEpochSeconds(epochSeconds = seconds)
    }

    /**
     * The instant whose local time in [timeZone] is [localSeconds] after the epoch, through the zone's UTC offsets only
     * (the `LocalDateTime.toInstant` overloads are deprecated in kotlinx-datetime 0.9); good enough to order plans, also
     * next to a daylight saving change.
     */
    private fun localToInstant(localSeconds: Long, timeZone: TimeZone): Instant {
        val guess = Instant.fromEpochSeconds(epochSeconds = localSeconds)
        val first = Instant.fromEpochSeconds(epochSeconds = localSeconds - guess.offsetIn(timeZone = timeZone).totalSeconds)
        return Instant.fromEpochSeconds(epochSeconds = localSeconds - first.offsetIn(timeZone = timeZone).totalSeconds)
    }

    private fun two(value: Int): String {
        return value.toString().padStart(length = 2, padChar = '0')
    }
}