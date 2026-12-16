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

/** Weekdays use ISO day numbers (Monday = 1). Weeks run Monday through Sunday. */
object HabitEngine {
    internal fun startDate(h: Habit, zone: ZoneId = ZoneId.systemDefault()): LocalDate? =
        if (h.createdAt > 0L) Instant.ofEpochMilli(h.createdAt).atZone(zone).toLocalDate() else null

    internal fun scheduled(h: Habit, date: LocalDate): Boolean = when (h.frequencyType) {
        HabitFrequency.DAILY, HabitFrequency.WEEKLY_TARGET -> true
        HabitFrequency.WEEKDAYS -> date.dayOfWeek.value in h.weekdaysCsv.split(',').mapNotNull { it.trim().toIntOrNull() }
    }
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
