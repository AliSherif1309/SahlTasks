package com.sahl.tasks

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class HabitEngineTest {
    private val today = LocalDate.of(2026, 12, 8)
    private fun log(date: String, value: Int = 1) = HabitLog("h", LocalDate.parse(date).toEpochDay(), value)
    @Test fun dailyAndRetroactive() {
        val h = Habit("h", "Read")
        val logs = listOf(log("2026-12-06"), log("2026-12-08"))
        assertEquals(1, HabitEngine.stats(h, logs, today).currentStreak)
        assertEquals(3, HabitEngine.stats(h, logs + log("2026-12-07"), today).bestStreak)
    }
    @Test fun weekdaysSkipWeekend() {
        val h = Habit("h", "Work", frequencyType = HabitFrequency.WEEKDAYS, weekdaysCsv = "1,2,3,4,5")
        assertEquals(2, HabitEngine.stats(h, listOf(log("2026-12-04"), log("2026-12-07")), today).currentStreak)
    }
    @Test fun missedFridayBreaksStreakOnSaturday() {
        val h = Habit("h", "Work", frequencyType = HabitFrequency.WEEKDAYS, weekdaysCsv = "1,2,3,4,5")
        assertEquals(0, HabitEngine.stats(h, listOf(log("2026-12-03")), LocalDate.of(2026, 12, 5)).currentStreak)
        val days = HabitEngine.calendar(h, emptyList(), 2026, 12, today).flatten().filterNotNull().associateBy { it.date.dayOfMonth }
        assertEquals(HabitDayStatus.NOT_SCHEDULED, days[5]?.status)
    }
    @Test fun weeklyAndCountCalendar() {
        val h = Habit("h", "Read", frequencyType = HabitFrequency.WEEKLY_TARGET, weeklyTarget = 2, goalType = HabitGoal.COUNT, targetCount = 3)
        val logs = listOf(log("2026-11-30", 3), log("2026-12-02", 3), log("2026-12-07", 3), log("2026-12-08", 3), log("2026-12-03", 1))
        assertEquals(2, HabitEngine.stats(h, logs, today).currentStreak)
        val days = HabitEngine.calendar(h, logs, 2026, 12, today).flatten().filterNotNull().associateBy { it.date.dayOfMonth }
        assertEquals(HabitDayStatus.PARTIAL, days[3]?.status)
        assertEquals(HabitDayStatus.DONE, days[7]?.status)
        assertEquals(HabitDayStatus.MISSED, days[4]?.status)
        assertEquals(HabitDayStatus.FUTURE, days[9]?.status)
    }
}
