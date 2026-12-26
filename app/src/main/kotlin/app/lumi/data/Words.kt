package app.lumi.data

import kotlin.math.roundToInt
import java.util.Locale
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** How long ago something was, in words. Empty when the source gave no date. */
fun ago(time: Long, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): String {
    if (time <= 0) return ""
    val days = ChronoUnit.DAYS.between(Instant.ofEpochMilli(time).atZone(zone).toLocalDate(), Instant.ofEpochMilli(now).atZone(zone).toLocalDate())
    return when {
        days <= 0 -> "Today"
        days == 1L -> "Yesterday"
        days < 14 -> "$days days ago"
        days < 60 -> "${days / 7} weeks ago"
        days < 730 -> "${days / 30} months ago"
        else -> "${days / 365} years ago"
    }
}

/** "42 MB", with a space that never breaks the line. */
fun megabytes(bytes: Long): String {
    val mb = bytes / 1_000_000.0
    return when {
        mb >= 1000 -> String.format(Locale.ENGLISH, "%.1f\u00A0GB", mb / 1000)
        mb >= 1 || bytes == 0L -> "${mb.roundToInt()}\u00A0MB"
        else -> "Less than 1\u00A0MB"
    }
}

fun count(n: Int, one: String, many: String = one + "s") = "$n ${if (n == 1) one else many}"

/**
 * A chapter's name without the number that's already shown beside it: "Cold noodles" from
 * "Chapter 56: Cold noodles". When nothing else is left, "Chapter 56".
 */
val Chapter.title: String
    get() {
        val n = numberText ?: return name
        val start = Regex("""^\s*(?:(?:vol(?:ume)?|season|s)\.?\s*\d+\s*[-:,]?\s*)?(?:chapter|chap|ch|episode|ep|#)?\.?\s*0*${Regex.escape(n)}(?![\d.]*\d)\s*[-–—:.]*\s*""", RegexOption.IGNORE_CASE)
        return name.replaceFirst(start, "").trim().ifEmpty { "Chapter $n" }
    }

/** For buttons: "chapter 56", or its name when it has no number. */
val Chapter.short: String get() = numberText?.let { "chapter $it" } ?: name

/**
 * How many days usually pass between new chapters, going by the last ones. Null when the source gives
 * no useful dates, or when there are too few to tell.
 */
fun List<Chapter>.daysBetween(): Int? {
    val days = mapNotNull { c -> c.uploadedAt.takeIf { it > 0 }?.let { it / DAY } }.distinct().sortedDescending().take(9)
    if (days.size < 4) return null
    val gaps = days.zipWithNext { a, b -> a - b }.sorted()
    return gaps[gaps.size / 2].toInt().takeIf { it in 1..90 }
}

/** A number of days in words: "3 weeks". */
fun time(days: Int): String = when {
    days < 14 -> count(maxOf(1, days), "day")
    days < 60 -> count(days / 7, "week")
    days < 700 -> count((days / 30.4f).roundToInt(), "month")
    else -> count((days / 365f).roundToInt(), "year")
}

/** "New chapter about every 7 days", or null when there's no telling. */
fun List<Chapter>.rhythm(): String? = when (val n = daysBetween()) {
    null -> null
    1 -> "New chapter about every day"
    else -> "New chapter about every $n days"
}

private const val DAY = 24 * 3_600_000L
