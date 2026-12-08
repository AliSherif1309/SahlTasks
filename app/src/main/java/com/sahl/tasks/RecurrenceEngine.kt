package com.sahl.tasks

import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.chrono.HijrahDate
import java.time.temporal.ChronoField
import java.time.temporal.ChronoUnit
import java.util.UUID

/** Calendar calculations stay independent of the device clock and Android. */
object RecurrenceEngine {
    data class Occurrence(val nextDueEpochDay: Long, val nextDueTimeMin: Int?)
    data class Successor(val task: Task, val items: List<ChecklistItem>)

    private val weekdays = DayOfWeek.entries.associateBy { it.name.take(3) }
    private val interval = Regex("""([1-9][0-9]{0,3})([DWM])""")

    /** Carry the original day through short months and non-leap years. */
    fun anchoredRule(rule: String, dueDay: Long?): String {
        val kind = rule.substringBefore(':')
        if (dueDay == null || kind !in setOf("MONTHLY", "YEARLY", "HIJRI_MONTHLY", "HIJRI_YEARLY")) return rule
        if (rule.count { it == ':' } != 1) return rule
        return try {
            val date = LocalDate.ofEpochDay(dueDay)
            val day = if (kind.startsWith("HIJRI")) HijrahDate.from(date).get(ChronoField.DAY_OF_MONTH) else date.dayOfMonth
            "$rule:$day"
        } catch (_: DateTimeException) {
            rule
        }
    }

    fun next(rule: String, dueDay: Long?, dueTimeMin: Int?, completionDay: Long): Occurrence? {
        val parts = rule.split(':')
        if (parts.size !in 2..3) return null
        return try {
            val day = if (parts[0] == "AFTER_COMPLETE") {
                if (parts.size != 2) return null
                val match = interval.matchEntire(parts[1]) ?: return null
                val amount = match.groupValues[1].toLong()
                val completed = LocalDate.ofEpochDay(completionDay)
                when (match.groupValues[2]) {
                    "D" -> completed.plusDays(amount)
                    "W" -> completed.plusWeeks(amount)
                    else -> completed.plusMonths(amount)
                }
            } else {
                val due = LocalDate.ofEpochDay(dueDay ?: completionDay)
                val every = parts[1].toLongOrNull()?.takeIf { it in 1..9999 } ?: return null
                val extra = parts.getOrNull(2)
                when (parts[0]) {
                    "DAILY" -> due.plusDays(every)
                    "WEEKLY" -> nextWeekday(due, every, extra) ?: return null
                    "MONTHLY", "YEARLY" -> {
                        val anchor = extra?.toIntOrNull()?.takeIf { it in 1..31 } ?: due.dayOfMonth
                        val target = if (parts[0] == "MONTHLY") due.plusMonths(every) else due.plusYears(every)
                        target.withDayOfMonth(minOf(anchor, target.lengthOfMonth()))
                    }
                    "HIJRI_MONTHLY", "HIJRI_YEARLY" -> {
                        val hijri = HijrahDate.from(due)
                        val dayOfMonth = hijri.get(ChronoField.DAY_OF_MONTH)
                        val days = extra?.split(',')?.map { it.toIntOrNull()?.takeIf { day -> day in 1..30 } ?: return null }
                            ?.distinct()?.sorted() ?: listOf(dayOfMonth)
                        val later = days.firstOrNull { it > dayOfMonth && it <= hijri.lengthOfMonth() }.takeIf { days.size > 1 }
                        val unit = if (parts[0] == "HIJRI_MONTHLY") ChronoUnit.MONTHS else ChronoUnit.YEARS
                        val target = if (later != null) hijri else hijri.plus(every, unit)
                        val anchor = minOf(later ?: days.first(), target.lengthOfMonth())
                        LocalDate.from(target.with(ChronoField.DAY_OF_MONTH, anchor.toLong()))
                    }
                    else -> return null
                }
            }
            Occurrence(day.toEpochDay(), dueTimeMin)
        } catch (_: DateTimeException) {
            null
        } catch (_: ArithmeticException) {
            null
        }
    }

    private fun nextWeekday(due: LocalDate, every: Long, selected: String?): LocalDate? {
        val days = selected?.split(',')?.map { weekdays[it] ?: return null }?.distinct()?.sorted()
            ?: listOf(due.dayOfWeek)
        val monday = due.minusDays(due.dayOfWeek.ordinal.toLong())
        val later = days.firstOrNull { it > due.dayOfWeek }
        return if (later != null) monday.plusDays(later.ordinal.toLong())
        else monday.plusWeeks(every).plusDays(days.first().ordinal.toLong())
    }

    fun successorId(taskId: String): String = derivedId("task", taskId)

    fun successor(task: Task, items: List<ChecklistItem>, completionDay: Long, stamp: Long): Successor? {
        val rule = anchoredRule(task.recurrenceRule, task.dueDateEpochDay ?: completionDay)
        val due = next(rule, task.dueDateEpochDay, task.dueTimeMin, completionDay) ?: return null
        val id = successorId(task.id)
        val next = task.copy(
            id = id, dueDateEpochDay = due.nextDueEpochDay, dueTimeMin = due.nextDueTimeMin,
            recurrenceRule = rule, isCompleted = false, completedAt = 0, createdAt = stamp,
            updatedAt = stamp, deletedAt = 0, trashedAt = 0,
        )
        val reset = items.filter { it.deletedAt == 0L }.map {
            it.copy(id = derivedId(id, it.id), taskId = id, isDone = false, updatedAt = stamp)
        }
        return Successor(next, reset)
    }

    private fun derivedId(scope: String, value: String): String =
        UUID.nameUUIDFromBytes("sahl-tasks:$scope:$value".toByteArray(Charsets.UTF_8)).toString()
}
