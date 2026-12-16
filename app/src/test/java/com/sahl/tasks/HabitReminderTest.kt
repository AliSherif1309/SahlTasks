package com.sahl.tasks

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HabitReminderTest {
    private val zone = ZoneId.of("UTC")
    private val monday = LocalDate.of(2026, 12, 7)
    private fun time(date: LocalDate, hour: Int) = date.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    @Test fun dailyAndWeeklyTargetAdvanceWhenCompleted() {
        for (frequency in listOf(HabitFrequency.DAILY, HabitFrequency.WEEKLY_TARGET)) {
            val habit = Habit("h", "Read", frequencyType = frequency, reminderTimeMin = 600)
            assertEquals(time(monday, 10), TaskScheduler.nextHabitAlarms(habit, time(monday, 9), zone, false, emptyList())[0])
            assertEquals(time(monday.plusDays(1), 10), TaskScheduler.nextHabitAlarms(habit, time(monday, 9), zone, true, emptyList())[0])
        }
    }

    @Test fun weekdaysSkipUnscheduledDays() {
        val habit = Habit("h", "Read", frequencyType = HabitFrequency.WEEKDAYS, weekdaysCsv = "3,5", reminderTimeMin = 600)
        assertEquals(time(monday.plusDays(2), 10), TaskScheduler.nextHabitAlarms(habit, time(monday, 9), zone, false, emptyList())[0])
    }

    @Test fun reminderTimesAreSortedDeduplicatedCappedAndKeepTheLegacyPrimary() {
        val habit = Habit("h", "Read").withReminderTimes(listOf(1439, 600, 300, 600, 240, 0, 900, -1, 1440))
        assertEquals(listOf(0, 240, 300, 600, 900), habit.reminderTimes())
        assertEquals(0, habit.reminderTimeMin)
        assertEquals(listOf(240, 300, 600, 900), habit.extraReminderTimes)
        assertEquals(null, habit.withReminderTimes(emptyList()).reminderTimeMin)
    }

    @Test fun eachTimeAdvancesIndependentlyAndPrayerUsesItsOwnSlot() {
        val habit = Habit("h", "Read", prayerAnchor = "fajr").withReminderTimes(listOf(480, 600))
        val prayer = AdhanUnionBridge.Prayer(0, time(monday, 9))
        val now = time(monday, 8)
        assertEquals(mapOf(0 to time(monday.plusDays(1), 8), 1 to time(monday, 10), 5 to time(monday, 9)),
            TaskScheduler.nextHabitAlarms(habit, now, zone, false, listOf(prayer)))
        assertEquals(mapOf(0 to time(monday.plusDays(1), 8), 1 to time(monday.plusDays(1), 10)),
            TaskScheduler.nextHabitAlarms(habit, now, zone, true, listOf(prayer)))
        val coincident = prayer.copy(timeMillis = time(monday, 10))
        assertEquals(mapOf(0 to time(monday.plusDays(1), 8), 1 to time(monday, 10)),
            TaskScheduler.nextHabitAlarms(habit, now, zone, false, listOf(coincident)))
    }

    @Test fun habitRequestCodesAreStableAndDistinctAcrossSlots() {
        val first = (0 until MAX_HABIT_REMINDERS).map { TaskScheduler.habitRequestCode("habit-a", it) }
        val second = (0 until MAX_HABIT_REMINDERS).map { TaskScheduler.habitRequestCode("habit-b", it) }
        assertEquals(first, (0 until MAX_HABIT_REMINDERS).map { TaskScheduler.habitRequestCode("habit-a", it) })
        assertEquals(10, (first + second).toSet().size)
    }

    @Test fun habitAndTaskIdentitiesAreDistinct() {
        assertNotEquals(TaskScheduler.taskUri("same"), TaskScheduler.habitUri("same"))
        assertNotEquals(0, TaskScheduler.HABIT_REQUEST_CODE)
    }

    @Test fun catchupAlarmSchedulesSingleNextDayReminderAndCancelsOnDoneOrPartial() {
        val createdAt = time(monday, 8)
        val habit = Habit("h", "Gym", frequencyType = HabitFrequency.WEEKDAYS, weekdaysCsv = "1,3,5",
            goalType = HabitGoal.COUNT, targetCount = 3, reminderTimeMin = 600, createdAt = createdAt)
        val tuesday = monday.plusDays(1)

        // On scheduled Monday (incomplete), arms single follow-up for Tuesday at 10:00.
        assertEquals(
            TaskScheduler.HabitCatchupAlarm(monday, time(tuesday, 10)),
            TaskScheduler.nextHabitCatchupAlarm(habit, emptyList(), time(monday, 9), zone, emptyList()),
        )
        // Marking Monday PARTIAL or DONE cancels the catch-up alarm.
        assertEquals(null, TaskScheduler.nextHabitCatchupAlarm(
            habit, listOf(HabitLog("h", monday.toEpochDay(), 1)), time(monday, 9), zone, emptyList()))
        assertEquals(null, TaskScheduler.nextHabitCatchupAlarm(
            habit, listOf(HabitLog("h", monday.toEpochDay(), 3)), time(monday, 9), zone, emptyList()))

        // On Tuesday morning before 10:00 (Monday still missed), catch-up stays armed for Tuesday 10:00.
        assertEquals(
            TaskScheduler.HabitCatchupAlarm(monday, time(tuesday, 10)),
            TaskScheduler.nextHabitCatchupAlarm(habit, emptyList(), time(tuesday, 8), zone, emptyList()),
        )
        // Once Tuesday 10:00 passes, no second catch-up alarm is scheduled.
        assertEquals(null, TaskScheduler.nextHabitCatchupAlarm(habit, emptyList(), time(tuesday, 11), zone, emptyList()))
        // Logging PARTIAL or DONE for Monday or Tuesday cancels Tuesday's catch-up.
        assertEquals(null, TaskScheduler.nextHabitCatchupAlarm(
            habit, listOf(HabitLog("h", monday.toEpochDay(), 1)), time(tuesday, 8), zone, emptyList()))
        assertEquals(null, TaskScheduler.nextHabitCatchupAlarm(
            habit, listOf(HabitLog("h", tuesday.toEpochDay(), 1)), time(tuesday, 8), zone, emptyList()))
    }

    @Test fun catchupAlarmRespectsStartDateAndIgnoresDailyOrReminderlessHabits() {
        val tuesday = monday.plusDays(1)
        val createdOnTuesday = Habit("h", "Gym", frequencyType = HabitFrequency.WEEKDAYS, weekdaysCsv = "1,3,5",
            reminderTimeMin = 600, createdAt = time(tuesday, 7))
        assertEquals(null, TaskScheduler.nextHabitCatchupAlarm(createdOnTuesday, emptyList(), time(tuesday, 8), zone, emptyList()))

        val daily = Habit("h", "Read", frequencyType = HabitFrequency.DAILY, reminderTimeMin = 600, createdAt = time(monday, 8))
        val weekly = Habit("h", "Read", frequencyType = HabitFrequency.WEEKLY_TARGET, weeklyTarget = 3, reminderTimeMin = 600, createdAt = time(monday, 8))
        val noReminder = Habit("h", "Gym", frequencyType = HabitFrequency.WEEKDAYS, weekdaysCsv = "1,3,5", createdAt = time(monday, 8))
        assertEquals(null, TaskScheduler.nextHabitCatchupAlarm(daily, emptyList(), time(tuesday, 8), zone, emptyList()))
        assertEquals(null, TaskScheduler.nextHabitCatchupAlarm(weekly, emptyList(), time(tuesday, 8), zone, emptyList()))
        assertEquals(null, TaskScheduler.nextHabitCatchupAlarm(noReminder, emptyList(), time(tuesday, 8), zone, emptyList()))
    }
}
