package com.sahl.tasks

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.os.Looper
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class MidnightRolloverRefreshTest {

    @Test
    fun overdueDaysBadgeRecalculatesAcrossMidnight() {
        val app = RuntimeEnvironment.getApplication()
        val day1 = LocalDate.of(2026, 12, 20).toEpochDay()
        val task = Task(id = "t1", title = "Pay bill", dueDateEpochDay = day1 - 1)

        val (badgeDay1, _) = NotificationHelper.statusBarDueBadge(app, task, day1)
        assertEquals(app.getString(R.string.yesterday), badgeDay1)

        val (badgeDay2, _) = NotificationHelper.statusBarDueBadge(app, task, day1 + 1)
        assertEquals(app.getString(R.string.status_bar_days_late, Fmt.number(app, 2)), badgeDay2)

        val (badgeDay5, _) = NotificationHelper.statusBarDueBadge(app, task, day1 + 4)
        assertEquals(app.getString(R.string.status_bar_days_late, Fmt.number(app, 5)), badgeDay5)
    }

    @Test
    fun statusBarNotificationRefreshesSilentlyOnDayRolloverEvenWithSameCounts() {
        val app = RuntimeEnvironment.getApplication()
        val nm = app.getSystemService(NotificationManager::class.java)
        val day1 = LocalDate.of(2026, 12, 20).toEpochDay()
        val overdueTask = Task(id = "late-1", title = "Renew license", dueDateEpochDay = day1 - 1)
        val newlyDueTask = Task(id = "due-d2", title = "Morning call", dueDateEpochDay = day1 + 1)
        NotificationHelper.setStatusBarEnabled(app, true)

        // Day 1: 1 overdue (yesterday), 0 due today.
        NotificationHelper.refreshStatusBar(app, listOf(overdueTask, newlyDueTask), today = day1, force = false)
        val n1 = nm.activeNotifications.firstOrNull { it.id == NotificationHelper.STATUS_BAR_ID }?.notification
        assertNotNull(n1)
        assertTrue(n1!!.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
        assertEquals(NotificationHelper.PINNED_CHANNEL, n1.channelId)
        val sig1 = n1.extras.getString("sahl_pin_presentation").orEmpty()
        assertTrue(sig1.contains(":$day1:"))

        // Day 2: same overdueTask is now 2d late, AND newlyDueTask is now due today.
        NotificationHelper.refreshStatusBar(app, listOf(overdueTask, newlyDueTask), today = day1 + 1, force = false)
        val n2 = nm.activeNotifications.firstOrNull { it.id == NotificationHelper.STATUS_BAR_ID }?.notification
        assertNotNull(n2)
        assertTrue(n2!!.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
        assertEquals(NotificationHelper.PINNED_CHANNEL, n2.channelId)
        val sig2 = n2.extras.getString("sahl_pin_presentation").orEmpty()
        assertTrue(sig2.contains(":${day1 + 1}:"))
        assertEquals(
            app.getString(
                R.string.status_bar_summary_overdue,
                Fmt.number(app, 1),
                Fmt.number(app, 1),
            ),
            n2.extras.getCharSequence(Notification.EXTRA_TITLE).toString(),
        )
    }

    @Test
    fun statusBarUpdatesPresentationWhenOnlyEpochDayChangesWithUnchangedCounts() {
        val app = RuntimeEnvironment.getApplication()
        val nm = app.getSystemService(NotificationManager::class.java)
        val day1 = LocalDate.of(2026, 12, 20).toEpochDay()
        val overdueOnly = listOf(Task(id = "only-late", title = "Submit form", dueDateEpochDay = day1 - 1))
        NotificationHelper.setStatusBarEnabled(app, true)

        NotificationHelper.refreshStatusBar(app, overdueOnly, today = day1, force = false)
        val firstSig = nm.activeNotifications.single { it.id == NotificationHelper.STATUS_BAR_ID }
            .notification.extras.getString("sahl_pin_presentation")

        NotificationHelper.refreshStatusBar(app, overdueOnly, today = day1 + 1, force = false)
        val secondSig = nm.activeNotifications.single { it.id == NotificationHelper.STATUS_BAR_ID }
            .notification.extras.getString("sahl_pin_presentation")

        assertTrue(firstSig != secondSig)
        assertTrue(secondSig!!.contains(":${day1 + 1}:"))
    }

    @Test
    fun boundarySchedulingCoversPinnedAndDatedTasksAndComputesMidnight() {
        assertFalse(
            TaskScheduler.shouldScheduleBoundary(
                hasWidgets = false,
                hasHabitWidgets = false,
                statusBarEnabled = false,
                queryPrayers = false,
                hasActiveHabits = false,
                hasPinnedTasks = false,
                hasDatedOpenTasks = false,
            ),
        )
        assertTrue(
            TaskScheduler.shouldScheduleBoundary(
                hasWidgets = false,
                hasHabitWidgets = false,
                statusBarEnabled = false,
                queryPrayers = false,
                hasActiveHabits = false,
                hasPinnedTasks = true,
                hasDatedOpenTasks = false,
            ),
        )
        assertTrue(
            TaskScheduler.shouldScheduleBoundary(
                hasWidgets = false,
                hasHabitWidgets = false,
                statusBarEnabled = false,
                queryPrayers = false,
                hasActiveHabits = false,
                hasPinnedTasks = false,
                hasDatedOpenTasks = true,
            ),
        )
        val zone = ZoneId.of("UTC")
        val day = LocalDate.of(2026, 12, 22).toEpochDay()
        val expected = LocalDate.of(2026, 12, 23).atStartOfDay(zone).toInstant().toEpochMilli()
        assertEquals(expected, TaskScheduler.nextBoundaryEpochMs(day + 1, zone))
    }

    @Test
    fun rolloverBroadcastsRefreshTasksAndHabitsSilentlyAndRescheduleMidnight() {
        val app = RuntimeEnvironment.getApplication()
        val repo = TaskRepo.get(app)
        val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))
        val nm = app.getSystemService(NotificationManager::class.java)
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)

        NotificationHelper.setStatusBarEnabled(app, true)
        repo.db.upsert(Task(id = "roll-task", title = "Overdue task", dueDateEpochDay = today.toEpochDay() - 2))
        repo.db.upsert(Habit(id = "roll-habit", name = "Read", reminderTimeMin = 0))

        val actions = listOf(
            TaskReminderReceiver.BOUNDARY,
            Intent.ACTION_DATE_CHANGED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_BOOT_COMPLETED,
        )
        for (action in actions) {
            TaskReminderReceiver().onReceive(app, Intent(action))
            val barrier = CountDownLatch(1)
            repo.io({ barrier.countDown() })
            assertTrue("Timeout for $action", barrier.await(10, TimeUnit.SECONDS))
            shadowOf(Looper.getMainLooper()).idle()

            val sb = nm.activeNotifications.firstOrNull { it.id == NotificationHelper.STATUS_BAR_ID }?.notification
            assertNotNull("Status bar notification missing after $action", sb)
            assertEquals(NotificationHelper.PINNED_CHANNEL, sb!!.channelId)
            assertTrue(sb.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)

            val habitDigest = nm.activeNotifications.firstOrNull {
                it.tag == TaskScheduler.HABIT_DIGEST_TAG && it.id == TaskScheduler.HABIT_DIGEST_ID
            }?.notification
            assertNotNull("Habit digest missing after $action", habitDigest)
            assertEquals("Habit digest should be silent on $action", NotificationHelper.PINNED_CHANNEL, habitDigest!!.channelId)
            assertTrue(habitDigest.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)

            val boundaryAlarm = alarms.scheduledAlarms.firstOrNull {
                shadowOf(it.operation).savedIntent?.action == TaskReminderReceiver.BOUNDARY
            }
            assertNotNull("Midnight boundary alarm missing after $action", boundaryAlarm)
            val expectedMidnight = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            assertEquals(expectedMidnight, boundaryAlarm!!.triggerAtTime)
        }
    }
}
