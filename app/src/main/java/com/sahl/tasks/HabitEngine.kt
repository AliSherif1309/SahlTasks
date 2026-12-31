package com.sahl.tasks

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

enum class HabitDayStatus { DONE, PARTIAL, MISSED, CATCH_UP, NOT_SCHEDULED, FUTURE }
data class HabitCalendarDay(val date: LocalDate, val status: HabitDayStatus, val scheduledIndicator: Boolean = false)
data class HabitStats(val currentStreak: Int, val bestStreak: Int, val totalCompletions: Int,
    val completionRate30d: Double, val currentWeekProgress: Int)
data class HabitMissedCatchup(val missedDate: LocalDate, val daysAgo: Int)
enum class HabitDayBucket { SCHEDULED, CATCH_UP, NOT_SCHEDULED }
data class HabitDayEntry(val habit: Habit, val bucket: HabitDayBucket, val recentMissed: HabitMissedCatchup? = null)
data class HabitDayPartition(val scheduled: List<HabitDayEntry>, val other: List<HabitDayEntry>)
data class GlobalHabitDaySummary(
    val date: LocalDate,
    val scheduledCount: Int,
    val completedCount: Int,
    val partialCount: Int,
    val status: HabitDayStatus,
    val scheduledIndicator: Boolean = false,
)
data class HabitDayWindow(
    val selectedDate: LocalDate,
    val windowEndDate: LocalDate,
) {
    val startDate: LocalDate get() = windowEndDate.minusDays(6)
    val days: List<LocalDate> get() = (6 downTo 0).map { windowEndDate.minusDays(it.toLong()) }
}

/** Weekdays use ISO day numbers (Monday = 1). Weeks run Monday through Sunday. */
object HabitEngine {
    const val MAX_HISTORY_YEARS = 5L

    fun minNavigableDate(today: LocalDate): LocalDate = today.minusYears(MAX_HISTORY_YEARS)

    fun clampDate(date: LocalDate, today: LocalDate): LocalDate =
        date.coerceIn(minNavigableDate(today), today)

    fun dayWindow(selectedDate: LocalDate, windowEndDate: LocalDate, today: LocalDate): HabitDayWindow {
        val minDate = minNavigableDate(today)
        val minEnd = minDate.plusDays(6).coerceAtMost(today)
        val clampedSelected = clampDate(selectedDate, today)
        var clampedEnd = windowEndDate.coerceIn(minEnd, today)
        if (clampedSelected < clampedEnd.minusDays(6) || clampedSelected > clampedEnd) {
            clampedEnd = clampedSelected.plusDays(3).coerceIn(minEnd, today)
        }
        return HabitDayWindow(clampedSelected, clampedEnd)
    }

    fun shiftWindowByWeeks(current: HabitDayWindow, deltaWeeks: Long, today: LocalDate): HabitDayWindow {
        val base = dayWindow(current.selectedDate, current.windowEndDate, today)
        val minEnd = minNavigableDate(today).plusDays(6).coerceAtMost(today)
        val newEnd = base.windowEndDate.plusWeeks(deltaWeeks).coerceIn(minEnd, today)
        val actualDays = newEnd.toEpochDay() - base.windowEndDate.toEpochDay()
        val newSelected = base.selectedDate.plusDays(actualDays).coerceIn(newEnd.minusDays(6), newEnd)
        return HabitDayWindow(newSelected, newEnd)
    }

    fun shiftSelectedDay(current: HabitDayWindow, deltaDays: Long, today: LocalDate): HabitDayWindow {
        val base = dayWindow(current.selectedDate, current.windowEndDate, today)
        val newSelected = clampDate(base.selectedDate.plusDays(deltaDays), today)
        val minEnd = minNavigableDate(today).plusDays(6).coerceAtMost(today)
        val newEnd = when {
            newSelected > base.windowEndDate -> newSelected
            newSelected < base.windowEndDate.minusDays(6) -> newSelected.plusDays(6)
            else -> base.windowEndDate
        }.coerceIn(minEnd, today)
        return HabitDayWindow(newSelected, newEnd)
    }

    fun canShiftWindow(current: HabitDayWindow, deltaWeeks: Long, today: LocalDate): Boolean =
        shiftWindowByWeeks(current, deltaWeeks, today).windowEndDate !=
            dayWindow(current.selectedDate, current.windowEndDate, today).windowEndDate
    internal fun startDate(h: Habit, zone: ZoneId = ZoneId.systemDefault()): LocalDate? =
        if (h.createdAt > 0L) Instant.ofEpochMilli(h.createdAt).atZone(zone).toLocalDate() else null

    internal fun weekdaysOf(h: Habit): Set<Int> =
        h.weekdaysCsv.split(',').mapNotNull { it.trim().toIntOrNull() }.filter { it in 1..7 }.toSet()

    internal fun isNonDaily(h: Habit): Boolean {
        if (h.frequencyType != HabitFrequency.WEEKDAYS) return false
        val days = weekdaysOf(h)
        return days.isNotEmpty() && days.size < 7
    }

    internal fun scheduled(h: Habit, date: LocalDate): Boolean = when (h.frequencyType) {
        HabitFrequency.DAILY, HabitFrequency.WEEKLY_TARGET -> true
        HabitFrequency.WEEKDAYS -> date.dayOfWeek.value in weekdaysOf(h)
    }
    internal fun scheduled(h: Habit, epochDay: Long): Boolean = scheduled(h, LocalDate.ofEpochDay(epochDay))
    internal fun targetCount(h: Habit): Int =
        if (h.goalType == HabitGoal.CHECK) 1 else h.targetCount.coerceAtLeast(1)
    internal fun isCompletedForDate(h: Habit, logsByHabit: Map<String, HabitLog>, date: LocalDate): Boolean {
        val log = logsByHabit[h.id] ?: return false
        return log.epochDay == date.toEpochDay() && log.deletedAt == 0L && log.value >= targetCount(h)
    }
    internal fun isDueIncompleteForDate(h: Habit, logsByHabit: Map<String, HabitLog>, date: LocalDate): Boolean =
        !h.isArchived && h.deletedAt == 0L && scheduled(h, date) && !isCompletedForDate(h, logsByHabit, date)
    internal data class DigestProgress(
        val completedToday: Int,
        val totalDueToday: Int,
        val remaining: List<Habit>,
    )

    internal fun digestProgressForDate(
        habits: List<Habit>,
        logs: List<HabitLog>,
        date: LocalDate,
    ): DigestProgress {
        val day = date.toEpochDay()
        val todayLogs = logs.filter { it.epochDay == day && it.deletedAt == 0L }.associateBy { it.habitId }
        val scheduledToday = habits.filter { !it.isArchived && it.deletedAt == 0L && scheduled(it, date) }
        val remaining = scheduledToday.filter { !isCompletedForDate(it, todayLogs, date) }
        return DigestProgress(
            completedToday = scheduledToday.size - remaining.size,
            totalDueToday = scheduledToday.size,
            remaining = remaining,
        )
    }

    internal fun dueIncompleteForDate(habits: List<Habit>, logs: List<HabitLog>, date: LocalDate): List<Habit> =
        digestProgressForDate(habits, logs, date).remaining
    internal fun isScheduledIndicator(h: Habit, date: LocalDate, status: HabitDayStatus, start: LocalDate?): Boolean {
        if (status == HabitDayStatus.DONE || status == HabitDayStatus.PARTIAL || status == HabitDayStatus.MISSED || status == HabitDayStatus.CATCH_UP) return false
        if (start != null && date < start) return false
        return scheduled(h, date)
    }
    private fun done(h: Habit, value: Int) = value >= targetCount(h)
    private fun week(date: LocalDate): LocalDate = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    private fun values(logs: List<HabitLog>, id: String): Map<Long, Int> = logs.filter { it.habitId == id && it.deletedAt == 0L }.associate { it.epochDay to it.value }
    private fun status(h: Habit, date: LocalDate, today: LocalDate, values: Map<Long, Int>, start: LocalDate?): HabitDayStatus {
        if (date > today) return HabitDayStatus.FUTURE
        val value = values[date.toEpochDay()] ?: 0
        if (!scheduled(h, date)) {
            return if (value > 0) HabitDayStatus.CATCH_UP else HabitDayStatus.NOT_SCHEDULED
        }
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

    private fun globalDaySummary(
        activeHabits: List<Habit>,
        logsByHabit: Map<String, Map<Long, Int>>,
        starts: Map<String, LocalDate?>,
        date: LocalDate,
        today: LocalDate,
    ): GlobalHabitDaySummary {
        var scheduledCount = 0
        var completedCount = 0
        var partialCount = 0
        var catchUpCount = 0
        for (h in activeHabits) {
            val v = logsByHabit[h.id].orEmpty()
            val start = starts[h.id]
            val dayStatus = status(h, date, today, v, start)
            val scheduledInd = isScheduledIndicator(h, date, dayStatus, start)
            if (date > today) {
                if (scheduledInd) scheduledCount++
            } else {
                when (dayStatus) {
                    HabitDayStatus.DONE -> {
                        scheduledCount++
                        completedCount++
                    }
                    HabitDayStatus.PARTIAL -> {
                        scheduledCount++
                        partialCount++
                    }
                    HabitDayStatus.MISSED -> scheduledCount++
                    HabitDayStatus.CATCH_UP -> catchUpCount++
                    HabitDayStatus.NOT_SCHEDULED, HabitDayStatus.FUTURE -> Unit
                }
            }
        }
        val (status, scheduledIndicator) = when {
            date > today -> HabitDayStatus.FUTURE to (scheduledCount > 0)
            scheduledCount == 0 && catchUpCount > 0 -> HabitDayStatus.CATCH_UP to false
            scheduledCount == 0 -> HabitDayStatus.NOT_SCHEDULED to false
            completedCount == scheduledCount -> HabitDayStatus.DONE to false
            completedCount > 0 || partialCount > 0 -> HabitDayStatus.PARTIAL to false
            else -> HabitDayStatus.MISSED to false
        }
        return GlobalHabitDaySummary(date, scheduledCount, completedCount, partialCount, status, scheduledIndicator)
    }

    fun globalDaySummary(
        habits: List<Habit>,
        logs: List<HabitLog>,
        date: LocalDate,
        today: LocalDate,
        zone: ZoneId = ZoneId.systemDefault(),
    ): GlobalHabitDaySummary {
        val active = habits.filter { !it.isArchived && it.deletedAt == 0L }
        val activeIds = active.map { it.id }.toSet()
        val logsByHabit = logs
            .filter { it.deletedAt == 0L && it.habitId in activeIds }
            .groupBy { it.habitId }
            .mapValues { (_, list) -> list.associate { it.epochDay to it.value } }
        val starts = active.associate { it.id to startDate(it, zone) }
        return globalDaySummary(active, logsByHabit, starts, date, today)
    }

    fun globalCalendar(
        habits: List<Habit>,
        logs: List<HabitLog>,
        year: Int,
        month: Int,
        today: LocalDate,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<List<GlobalHabitDaySummary?>> {
        val active = habits.filter { !it.isArchived && it.deletedAt == 0L }
        val activeIds = active.map { it.id }.toSet()
        val logsByHabit = logs
            .filter { it.deletedAt == 0L && it.habitId in activeIds }
            .groupBy { it.habitId }
            .mapValues { (_, list) -> list.associate { it.epochDay to it.value } }
        val starts = active.associate { it.id to startDate(it, zone) }
        val ym = YearMonth.of(year, month)
        val first = ym.atDay(1)
        val cells = MutableList<GlobalHabitDaySummary?>(first.dayOfWeek.value - 1) { null }
        for (d in 1..ym.lengthOfMonth()) {
            cells.add(globalDaySummary(active, logsByHabit, starts, ym.atDay(d), today))
        }
        while (cells.size % 7 != 0) cells.add(null)
        return cells.chunked(7)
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
