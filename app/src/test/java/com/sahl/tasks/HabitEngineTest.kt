package com.sahl.tasks

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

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
    @Test fun newlyCreatedMidMonthDoesNotMarkEarlierDaysMissed() {
        val zone = ZoneId.of("Asia/Qatar")
        val createdOn = LocalDate.of(2026, 12, 16)
        val createdAt = ZonedDateTime.of(2026, 12, 16, 18, 45, 0, 0, zone).toInstant().toEpochMilli()
        val h = Habit("h", "Quran", createdAt = createdAt)

        val emptyDays = HabitEngine.calendar(h, emptyList(), 2026, 12, createdOn, zone)
            .flatten().filterNotNull().associateBy { it.date.dayOfMonth }
        for (d in 1..15) assertEquals("Day $d should not be MISSED", HabitDayStatus.NOT_SCHEDULED, emptyDays[d]?.status)
        for (d in 17..31) assertEquals("Day $d should be FUTURE", HabitDayStatus.FUTURE, emptyDays[d]?.status)

        val emptyStats = HabitEngine.stats(h, emptyList(), createdOn, zone)
        assertEquals(0.0, emptyStats.completionRate30d, 1e-9)
        assertEquals(0, emptyStats.currentStreak)

        val doneLogs = listOf(log("2026-12-16"))
        val doneDays = HabitEngine.calendar(h, doneLogs, 2026, 12, createdOn, zone)
            .flatten().filterNotNull().associateBy { it.date.dayOfMonth }
        assertEquals(HabitDayStatus.DONE, doneDays[16]?.status)
        for (d in 1..15) assertEquals(HabitDayStatus.NOT_SCHEDULED, doneDays[d]?.status)

        val doneStats = HabitEngine.stats(h, doneLogs, createdOn, zone)
        assertEquals(1.0, doneStats.completionRate30d, 1e-9)
        assertEquals(1, doneStats.currentStreak)
        assertEquals(1, doneStats.bestStreak)
        assertEquals(1, doneStats.totalCompletions)
    }
    @Test fun localStartOfDayNormalizationRespectsTimezone() {
        val zone = ZoneId.of("Asia/Qatar") // UTC+3
        // 2026-12-16 01:30 local is 2026-12-15 22:30 UTC; must still normalize to 2026-12-16 locally.
        val createdAt = ZonedDateTime.of(2026, 12, 16, 1, 30, 0, 0, zone).toInstant().toEpochMilli()
        val h = Habit("h", "Fajr", createdAt = createdAt)
        val createdOn = LocalDate.of(2026, 12, 16)

        assertEquals(createdOn, HabitEngine.startDate(h, zone))
        val days = HabitEngine.calendar(h, emptyList(), 2026, 12, createdOn, zone)
            .flatten().filterNotNull().associateBy { it.date.dayOfMonth }
        assertEquals(HabitDayStatus.NOT_SCHEDULED, days[15]?.status)
    }
    @Test fun activeDaysOnOrAfterStartDatePreserveDonePartialMissedAndRate() {
        val zone = ZoneId.of("UTC")
        val createdAt = ZonedDateTime.of(2026, 12, 16, 10, 0, 0, 0, zone).toInstant().toEpochMilli()
        val h = Habit("h", "Water", goalType = HabitGoal.COUNT, targetCount = 3, createdAt = createdAt)
        val evalToday = LocalDate.of(2026, 12, 19)
        val logs = listOf(log("2026-12-16", 3), log("2026-12-17", 1), log("2026-12-19", 3))

        val days = HabitEngine.calendar(h, logs, 2026, 12, evalToday, zone)
            .flatten().filterNotNull().associateBy { it.date.dayOfMonth }
        for (d in 1..15) assertEquals(HabitDayStatus.NOT_SCHEDULED, days[d]?.status)
        assertEquals(HabitDayStatus.DONE, days[16]?.status)
        assertEquals(HabitDayStatus.PARTIAL, days[17]?.status)
        assertEquals(HabitDayStatus.MISSED, days[18]?.status)
        assertEquals(HabitDayStatus.DONE, days[19]?.status)
        for (d in 20..31) assertEquals(HabitDayStatus.FUTURE, days[d]?.status)

        val stats = HabitEngine.stats(h, logs, evalToday, zone)
        assertEquals(2.0 / 4.0, stats.completionRate30d, 1e-9)
        assertEquals(1, stats.currentStreak)
        assertEquals(1, stats.bestStreak)
        assertEquals(2, stats.totalCompletions)
    }
    @Test fun weekdaysHabitCreatedMidMonthCountsOnlyScheduledDaysFromStart() {
        val zone = ZoneId.of("UTC")
        val createdAt = ZonedDateTime.of(2026, 12, 16, 8, 0, 0, 0, zone).toInstant().toEpochMilli()
        val h = Habit("h", "Study", frequencyType = HabitFrequency.WEEKDAYS, weekdaysCsv = "1,2,3,4,5", createdAt = createdAt)
        val evalToday = LocalDate.of(2026, 12, 20) // Sunday
        val logs = listOf(log("2026-12-16"), log("2026-12-18"))

        val days = HabitEngine.calendar(h, logs, 2026, 12, evalToday, zone)
            .flatten().filterNotNull().associateBy { it.date.dayOfMonth }
        for (d in 1..15) assertEquals(HabitDayStatus.NOT_SCHEDULED, days[d]?.status)
        assertEquals(HabitDayStatus.DONE, days[16]?.status)
        assertEquals(HabitDayStatus.MISSED, days[17]?.status)
        assertEquals(HabitDayStatus.DONE, days[18]?.status)
        assertEquals(HabitDayStatus.NOT_SCHEDULED, days[19]?.status)
        assertEquals(HabitDayStatus.NOT_SCHEDULED, days[20]?.status)
        for (d in 21..31) assertEquals(HabitDayStatus.FUTURE, days[d]?.status)

        val stats = HabitEngine.stats(h, logs, evalToday, zone)
        assertEquals(2.0 / 3.0, stats.completionRate30d, 1e-9)
        assertEquals(1, stats.currentStreak)
        assertEquals(1, stats.bestStreak)
        assertEquals(2, stats.totalCompletions)
    }
    @Test fun scheduledIndicatorMarksFutureScheduledDaysAndExcludesPreStartAndLoggedDays() {
        val zone = ZoneId.of("Asia/Qatar")
        val createdAt = ZonedDateTime.of(2026, 12, 16, 10, 0, 0, 0, zone).toInstant().toEpochMilli()
        val h = Habit("h", "Water", goalType = HabitGoal.COUNT, targetCount = 3, createdAt = createdAt)
        val evalToday = LocalDate.of(2026, 12, 19)
        val logs = listOf(log("2026-12-16", 3), log("2026-12-17", 1), log("2026-12-19", 3))

        val days = HabitEngine.calendar(h, logs, 2026, 12, evalToday, zone)
            .flatten().filterNotNull().associateBy { it.date.dayOfMonth }
        for (d in 1..15) assertFalse("Pre-start day $d must stay plain", days[d]!!.scheduledIndicator)
        for (d in 16..19) assertFalse("Done/Partial/Missed day $d must not show scheduled indicator", days[d]!!.scheduledIndicator)
        for (d in 20..31) {
            assertEquals(HabitDayStatus.FUTURE, days[d]?.status)
            assertTrue("Future scheduled day $d should show scheduled indicator", days[d]!!.scheduledIndicator)
        }
    }
    @Test fun scheduledIndicatorRespectsWeekdaysScheduleAndPreStartDays() {
        val zone = ZoneId.of("UTC")
        // 2026-12-16 is Wednesday (3). Schedule: Mon(1), Wed(3), Fri(5).
        val createdAt = ZonedDateTime.of(2026, 12, 16, 8, 0, 0, 0, zone).toInstant().toEpochMilli()
        val h = Habit("h", "Gym", frequencyType = HabitFrequency.WEEKDAYS, weekdaysCsv = "1,3,5", createdAt = createdAt)
        val evalToday = LocalDate.of(2026, 12, 16)

        val days = HabitEngine.calendar(h, emptyList(), 2026, 12, evalToday, zone)
            .flatten().filterNotNull().associateBy { it.date.dayOfMonth }
        for (d in 1..15) assertFalse("Pre-start day $d must not be scheduled", days[d]!!.scheduledIndicator)
        assertEquals(HabitDayStatus.MISSED, days[16]?.status)
        assertFalse(days[16]!!.scheduledIndicator)

        val scheduledFutureDays = setOf(18, 21, 23, 25, 28, 30)
        for (d in 17..31) {
            assertEquals(HabitDayStatus.FUTURE, days[d]?.status)
            assertEquals("Day $d scheduledIndicator mismatch", d in scheduledFutureDays, days[d]!!.scheduledIndicator)
        }
    }
    @Test fun scheduledIndicatorRespectsFutureStartDateAndLocalTimezone() {
        val zone = ZoneId.of("Asia/Qatar") // UTC+3
        // 2026-12-20 01:15 local is 2026-12-19 22:15 UTC; local start date is 2026-12-20.
        val createdAt = ZonedDateTime.of(2026, 12, 20, 1, 15, 0, 0, zone).toInstant().toEpochMilli()
        val h = Habit("h", "Read", frequencyType = HabitFrequency.WEEKLY_TARGET, weeklyTarget = 3, createdAt = createdAt)
        val evalToday = LocalDate.of(2026, 12, 16)

        val days = HabitEngine.calendar(h, emptyList(), 2026, 12, evalToday, zone)
            .flatten().filterNotNull().associateBy { it.date.dayOfMonth }
        for (d in 1..19) assertFalse("Day $d before local start date must remain plain", days[d]!!.scheduledIndicator)
        for (d in 20..31) assertTrue("Day $d on/after local start date should be scheduled", days[d]!!.scheduledIndicator)
    }
    @Test fun recentMissedOccurrenceDetectsNonDailyWithinThreeDays() {
        val zone = ZoneId.of("UTC")
        // 2026-12-07 is Monday (1); 2026-12-10 is Thursday (4).
        val createdAt = ZonedDateTime.of(2026, 12, 7, 8, 0, 0, 0, zone).toInstant().toEpochMilli()
        val monThu = Habit("h", "Gym", frequencyType = HabitFrequency.WEEKDAYS, weekdaysCsv = "1,4", createdAt = createdAt)

        assertEquals(HabitMissedCatchup(LocalDate.of(2026, 12, 7), 1),
            HabitEngine.recentMissedOccurrence(monThu, emptyList(), LocalDate.of(2026, 12, 8), zone))
        assertEquals(HabitMissedCatchup(LocalDate.of(2026, 12, 7), 2),
            HabitEngine.recentMissedOccurrence(monThu, emptyList(), LocalDate.of(2026, 12, 9), zone))
        assertEquals(HabitMissedCatchup(LocalDate.of(2026, 12, 7), 3),
            HabitEngine.recentMissedOccurrence(monThu, emptyList(), LocalDate.of(2026, 12, 10), zone))

        val monOnly = monThu.copy(weekdaysCsv = "1")
        assertNull("Occurrences older than 3 days must not surface",
            HabitEngine.recentMissedOccurrence(monOnly, emptyList(), LocalDate.of(2026, 12, 11), zone))
    }
    @Test fun recentMissedOccurrenceRespectsStartDateAndTimezone() {
        val zone = ZoneId.of("Asia/Qatar") // UTC+3
        // Created Tuesday 2026-12-08 01:00 local (2026-12-07 22:00 UTC); Monday 2026-12-07 is before local startDate.
        val createdAt = ZonedDateTime.of(2026, 12, 8, 1, 0, 0, 0, zone).toInstant().toEpochMilli()
        val h = Habit("h", "Gym", frequencyType = HabitFrequency.WEEKDAYS, weekdaysCsv = "1,3,5", createdAt = createdAt)

        assertNull("Must never count scheduled days before local startDate",
            HabitEngine.recentMissedOccurrence(h, emptyList(), LocalDate.of(2026, 12, 8), zone))
    }
    @Test fun recentMissedOccurrenceExcludesDailyPartialDoneAndCompletedToday() {
        val zone = ZoneId.of("UTC")
        val createdAt = ZonedDateTime.of(2026, 12, 7, 8, 0, 0, 0, zone).toInstant().toEpochMilli()
        val tuesday = LocalDate.of(2026, 12, 8)
        val wednesday = LocalDate.of(2026, 12, 9)

        val daily = Habit("h", "Read", frequencyType = HabitFrequency.DAILY, createdAt = createdAt)
        val weekly = Habit("h", "Read", frequencyType = HabitFrequency.WEEKLY_TARGET, weeklyTarget = 3, createdAt = createdAt)
        val allSeven = Habit("h", "Read", frequencyType = HabitFrequency.WEEKDAYS, weekdaysCsv = "1,2,3,4,5,6,7", createdAt = createdAt)
        assertNull(HabitEngine.recentMissedOccurrence(daily, emptyList(), tuesday, zone))
        assertNull(HabitEngine.recentMissedOccurrence(weekly, emptyList(), tuesday, zone))
        assertNull(HabitEngine.recentMissedOccurrence(allSeven, emptyList(), tuesday, zone))

        val countHabit = Habit("h", "Pages", frequencyType = HabitFrequency.WEEKDAYS, weekdaysCsv = "1,4",
            goalType = HabitGoal.COUNT, targetCount = 3, createdAt = createdAt)
        assertNull("PARTIAL on missed day should not be treated as MISSED",
            HabitEngine.recentMissedOccurrence(countHabit, listOf(log("2026-12-07", 1)), tuesday, zone))
        assertNull("DONE on missed day should clear badge",
            HabitEngine.recentMissedOccurrence(countHabit, listOf(log("2026-12-07", 3)), tuesday, zone))
        assertNull("Completed today should clear badge",
            HabitEngine.recentMissedOccurrence(countHabit, listOf(log("2026-12-08", 3)), tuesday, zone))
        assertNull("Completed on an intermediate day should clear badge",
            HabitEngine.recentMissedOccurrence(countHabit, listOf(log("2026-12-08", 3)), wednesday, zone))
        assertNull("Archived habit should not surface catch-up",
            HabitEngine.recentMissedOccurrence(countHabit.copy(isArchived = true), emptyList(), tuesday, zone))
    }
}
