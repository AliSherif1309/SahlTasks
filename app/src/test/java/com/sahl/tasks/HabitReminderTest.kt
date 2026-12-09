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
}
