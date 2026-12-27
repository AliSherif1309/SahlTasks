package com.sahl.tasks

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters
import java.util.Locale

object QuickAddParser {
    data class Result(
        val cleanTitle: String,
        val dueDate: LocalDate?,
        val dueTime: LocalTime?,
        val tags: List<String> = emptyList(),
        val priority: Int? = null,
        val recurrenceRule: String = "",
        val prayerAnchor: String = "",
        val listName: String? = null,
    ) {
        fun hasTokens(): Boolean =
            dueDate != null || dueTime != null || tags.isNotEmpty() || priority != null ||
                recurrenceRule.isNotEmpty() || prayerAnchor.isNotEmpty() || !listName.isNullOrBlank()
    }

    private val weekdays = DayOfWeek.entries.associateBy { it.name.lowercase(Locale.ROOT) } +
        listOf("الاثنين", "الثلاثاء", "الأربعاء", "الخميس", "الجمعة", "السبت", "الأحد")
            .zip(DayOfWeek.entries).toMap() +
        mapOf(
            "الإثنين" to DayOfWeek.MONDAY,
            "الاحد" to DayOfWeek.SUNDAY,
            "الاربعاء" to DayOfWeek.WEDNESDAY,
            "اثنين" to DayOfWeek.MONDAY,
            "ثلاثاء" to DayOfWeek.TUESDAY,
            "أربعاء" to DayOfWeek.WEDNESDAY,
            "اربعاء" to DayOfWeek.WEDNESDAY,
            "خميس" to DayOfWeek.THURSDAY,
            "جمعة" to DayOfWeek.FRIDAY,
            "سبت" to DayOfWeek.SATURDAY,
            "أحد" to DayOfWeek.SUNDAY,
            "احد" to DayOfWeek.SUNDAY,
        )
    private val standaloneWeekdays = DayOfWeek.entries.associateBy { it.name.lowercase(Locale.ROOT) } +
        listOf("الاثنين", "الثلاثاء", "الأربعاء", "الخميس", "الجمعة", "السبت", "الأحد")
            .zip(DayOfWeek.entries).toMap() +
        mapOf("الإثنين" to DayOfWeek.MONDAY, "الاحد" to DayOfWeek.SUNDAY, "الاربعاء" to DayOfWeek.WEDNESDAY)

    private val todayWords = setOf("today", "اليوم", "النهاردة")
    private val tomorrowWords = setOf("tomorrow", "بكرة", "بكره", "غدا", "غداً", "غدًا")
    private val prayerMap = mapOf(
        "fajr" to "FAJR", "الفجر" to "FAJR", "فجر" to "FAJR",
        "dhuhr" to "DHUHR", "zuhr" to "DHUHR", "الظهر" to "DHUHR", "ظهر" to "DHUHR",
        "asr" to "ASR", "العصر" to "ASR", "عصر" to "ASR",
        "maghrib" to "MAGHRIB", "المغرب" to "MAGHRIB", "مغرب" to "MAGHRIB",
        "isha" to "ISHA", "العشاء" to "ISHA", "عشاء" to "ISHA",
    )

    private val weekdayPattern = weekdays.keys.sortedByDescending { it.length }.joinToString("|")
    private val prayerPattern = prayerMap.keys.sortedByDescending { it.length }.joinToString("|")

    private val recurrenceDaily = token("""every\s+day|كل\s+يوم|يوميًا|يومياً|يوميا""")
    private val recurrenceWeekday = token("""every\s+weekday|كل\s+يوم\s+عمل|أيام\s+العمل|ايام\s+العمل""")
    private val recurrenceOnDay = token("""(?:every|كل)\s+($weekdayPattern)""")
    private val recurrenceWeekly = token("""every\s+week|كل\s+أسبوع|كل\s+اسبوع|أسبوعيًا|أسبوعياً|أسبوعيا|اسبوعيا""")
    private val recurrenceMonthly = token("""every\s+month|كل\s+شهر|شهريًا|شهرياً|شهريا""")
    private val recurrenceYearly = token("""every\s+year|كل\s+سنة|كل\s+عام|سنويًا|سنوياً|سنويا""")
    private val trailingAdverbRecurrence = Regex(
        """(?<![\p{L}\p{N}\p{M}])(daily|weekly|monthly|yearly)(?=\s*(?:[#@!]|p[123]\b|$))""",
        RegexOption.IGNORE_CASE,
    )

    private val prayerAnchorRegex = token("""(?:after|بعد)\s+($prayerPattern)""")
    private val afterTomorrowRegex = token("""(?:day\s+after\s+tomorrow|after\s+tomorrow|بعد\s+بكرة|بعد\s+بكره|بعد\s+غدًا|بعد\s+غداً|بعد\s+غد|بعد\s+يومين)""")
    private val inDaysRegex = token("""(?:in\s+(\d{1,4})\s+days?|بعد\s+(\d{1,4})\s+(?:أيام|ايام|يومًا|يوماً|يوما|يوم))""")
    private val inWeeksRegex = token("""(?:in\s+(\d{1,3})\s+weeks?|بعد\s+(\d{1,3})\s+(?:أسابيع|اسابيع|أسبوعًا|أسبوعاً|اسبوعا|أسبوع|اسبوع))""")
    private val inTwoWeeksRegex = token("""(?:بعد\s+أسبوعين|بعد\s+اسبوعين)""")
    private val nextWeekRegex = token("""(?:next\s+week|الأسبوع\s+القادم|الاسبوع\s+القادم|الأسبوع\s+الجاي|الاسبوع\s+الجاي)""")
    private val nextWeekdayRegex = token("""next\s+(${DayOfWeek.entries.joinToString("|") { it.name.lowercase(Locale.ROOT) }})""")

    private val dates = token((todayWords + tomorrowWords + standaloneWeekdays.keys).joinToString("|"))
    private val clock = token("""(?:at\s+|الساعة\s+)?(?:(\d{1,2})(?::(\d{2}))?\s*(am|pm|صباحًا|صباحاً|صباحا|صباح|مساءً|مساء|ص|م)|(\d{1,2}):(\d{2}))""")
    private val tagRegex = Regex("""(?<!\S)#([\p{L}\p{N}_-]+)""")
    private val listRegex = Regex("""(?<!\S)@([\p{L}\p{N}_-]+)""")
    private val priorityRegex = Regex("""(?<!\S)(!!!|!!|!3|!2|!1|p1|p2|p3|!high|!med|!medium|!low|!عالي|!عاجل|!متوسط|!منخفض)(?!\S)""", RegexOption.IGNORE_CASE)

    private fun token(pattern: String) = Regex(
        "(?<![\\p{L}\\p{N}\\p{M}])(?:$pattern)(?![\\p{L}\\p{N}\\p{M}])",
        RegexOption.IGNORE_CASE,
    )

    private fun overlaps(range: IntRange, claimed: List<IntRange>): Boolean =
        claimed.any { range.first <= it.last && it.first <= range.last }

    fun parse(input: String, now: LocalDateTime): Result {
        val normalized = input.map { c -> c.digitToIntOrNull()?.let { '0' + it } ?: c }.joinToString("")
        val today = now.toLocalDate()
        val claimed = mutableListOf<IntRange>()

        fun claim(range: IntRange) { claimed.add(range) }
        fun lastUnclaimed(regex: Regex): MatchResult? =
            regex.findAll(normalized).filter { !overlaps(it.range, claimed) }.lastOrNull()

        // 1. Recurrence (check before dates so "every friday" doesn't collide with "friday")
        var recurrenceRule = ""
        var recurrenceDate: LocalDate? = null
        lastUnclaimed(recurrenceOnDay)?.let { m ->
            val dow = weekdays[m.groupValues[1].lowercase(Locale.ROOT)]
            if (dow != null) {
                recurrenceRule = "WEEKLY:1:${dow.name.take(3)}"
                recurrenceDate = today.with(TemporalAdjusters.nextOrSame(dow))
                claim(m.range)
            }
        }
        if (recurrenceRule.isEmpty()) {
            lastUnclaimed(recurrenceWeekday)?.let { m ->
                recurrenceRule = "WEEKLY:1:MON,TUE,WED,THU,FRI"
                claim(m.range)
            }
        }
        if (recurrenceRule.isEmpty()) {
            lastUnclaimed(recurrenceDaily)?.let { m -> recurrenceRule = "DAILY:1"; claim(m.range) }
                ?: lastUnclaimed(recurrenceWeekly)?.let { m -> recurrenceRule = "WEEKLY:1"; claim(m.range) }
                ?: lastUnclaimed(recurrenceMonthly)?.let { m -> recurrenceRule = "MONTHLY:1"; claim(m.range) }
                ?: lastUnclaimed(recurrenceYearly)?.let { m -> recurrenceRule = "YEARLY:1"; claim(m.range) }
                ?: lastUnclaimed(trailingAdverbRecurrence)?.let { m ->
                    recurrenceRule = when (m.groupValues[1].lowercase(Locale.ROOT)) {
                        "daily" -> "DAILY:1"
                        "weekly" -> "WEEKLY:1"
                        "monthly" -> "MONTHLY:1"
                        else -> "YEARLY:1"
                    }
                    claim(m.range)
                }
        }

        // 2. Prayer anchor ("after fajr" / "بعد الفجر")
        var prayerAnchor = ""
        lastUnclaimed(prayerAnchorRegex)?.let { m ->
            val key = prayerMap[m.groupValues[1].lowercase(Locale.ROOT)]
            if (key != null) {
                prayerAnchor = "$key:+${SahlPrayerStateClient.DEFAULT_AFTER_PRAYER_OFFSET_MIN}"
                claim(m.range)
            }
        }

        // 3. Multi-word relative dates ("after tomorrow", "in 3 days", "next week", "next monday")
        var date: LocalDate? = null
        lastUnclaimed(afterTomorrowRegex)?.let { m ->
            date = today.plusDays(2); claim(m.range)
        }
        if (date == null) {
            lastUnclaimed(inDaysRegex)?.let { m ->
                val n = (m.groupValues[1].ifEmpty { m.groupValues[2] }).toLongOrNull()
                if (n != null && n in 1L..3650L) { date = today.plusDays(n); claim(m.range) }
            }
        }
        if (date == null) {
            lastUnclaimed(inTwoWeeksRegex)?.let { m ->
                date = today.plusWeeks(2); claim(m.range)
            }
        }
        if (date == null) {
            lastUnclaimed(inWeeksRegex)?.let { m ->
                val n = (m.groupValues[1].ifEmpty { m.groupValues[2] }).toLongOrNull()
                if (n != null && n in 1L..520L) { date = today.plusWeeks(n); claim(m.range) }
            }
        }
        if (date == null) {
            lastUnclaimed(nextWeekRegex)?.let { m ->
                date = today.plusWeeks(1); claim(m.range)
            }
        }
        if (date == null) {
            lastUnclaimed(nextWeekdayRegex)?.let { m ->
                val dow = standaloneWeekdays[m.groupValues[1].lowercase(Locale.ROOT)]
                if (dow != null) { date = today.with(TemporalAdjusters.next(dow)); claim(m.range) }
            }
        }

        // 4. Single-word dates ("today", "tomorrow", weekday)
        if (date == null) {
            lastUnclaimed(dates)?.let { m ->
                val word = m.value.lowercase(Locale.ROOT)
                date = when (word) {
                    in todayWords -> today
                    in tomorrowWords -> today.plusDays(1)
                    else -> today.with(TemporalAdjusters.nextOrSame(standaloneWeekdays.getValue(word)))
                }
                claim(m.range)
            }
        }

        // 5. Clock time
        val clockMatch = clock.findAll(normalized)
            .filter { !overlaps(it.range, claimed) }
            .mapNotNull { match -> readTime(match)?.let { match to it } }
            .lastOrNull()
        val time = clockMatch?.second
        clockMatch?.first?.range?.let { claim(it) }

        // 6. Tags (#tag), List (@list), Priority (!high / !!! / p1)
        val tagMatches = tagRegex.findAll(input).filter { !overlaps(it.range, claimed) }.toList()
        val tags = tagMatches.map { it.groupValues[1] }.distinct()
        tagMatches.forEach { claim(it.range) }

        val listMatch = listRegex.findAll(input).filter { !overlaps(it.range, claimed) }.lastOrNull()
        val listName = listMatch?.groupValues?.get(1)
        listMatch?.range?.let { claim(it) }

        val prioMatch = priorityRegex.findAll(input).filter { !overlaps(it.range, claimed) }.lastOrNull()
        val priority = prioMatch?.value?.lowercase(Locale.ROOT)?.let {
            when (it) {
                "!!!", "!3", "p1", "!high", "!عالي", "!عاجل" -> 3
                "!!", "!2", "p2", "!med", "!medium", "!متوسط" -> 2
                "!1", "p3", "!low", "!منخفض" -> 1
                else -> null
            }
        }
        prioMatch?.range?.let { claim(it) }

        if (claimed.isEmpty()) return Result(input.trim(), null, null)

        // Merge overlapping ranges so replaceRange never collides.
        val merged = mutableListOf<IntRange>()
        for (r in claimed.sortedBy { it.first }) {
            val prev = merged.lastOrNull()
            if (prev != null && r.first <= prev.last + 1) {
                merged[merged.lastIndex] = prev.first..maxOf(prev.last, r.last)
            } else {
                merged.add(r)
            }
        }
        val title = merged.sortedByDescending { it.first }
            .fold(input) { text, range -> text.replaceRange(range, " ") }
            .trim().replace(Regex("""[ \t]{2,}"""), " ")

        val resolvedDate = date
            ?: recurrenceDate
            ?: time?.let { if (it.isBefore(now.toLocalTime())) today.plusDays(1) else today }
            ?: today.takeIf { prayerAnchor.isNotEmpty() || recurrenceRule.isNotEmpty() }

        return Result(
            cleanTitle = title,
            dueDate = resolvedDate,
            dueTime = time,
            tags = tags,
            priority = priority,
            recurrenceRule = recurrenceRule,
            prayerAnchor = prayerAnchor,
            listName = listName,
        )
    }

    private fun readTime(match: MatchResult): LocalTime? {
        val (hour12, minute12, marker, hour24, minute24) = match.destructured
        val minute = (minute12.ifEmpty { minute24 }).toIntOrNull() ?: 0
        if (minute !in 0..59) return null
        val hour = if (marker.isEmpty()) {
            hour24.toInt().takeIf { it in 0..23 } ?: return null
        } else {
            val value = hour12.toInt().takeIf { it in 1..12 } ?: return null
            val afternoon = marker.equals("pm", true) || marker.startsWith('م')
            value % 12 + if (afternoon) 12 else 0
        }
        return LocalTime.of(hour, minute)
    }
}
