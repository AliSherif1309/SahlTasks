package com.sahl.tasks

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters
import java.util.Locale

object QuickAddParser {
    data class Result(val cleanTitle: String, val dueDate: LocalDate?, val dueTime: LocalTime?)

    private val weekdays = DayOfWeek.entries.associateBy { it.name.lowercase(Locale.ROOT) } +
        listOf("الاثنين", "الثلاثاء", "الأربعاء", "الخميس", "الجمعة", "السبت", "الأحد")
            .zip(DayOfWeek.entries).toMap() +
        mapOf("الإثنين" to DayOfWeek.MONDAY, "الاحد" to DayOfWeek.SUNDAY, "الاربعاء" to DayOfWeek.WEDNESDAY)
    private val todayWords = setOf("today", "اليوم", "النهاردة")
    private val tomorrowWords = setOf("tomorrow", "بكرة", "بكره", "غدا", "غداً", "غدًا")
    private val dates = token((todayWords + tomorrowWords + weekdays.keys).joinToString("|"))
    private val clock = token("""(?:at\s+|الساعة\s+)?(?:(\d{1,2})(?::(\d{2}))?\s*(am|pm|صباحًا|صباحاً|صباحا|صباح|مساءً|مساء|ص|م)|(\d{1,2}):(\d{2}))""")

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
        val removed = listOfNotNull(dateMatch?.range, clockMatch?.first?.range).sortedByDescending { it.first }
        if (removed.isEmpty()) return Result(input.trim(), null, null)
        val title = removed.fold(input) { text, range -> text.replaceRange(range, " ") }
            .trim().replace(Regex("""[ \t]{2,}"""), " ")
        return Result(title, date ?: time?.let {
            if (it.isBefore(now.toLocalTime())) today.plusDays(1) else today
        }, time)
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
