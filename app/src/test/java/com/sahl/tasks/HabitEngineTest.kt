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
    @Test fun scheduledEpochDayMatchesLocalDate() {
        val monday = LocalDate.of(2026, 12, 7)
        val tuesday = LocalDate.of(2026, 12, 8)
        val daily = Habit("d", "Daily", frequencyType = HabitFrequency.DAILY)
        val weekly = Habit("w", "Weekly", frequencyType = HabitFrequency.WEEKLY_TARGET, weeklyTarget = 3)
        val monWed = Habit("mw", "MonWed", frequencyType = HabitFrequency.WEEKDAYS, weekdaysCsv = "1,3")

        assertTrue(HabitEngine.scheduled(daily, tuesday.toEpochDay()))
        assertTrue(HabitEngine.scheduled(weekly, tuesday.toEpochDay()))
        assertTrue(HabitEngine.scheduled(monWed, monday.toEpochDay()))
        assertFalse(HabitEngine.scheduled(monWed, tuesday.toEpochDay()))
    }
    @Test fun partitionForDaySeparatesScheduledCatchUpAndNotScheduled() {
        val zone = ZoneId.of("UTC")
        val createdAt = ZonedDateTime.of(2026, 12, 1, 8, 0, 0, 0, zone).toInstant().toEpochMilli()
        val tuesday = LocalDate.of(2026, 12, 8) // ISO day 2

        val daily = Habit("daily", "Water", frequencyType = HabitFrequency.DAILY, createdAt = createdAt)
        val tueThu = Habit("tue", "Reading", frequencyType = HabitFrequency.WEEKDAYS, weekdaysCsv = "2,4", createdAt = createdAt)
        val monCompleted = Habit("monDone", "Stretch", frequencyType = HabitFrequency.WEEKDAYS, weekdaysCsv = "1,5", createdAt = createdAt)
        val monMissed = Habit("monMissed", "Gym", frequencyType = HabitFrequency.WEEKDAYS, weekdaysCsv = "1,5", createdAt = createdAt)

        val logs = listOf(HabitLog("monDone", LocalDate.of(2026, 12, 7).toEpochDay(), 1))
        val partition = HabitEngine.partitionForDay(
            listOf(daily, monCompleted, tueThu, monMissed),
            logs,
            selectedDate = tuesday,
            today = tuesday,
            zone = zone,
        )

        assertEquals(listOf("daily", "tue"), partition.scheduled.map { it.habit.id })
        assertTrue(partition.scheduled.all { it.bucket == HabitDayBucket.SCHEDULED })

        assertEquals(listOf("monMissed", "monDone"), partition.other.map { it.habit.id })
        assertEquals(HabitDayBucket.CATCH_UP, partition.other[0].bucket)
        assertEquals(HabitMissedCatchup(LocalDate.of(2026, 12, 7), 1), partition.other[0].recentMissed)
        assertEquals(HabitDayBucket.NOT_SCHEDULED, partition.other[1].bucket)
        assertNull(partition.other[1].recentMissed)
    }
    @Test fun partitionForDayHandlesEmptyScheduledDayAndPreservesScheduledCatchUp() {
        val zone = ZoneId.of("UTC")
        val createdAt = ZonedDateTime.of(2026, 12, 1, 8, 0, 0, 0, zone).toInstant().toEpochMilli()
        val saturday = LocalDate.of(2026, 12, 12) // ISO day 6
        val thursday = LocalDate.of(2026, 12, 10) // ISO day 4

        val friMissed = Habit("friMissed", "Run", frequencyType = HabitFrequency.WEEKDAYS, weekdaysCsv = "1,3,5", createdAt = createdAt)
        val friDone = Habit("friDone", "Notes", frequencyType = HabitFrequency.WEEKDAYS, weekdaysCsv = "1,3,5", createdAt = createdAt)
        val weekendPartition = HabitEngine.partitionForDay(
            listOf(friDone, friMissed),
            listOf(HabitLog("friDone", LocalDate.of(2026, 12, 11).toEpochDay(), 1)),
            selectedDate = saturday,
            today = saturday,
            zone = zone,
        )
        assertTrue(weekendPartition.scheduled.isEmpty())
        assertEquals(listOf("friMissed", "friDone"), weekendPartition.other.map { it.habit.id })
        assertEquals(HabitDayBucket.CATCH_UP, weekendPartition.other[0].bucket)
        assertEquals(HabitDayBucket.NOT_SCHEDULED, weekendPartition.other[1].bucket)

        val monThu = Habit("monThu", "Gym", frequencyType = HabitFrequency.WEEKDAYS, weekdaysCsv = "1,4", createdAt = createdAt)
        val thuPartition = HabitEngine.partitionForDay(
            listOf(monThu),
            emptyList(),
            selectedDate = thursday,
            today = thursday,
            zone = zone,
        )
        assertEquals(1, thuPartition.scheduled.size)
        assertTrue(thuPartition.other.isEmpty())
        assertEquals(HabitDayBucket.SCHEDULED, thuPartition.scheduled[0].bucket)
        assertEquals(HabitMissedCatchup(LocalDate.of(2026, 12, 7), 3), thuPartition.scheduled[0].recentMissed)
    }

    @Test fun globalDaySummaryAggregatesActiveHabitsAndExcludesArchivedAndDeleted() {
        val zone = ZoneId.of("UTC")
        val createdAt = ZonedDateTime.of(2026, 12, 1, 8, 0, 0, 0, zone).toInstant().toEpochMilli()
        val evalToday = LocalDate.of(2026, 12, 10)

        val checkHabit = Habit("c", "Meditate", createdAt = createdAt)
        val countHabit = Habit("k", "Water", goalType = HabitGoal.COUNT, targetCount = 3, createdAt = createdAt)
        val archivedHabit = Habit("arch", "Old", isArchived = true, createdAt = createdAt)
        val deletedHabit = Habit("del", "Removed", deletedAt = 1234L, createdAt = createdAt)
        val habits = listOf(checkHabit, countHabit, archivedHabit, deletedHabit)

        val logs = listOf(
            // Dec 5: both done
            HabitLog("c", LocalDate.of(2026, 12, 5).toEpochDay(), 1),
            HabitLog("k", LocalDate.of(2026, 12, 5).toEpochDay(), 3),
            // Dec 6: one done, one missed -> PARTIAL
            HabitLog("c", LocalDate.of(2026, 12, 6).toEpochDay(), 1),
            // Dec 7: count habit partially logged -> PARTIAL
            HabitLog("k", LocalDate.of(2026, 12, 7).toEpochDay(), 1),
            // Dec 8: deleted log must be ignored -> MISSED
            HabitLog("c", LocalDate.of(2026, 12, 8).toEpochDay(), 1, deletedAt = 999L),
        )

        val dec5 = HabitEngine.globalDaySummary(habits, logs, LocalDate.of(2026, 12, 5), evalToday, zone)
        assertEquals(HabitDayStatus.DONE, dec5.status)
        assertEquals(2, dec5.scheduledCount)
        assertEquals(2, dec5.completedCount)
        assertEquals(0, dec5.partialCount)

        val dec6 = HabitEngine.globalDaySummary(habits, logs, LocalDate.of(2026, 12, 6), evalToday, zone)
        assertEquals(HabitDayStatus.PARTIAL, dec6.status)
        assertEquals(2, dec6.scheduledCount)
        assertEquals(1, dec6.completedCount)
        assertEquals(0, dec6.partialCount)

        val dec7 = HabitEngine.globalDaySummary(habits, logs, LocalDate.of(2026, 12, 7), evalToday, zone)
        assertEquals(HabitDayStatus.PARTIAL, dec7.status)
        assertEquals(2, dec7.scheduledCount)
        assertEquals(0, dec7.completedCount)
        assertEquals(1, dec7.partialCount)

        val dec8 = HabitEngine.globalDaySummary(habits, logs, LocalDate.of(2026, 12, 8), evalToday, zone)
        assertEquals(HabitDayStatus.MISSED, dec8.status)
        assertEquals(2, dec8.scheduledCount)
        assertEquals(0, dec8.completedCount)
        assertEquals(0, dec8.partialCount)
    }

    @Test fun globalCalendarRespectsPreStartFutureAndMonthGrid() {
        val zone = ZoneId.of("Asia/Qatar")
        // Created on 2026-12-10; weekday habit Mon(1), Wed(3), Fri(5)
        val createdAt = ZonedDateTime.of(2026, 12, 10, 9, 0, 0, 0, zone).toInstant().toEpochMilli()
        val monWedFri = Habit("mwf", "Gym", frequencyType = HabitFrequency.WEEKDAYS, weekdaysCsv = "1,3,5", createdAt = createdAt)
        val evalToday = LocalDate.of(2026, 12, 12) // Saturday

        val grid = HabitEngine.globalCalendar(listOf(monWedFri), emptyList(), 2026, 12, evalToday, zone)
        assertTrue(grid.all { it.size == 7 })
        val days = grid.flatten().filterNotNull().associateBy { it.date.dayOfMonth }
        assertEquals(31, days.size)

        // Pre-start days 1..9 must be NOT_SCHEDULED with no scheduled indicator
        for (d in 1..9) {
            assertEquals(HabitDayStatus.NOT_SCHEDULED, days[d]!!.status)
            assertFalse(days[d]!!.scheduledIndicator)
        }
        // Dec 11 is Friday (scheduled, no log -> MISSED)
        assertEquals(HabitDayStatus.MISSED, days[11]!!.status)
        assertEquals(1, days[11]!!.scheduledCount)
        // Dec 12 is Saturday (not scheduled)
        assertEquals(HabitDayStatus.NOT_SCHEDULED, days[12]!!.status)
        // Dec 14 is Monday (future, scheduledIndicator = true), Dec 15 is Tuesday (future, scheduledIndicator = false)
        assertEquals(HabitDayStatus.FUTURE, days[14]!!.status)
        assertTrue(days[14]!!.scheduledIndicator)
        assertEquals(HabitDayStatus.FUTURE, days[15]!!.status)
        assertFalse(days[15]!!.scheduledIndicator)
    }

    @Test fun dayWindowNavigationBoundsAndShifting() {
        val refToday = LocalDate.of(2026, 12, 17)
        val minDate = HabitEngine.minNavigableDate(refToday)

        // Clamping future & too-old dates
        assertEquals(refToday, HabitEngine.clampDate(refToday.plusDays(10), refToday))
        assertEquals(minDate, HabitEngine.clampDate(minDate.minusDays(10), refToday))

        // Initial today window cannot shift forward past today
        val todayWindow = HabitEngine.dayWindow(refToday, refToday, refToday)
        assertEquals(7, todayWindow.days.size)
        assertEquals(refToday.minusDays(6), todayWindow.startDate)
        assertEquals(refToday, todayWindow.windowEndDate)
        assertFalse(HabitEngine.canShiftWindow(todayWindow, 1, refToday))
        assertTrue(HabitEngine.canShiftWindow(todayWindow, -1, refToday))
        assertEquals(todayWindow, HabitEngine.shiftWindowByWeeks(todayWindow, 1, refToday))

        // Shifting back 1 week moves both windowEndDate and selectedDate by 7 days
        val prevWeek = HabitEngine.shiftWindowByWeeks(todayWindow, -1, refToday)
        assertEquals(refToday.minusDays(7), prevWeek.windowEndDate)
        assertEquals(refToday.minusDays(7), prevWeek.selectedDate)
        assertTrue(HabitEngine.canShiftWindow(prevWeek, 1, refToday))

        // Partial forward clamp from today - 3 clamps windowEndDate to today
        val midWindow = HabitEngine.dayWindow(refToday.minusDays(4), refToday.minusDays(3), refToday)
        val clampedForward = HabitEngine.shiftWindowByWeeks(midWindow, 1, refToday)
        assertEquals(refToday, clampedForward.windowEndDate)
        assertTrue(clampedForward.selectedDate in clampedForward.startDate..clampedForward.windowEndDate)

        // Lower bound stops at minNavigableDate
        val minEnd = minDate.plusDays(6)
        val floorWindow = HabitEngine.dayWindow(minDate, minEnd, refToday)
        assertFalse(HabitEngine.canShiftWindow(floorWindow, -1, refToday))
        assertEquals(floorWindow, HabitEngine.shiftWindowByWeeks(floorWindow, -1, refToday))

        // Selecting an out-of-window date (e.g. from global calendar 45 days ago) brings it into view
        val farDate = refToday.minusDays(45)
        val jumped = HabitEngine.dayWindow(farDate, refToday, refToday)
        assertEquals(farDate, jumped.selectedDate)
        assertTrue(farDate in jumped.days)

        // Stepping day-by-day across window boundary shifts windowEndDate smoothly
        val leftBoundary = HabitEngine.dayWindow(refToday.minusDays(6), refToday, refToday)
        val steppedBack = HabitEngine.shiftSelectedDay(leftBoundary, -1, refToday)
        assertEquals(refToday.minusDays(7), steppedBack.selectedDate)
        assertEquals(refToday.minusDays(1), steppedBack.windowEndDate)
        assertEquals(refToday, HabitEngine.shiftSelectedDay(todayWindow, 1, refToday).selectedDate)
    }

    @Test fun offScheduleCatchUpCompletionShowsAsCatchUpOnCalendar() {
        val zone = ZoneId.of("UTC")
        // Habit scheduled only on Tuesdays (2), mirroring the user's weekly habit.
        val createdAt = ZonedDateTime.of(2026, 12, 1, 9, 0, 0, 0, zone).toInstant().toEpochMilli()
        val tuesdays = Habit("h", "Kenazole", frequencyType = HabitFrequency.WEEKDAYS, weekdaysCsv = "2", createdAt = createdAt)
        val evalToday = LocalDate.of(2027, 1, 1) // Friday
        val logs = listOf(
            log("2026-12-15"), // Tuesday (scheduled -> DONE)
            log("2026-12-22"), // Tuesday (scheduled -> DONE)
            // 2026-12-29 Tuesday missed (MISSED)
            log("2026-12-30"), // Wednesday (unscheduled -> CATCH_UP)
            HabitLog("h", LocalDate.of(2026, 12, 31).toEpochDay(), 1, deletedAt = 999L), // deleted -> NOT_SCHEDULED
        )

        val decDays = HabitEngine.calendar(tuesdays, logs, 2026, 12, evalToday, zone)
            .flatten().filterNotNull().associateBy { it.date.dayOfMonth }
        assertEquals(HabitDayStatus.DONE, decDays[15]?.status)
        assertEquals(HabitDayStatus.DONE, decDays[22]?.status)
        assertEquals(HabitDayStatus.MISSED, decDays[29]?.status)
        assertEquals(HabitDayStatus.CATCH_UP, decDays[30]?.status)
        assertFalse(decDays[30]!!.scheduledIndicator)
        assertEquals(HabitDayStatus.NOT_SCHEDULED, decDays[31]?.status)

        // Stats stay scoped to scheduled occurrences.
        val stats = HabitEngine.stats(tuesdays, logs, evalToday, zone)
        assertEquals(2, stats.totalCompletions)
        assertEquals(0, stats.currentStreak)
        assertEquals(2, stats.bestStreak)
        assertEquals(0.5, stats.completionRate30d, 1e-9)

        // Count habit logged off-schedule also appears as CATCH_UP.
        val countTue = Habit("ct", "Stretch", frequencyType = HabitFrequency.WEEKDAYS, weekdaysCsv = "2",
            goalType = HabitGoal.COUNT, targetCount = 3, createdAt = createdAt)
        val countDays = HabitEngine.calendar(countTue, listOf(HabitLog("ct", LocalDate.of(2026, 12, 30).toEpochDay(), 1)),
            2026, 12, evalToday, zone).flatten().filterNotNull().associateBy { it.date.dayOfMonth }
        assertEquals(HabitDayStatus.CATCH_UP, countDays[30]?.status)
    }

    @Test fun globalCalendarShowsCatchUpOnlyWhenDayHasNoScheduledHabits() {
        val zone = ZoneId.of("UTC")
        val createdAt = ZonedDateTime.of(2026, 12, 1, 9, 0, 0, 0, zone).toInstant().toEpochMilli()
        val tueHabit = Habit("tue", "Treatment", frequencyType = HabitFrequency.WEEKDAYS, weekdaysCsv = "2", createdAt = createdAt)
        val thuHabit = Habit("thu", "Review", frequencyType = HabitFrequency.WEEKDAYS, weekdaysCsv = "4", createdAt = createdAt)
        val evalToday = LocalDate.of(2027, 1, 1)

        // Catch-up on Wed Dec 30 (no scheduled habits) -> day status is CATCH_UP.
        val wedSummary = HabitEngine.globalDaySummary(
            listOf(tueHabit, thuHabit),
            listOf(HabitLog("tue", LocalDate.of(2026, 12, 30).toEpochDay(), 1)),
            LocalDate.of(2026, 12, 30), evalToday, zone,
        )
        assertEquals(HabitDayStatus.CATCH_UP, wedSummary.status)
        assertEquals(0, wedSummary.scheduledCount)
        assertFalse(wedSummary.scheduledIndicator)

        // Catch-up on Thu Dec 31 (thuHabit is scheduled and missed) -> day status stays MISSED.
        val thuSummary = HabitEngine.globalDaySummary(
            listOf(tueHabit, thuHabit),
            listOf(HabitLog("tue", LocalDate.of(2026, 12, 31).toEpochDay(), 1)),
            LocalDate.of(2026, 12, 31), evalToday, zone,
        )
        assertEquals(HabitDayStatus.MISSED, thuSummary.status)
        assertEquals(1, thuSummary.scheduledCount)
        assertEquals(0, thuSummary.completedCount)
    }
}
