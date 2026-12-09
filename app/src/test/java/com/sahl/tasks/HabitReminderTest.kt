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
            assertEquals(time(monday, 10), TaskScheduler.nextHabitAt(habit, time(monday, 9), zone, false, emptyList()))
            assertEquals(time(monday.plusDays(1), 10), TaskScheduler.nextHabitAt(habit, time(monday, 9), zone, true, emptyList()))
        }
    }

    @Test fun weekdaysSkipUnscheduledDays() {
        val habit = Habit("h", "Read", frequencyType = HabitFrequency.WEEKDAYS, weekdaysCsv = "3,5", reminderTimeMin = 600)
        assertEquals(time(monday.plusDays(2), 10), TaskScheduler.nextHabitAt(habit, time(monday, 9), zone, false, emptyList()))
    }

    @Test fun habitAndTaskIdentitiesAreDistinct() {
        assertNotEquals(TaskScheduler.taskUri("same"), TaskScheduler.habitUri("same"))
        assertNotEquals(0, TaskScheduler.HABIT_REQUEST_CODE)
    }
}
