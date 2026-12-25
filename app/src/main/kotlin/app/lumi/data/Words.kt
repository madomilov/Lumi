package app.lumi.data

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
