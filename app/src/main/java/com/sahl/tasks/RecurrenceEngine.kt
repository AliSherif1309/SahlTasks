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
    private val interval = Regex("""([1-9][0-9]{0,3})([DWMY])""")

    /** Carry the original day through short months and non-leap years. */
    fun anchoredRule(rule: String, dueDay: Long?): String {
        if (rule.startsWith("RRULE:") && dueDay != null) {
            val fields = calendarFields(rule)
            if (fields["FREQ"] in setOf("MONTHLY", "YEARLY") &&
                fields.keys.none { it in setOf("BYMONTHDAY", "BYDAY", "ANCHOR", "FROMCOMPLETION") }) {
                return "$rule;ANCHOR=${LocalDate.ofEpochDay(dueDay).dayOfMonth}"
            }
            return rule
        }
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
        if (rule.startsWith("RRULE:")) return nextCalendarRule(rule, dueDay, dueTimeMin, completionDay)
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
                    "M" -> completed.plusMonths(amount)
                    else -> completed.plusYears(amount)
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

    internal fun untilDay(value: String): Long? = runCatching {
        val date = value.take(8)
        LocalDate.parse(date, java.time.format.DateTimeFormatter.BASIC_ISO_DATE).toEpochDay()
    }.getOrNull()

    private fun calendarFields(rule: String) = rule.removePrefix("RRULE:").split(';')
        .associate { it.substringBefore('=') to it.substringAfter('=') }

    private fun advanceCount(rule: String): String {
        if (!rule.startsWith("RRULE:")) return rule
        val fields = calendarFields(rule).toMutableMap()
        fields["COUNT"]?.toIntOrNull()?.let { fields["COUNT"] = (it - 1).toString() }
        return "RRULE:" + fields.entries.joinToString(";") { "${it.key}=${it.value}" }
    }

    private fun nextCalendarRule(rule: String, dueDay: Long?, time: Int?, completed: Long): Occurrence? = try {
        val fields = calendarFields(rule)
        val count = fields["COUNT"]?.toIntOrNull()
        if (count != null && count <= 1) null else {
            val base = LocalDate.ofEpochDay(if (fields["FROMCOMPLETION"] == "1") completed else dueDay ?: completed)
            val every = fields.getValue("INTERVAL").toLong()
            val freq = fields.getValue("FREQ")
            val selected = fields["BYDAY"]?.split(',')
            val monthDays = fields["BYMONTHDAY"]?.split(',')?.map { it.toInt() }
            fun candidates(month: LocalDate): List<LocalDate> {
                val first = month.withDayOfMonth(1)
                return (1..month.lengthOfMonth()).map { first.withDayOfMonth(it) }.filter { date ->
                    val dayMatches = monthDays?.any { n ->
                        date.dayOfMonth == if (n > 0) minOf(n, month.lengthOfMonth()) else month.lengthOfMonth() + n + 1
                    } ?: true
                    val weekdayMatches = selected?.any { token ->
                        val name = date.dayOfWeek.name.take(2)
                        val ordinal = token.dropLast(2).toIntOrNull()
                        token.takeLast(2) == name && (ordinal == null ||
                            if (ordinal > 0) (date.dayOfMonth - 1) / 7 + 1 == ordinal
                            else -((date.lengthOfMonth() - date.dayOfMonth) / 7 + 1) == ordinal)
                    } ?: true
                    dayMatches && weekdayMatches
                }
            }
            val target = when {
                freq == "MONTHLY" && (selected != null || monthDays != null) -> {
                    var month = base
                    var result = candidates(month).firstOrNull { it > base }
                    // Bound the search even for impossible selector intersections.
                    var attempts = 0
                    while (result == null && attempts++ < 4800) {
                        month = month.plusMonths(every)
                        result = candidates(month).firstOrNull()
                    }
                    result
                }
                freq == "YEARLY" && (monthDays != null || fields["BYMONTH"] != null) -> {
                    val month = fields["BYMONTH"]?.toInt() ?: base.monthValue
                    fun yearly(year: Int): LocalDate? {
                        val first = LocalDate.of(year, month, 1)
                        return if (monthDays != null) candidates(first).firstOrNull()
                        else first.withDayOfMonth(minOf(fields["ANCHOR"]?.toInt() ?: base.dayOfMonth, first.lengthOfMonth()))
                    }
                    yearly(base.year)?.takeIf { it > base } ?: yearly(Math.toIntExact(base.year + every))
                }
                else -> {
                    val simple = if (fields["FROMCOMPLETION"] == "1") {
                        "AFTER_COMPLETE:$every" + mapOf("DAILY" to "D", "WEEKLY" to "W", "MONTHLY" to "M", "YEARLY" to "Y").getValue(freq)
                    } else {
                        val days = selected?.joinToString(",") { token -> weekdays.values.first { it.name.startsWith(token) }.name.take(3) }
                        "$freq:$every" + (days?.let { ":$it" } ?: fields["ANCHOR"]?.let { ":$it" } ?: "")
                    }
                    next(simple, base.toEpochDay(), time, completed)?.let { LocalDate.ofEpochDay(it.nextDueEpochDay) }
                }
            }
            target?.takeIf { date -> fields["UNTIL"]?.let { date.toEpochDay() <= (untilDay(it) ?: Long.MIN_VALUE) } ?: true }
                ?.let { Occurrence(it.toEpochDay(), time) }
        }
    } catch (_: RuntimeException) { null }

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
            recurrenceRule = advanceCount(rule), isCompleted = false, completedAt = 0, createdAt = stamp,
            updatedAt = stamp, deletedAt = 0, trashedAt = 0, focusMinutes = 0,
            extraReminders = task.extraReminders.filterIsInstance<TaskReminder.BeforeDue>(), isPinnedNotification = false,
        )
        val reset = items.filter { it.deletedAt == 0L }.map {
            it.copy(id = derivedId(id, it.id), taskId = id, isDone = false, updatedAt = stamp)
        }
        return Successor(next, reset)
    }

    private fun derivedId(scope: String, value: String): String =
        UUID.nameUUIDFromBytes("sahl-tasks:$scope:$value".toByteArray(Charsets.UTF_8)).toString()
}
