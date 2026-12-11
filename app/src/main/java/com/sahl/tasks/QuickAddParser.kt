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
    )

    private val weekdays = DayOfWeek.entries.associateBy { it.name.lowercase(Locale.ROOT) } +
        listOf("الاثنين", "الثلاثاء", "الأربعاء", "الخميس", "الجمعة", "السبت", "الأحد")
            .zip(DayOfWeek.entries).toMap() +
        mapOf("الإثنين" to DayOfWeek.MONDAY, "الاحد" to DayOfWeek.SUNDAY, "الاربعاء" to DayOfWeek.WEDNESDAY)
    private val todayWords = setOf("today", "اليوم", "النهاردة")
    private val tomorrowWords = setOf("tomorrow", "بكرة", "بكره", "غدا", "غداً", "غدًا")
    private val dates = token((todayWords + tomorrowWords + weekdays.keys).joinToString("|"))
    private val clock = token("""(?:at\s+|الساعة\s+)?(?:(\d{1,2})(?::(\d{2}))?\s*(am|pm|صباحًا|صباحاً|صباحا|صباح|مساءً|مساء|ص|م)|(\d{1,2}):(\d{2}))""")
    private val tagRegex = Regex("""(?<!\S)#([\p{L}\p{N}_-]+)""")
    private val priorityRegex = Regex("""(?<!\S)(!!!|!!|!high|!med|!medium|!low|!عالي|!عاجل|!متوسط|!منخفض)(?!\S)""", RegexOption.IGNORE_CASE)

    private fun token(pattern: String) = Regex(
        "(?<![\\p{L}\\p{N}\\p{M}])(?:$pattern)(?![\\p{L}\\p{N}\\p{M}])",
        RegexOption.IGNORE_CASE,
    )

    fun parse(input: String, now: LocalDateTime): Result {
        val normalized = input.map { c -> c.digitToIntOrNull()?.let { '0' + it } ?: c }.joinToString("")
        val dateMatch = dates.findAll(normalized).lastOrNull()
        val today = now.toLocalDate()
        val date = dateMatch?.value?.lowercase(Locale.ROOT)?.let { word ->
            when (word) {
                in todayWords -> today
                in tomorrowWords -> today.plusDays(1)
                else -> today.with(TemporalAdjusters.nextOrSame(weekdays.getValue(word)))
            }
        }
        val clockMatch = clock.findAll(normalized).mapNotNull { match ->
            readTime(match)?.let { match to it }
        }.lastOrNull()
        val time = clockMatch?.second

        val tagMatches = tagRegex.findAll(input).toList()
        val tags = tagMatches.map { it.groupValues[1] }.distinct()

        val prioMatch = priorityRegex.findAll(input).lastOrNull()
        val priority = prioMatch?.value?.lowercase(Locale.ROOT)?.let {
            when (it) {
                "!!!", "!high", "!عالي", "!عاجل" -> 3
                "!!", "!med", "!medium", "!متوسط" -> 2
                "!low", "!منخفض" -> 1
                else -> null
            }
        }

        val ranges = buildList {
            dateMatch?.range?.let { add(it) }
            clockMatch?.first?.range?.let { add(it) }
            tagMatches.forEach { add(it.range) }
            prioMatch?.range?.let { add(it) }
        }
        if (ranges.isEmpty()) return Result(input.trim(), null, null)

        // Merge overlapping ranges so replaceRange never collides.
        val merged = mutableListOf<IntRange>()
        for (r in ranges.sortedBy { it.first }) {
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
        return Result(
            cleanTitle = title,
            dueDate = date ?: time?.let { if (it.isBefore(now.toLocalTime())) today.plusDays(1) else today },
            dueTime = time,
            tags = tags,
            priority = priority,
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
