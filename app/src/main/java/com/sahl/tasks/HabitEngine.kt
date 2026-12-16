package com.sahl.tasks

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

enum class HabitDayStatus { DONE, PARTIAL, MISSED, NOT_SCHEDULED, FUTURE }
data class HabitCalendarDay(val date: LocalDate, val status: HabitDayStatus, val scheduledIndicator: Boolean = false)
data class HabitStats(val currentStreak: Int, val bestStreak: Int, val totalCompletions: Int,
    val completionRate30d: Double, val currentWeekProgress: Int)
data class HabitMissedCatchup(val missedDate: LocalDate, val daysAgo: Int)
enum class HabitDayBucket { SCHEDULED, CATCH_UP, NOT_SCHEDULED }
data class HabitDayEntry(val habit: Habit, val bucket: HabitDayBucket, val recentMissed: HabitMissedCatchup? = null)
data class HabitDayPartition(val scheduled: List<HabitDayEntry>, val other: List<HabitDayEntry>)

/** Weekdays use ISO day numbers (Monday = 1). Weeks run Monday through Sunday. */
object HabitEngine {
    internal fun startDate(h: Habit, zone: ZoneId = ZoneId.systemDefault()): LocalDate? =
        if (h.createdAt > 0L) Instant.ofEpochMilli(h.createdAt).atZone(zone).toLocalDate() else null

    internal fun isNonDaily(h: Habit): Boolean {
        if (h.frequencyType != HabitFrequency.WEEKDAYS) return false
        val days = h.weekdaysCsv.split(',').mapNotNull { it.trim().toIntOrNull() }.filter { it in 1..7 }.toSet()
        return days.isNotEmpty() && days.size < 7
    }

    internal fun scheduled(h: Habit, date: LocalDate): Boolean = when (h.frequencyType) {
        HabitFrequency.DAILY, HabitFrequency.WEEKLY_TARGET -> true
        HabitFrequency.WEEKDAYS -> date.dayOfWeek.value in h.weekdaysCsv.split(',').mapNotNull { it.trim().toIntOrNull() }
    }
    internal fun scheduled(h: Habit, epochDay: Long): Boolean = scheduled(h, LocalDate.ofEpochDay(epochDay))
    internal fun isScheduledIndicator(h: Habit, date: LocalDate, status: HabitDayStatus, start: LocalDate?): Boolean {
        if (status == HabitDayStatus.DONE || status == HabitDayStatus.PARTIAL || status == HabitDayStatus.MISSED) return false
        if (start != null && date < start) return false
        return scheduled(h, date)
    }
    private fun done(h: Habit, value: Int) = value >= if (h.goalType == HabitGoal.CHECK) 1 else h.targetCount.coerceAtLeast(1)
    private fun week(date: LocalDate): LocalDate = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    private fun values(logs: List<HabitLog>, id: String): Map<Long, Int> = logs.filter { it.habitId == id && it.deletedAt == 0L }.associate { it.epochDay to it.value }
    private fun status(h: Habit, date: LocalDate, today: LocalDate, values: Map<Long, Int>, start: LocalDate?): HabitDayStatus {
        if (date > today) return HabitDayStatus.FUTURE
        if (!scheduled(h, date)) return HabitDayStatus.NOT_SCHEDULED
        val value = values[date.toEpochDay()] ?: 0
        if (start != null && date < start) {
            return when {
                done(h, value) -> HabitDayStatus.DONE
                value > 0 -> HabitDayStatus.PARTIAL
                else -> HabitDayStatus.NOT_SCHEDULED
            }
        }
        return when { done(h, value) -> HabitDayStatus.DONE; value > 0 -> HabitDayStatus.PARTIAL; else -> HabitDayStatus.MISSED }
    }
    internal fun remainsToday(h: Habit, logs: List<HabitLog>, today: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Boolean {
        if (h.isArchived || h.deletedAt != 0L || !scheduled(h, today)) return false
        val start = startDate(h, zone)
        if (start != null && today < start) return false
        val day = today.toEpochDay()
        val logged = values(logs, h.id)
        if (done(h, logged[day] ?: 0)) return false
        if (h.frequencyType != HabitFrequency.WEEKLY_TARGET) return true
        val completed = (week(today).toEpochDay()..day).count { done(h, logged[it] ?: 0) }
        return completed < h.weeklyTarget.coerceAtLeast(1)
    }

    /**
     * Returns the most recent missed scheduled occurrence of a non-daily habit within [lookbackDays]
     * (strictly on or after [startDate]), provided the habit is active, not yet completed today,
     * and no later day after the missed occurrence was already completed.
     */
    fun recentMissedOccurrence(
        h: Habit,
        logs: List<HabitLog>,
        today: LocalDate,
        zone: ZoneId = ZoneId.systemDefault(),
        lookbackDays: Int = 3,
    ): HabitMissedCatchup? {
        if (h.isArchived || h.deletedAt != 0L || !isNonDaily(h) || lookbackDays <= 0) return null
        val logged = values(logs, h.id)
        if (done(h, logged[today.toEpochDay()] ?: 0)) return null
        val start = startDate(h, zone)
        for (offset in 1..lookbackDays) {
            val date = today.minusDays(offset.toLong())
            if (start != null && date < start) break
            val value = logged[date.toEpochDay()] ?: 0
            if (done(h, value)) return null
            if (scheduled(h, date)) {
                return if (value == 0) HabitMissedCatchup(date, offset) else null
            }
        }
        return null
    }

    /**
     * Partitions habits for [selectedDate] into scheduled habits and non-scheduled habits
     * (with recent missed catch-ups placed first in [HabitDayPartition.other]).
     */
    fun partitionForDay(
        habits: List<Habit>,
        logs: List<HabitLog>,
        selectedDate: LocalDate,
        today: LocalDate = selectedDate,
        zone: ZoneId = ZoneId.systemDefault(),
    ): HabitDayPartition {
        val scheduledList = mutableListOf<HabitDayEntry>()
        val catchUpList = mutableListOf<HabitDayEntry>()
        val notScheduledList = mutableListOf<HabitDayEntry>()
        for (h in habits) {
            val missed = if (!h.isArchived) recentMissedOccurrence(h, logs, today, zone) else null
            if (scheduled(h, selectedDate)) {
                scheduledList += HabitDayEntry(h, HabitDayBucket.SCHEDULED, missed)
            } else if (missed != null) {
                catchUpList += HabitDayEntry(h, HabitDayBucket.CATCH_UP, missed)
            } else {
                notScheduledList += HabitDayEntry(h, HabitDayBucket.NOT_SCHEDULED, null)
            }
        }
        return HabitDayPartition(scheduledList, catchUpList + notScheduledList)
    }

    fun calendar(h: Habit, logs: List<HabitLog>, year: Int, month: Int, today: LocalDate, zone: ZoneId = ZoneId.systemDefault()): List<List<HabitCalendarDay?>> {
        val ym = YearMonth.of(year, month); val first = ym.atDay(1); val v = values(logs, h.id)
        val start = startDate(h, zone)
        val cells = MutableList<HabitCalendarDay?>(first.dayOfWeek.value - 1) { null }
        for (d in 1..ym.lengthOfMonth()) {
            val date = ym.atDay(d)
            val dayStatus = status(h, date, today, v, start)
            cells.add(HabitCalendarDay(date, dayStatus, isScheduledIndicator(h, date, dayStatus, start)))
        }
        while (cells.size % 7 != 0) cells.add(null)
        return cells.chunked(7)
    }
    fun stats(h: Habit, logs: List<HabitLog>, today: LocalDate, zone: ZoneId = ZoneId.systemDefault()): HabitStats {
        val v = values(logs, h.id); val todayDay = today.toEpochDay()
        val startDay = startDate(h, zone)?.toEpochDay()
        val completed = v.filter { (day, value) -> day <= todayDay && done(h, value) && scheduled(h, LocalDate.ofEpochDay(day)) }.keys
        val weekStart = week(today).toEpochDay()
        val weekProgress = completed.count { it in weekStart..todayDay }
        val rateStart = maxOf(todayDay - 29, startDay ?: Long.MIN_VALUE)
        val last30 = if (rateStart > todayDay) emptyList() else (rateStart..todayDay).filter { scheduled(h, LocalDate.ofEpochDay(it)) }
        val rate = if (last30.isEmpty()) 0.0 else last30.count { it in completed }.toDouble() / last30.size
        if (completed.isEmpty() || (h.frequencyType == HabitFrequency.WEEKDAYS && (1..7).none { it in h.weekdaysCsv.split(',').mapNotNull { d -> d.trim().toIntOrNull() } })) return HabitStats(0, 0, 0, rate, weekProgress)
        if (h.frequencyType == HabitFrequency.WEEKLY_TARGET) {
            val weeks = completed.groupingBy { week(LocalDate.ofEpochDay(it)).toEpochDay() }.eachCount()
            val good = weeks.filterValues { it >= h.weeklyTarget.coerceAtLeast(1) }.keys.sorted()
            var best = 0; var streak = 0; var prev: Long? = null
            for (day in good) { streak = if (prev != null && day - prev == 7L) streak + 1 else 1; best = maxOf(best, streak); prev = day }
            var cursor = if (weekStart in good) weekStart else weekStart - 7
            var current = 0
            while (cursor in good) { current++; cursor -= 7 }
            return HabitStats(current, best, completed.size, rate, weekProgress)
        }
        val days = completed.sorted(); var best = 0; var streak = 0; var prev: Long? = null
        fun nextScheduled(day: Long): Long {
            var next = day + 1
            while (!scheduled(h, LocalDate.ofEpochDay(next))) next++
            return next
        }
        for (day in days) { streak = if (prev != null && nextScheduled(prev) == day) streak + 1 else 1; best = maxOf(best, streak); prev = day }
        var cursor = todayDay
        while (!scheduled(h, LocalDate.ofEpochDay(cursor))) cursor--
        if (cursor == todayDay && cursor !in completed) { cursor--; while (!scheduled(h, LocalDate.ofEpochDay(cursor))) cursor-- }
        var current = 0
        while (cursor in completed) { current++; cursor--; while (!scheduled(h, LocalDate.ofEpochDay(cursor))) cursor-- }
        return HabitStats(current, best, completed.size, rate, weekProgress)
    }
}
