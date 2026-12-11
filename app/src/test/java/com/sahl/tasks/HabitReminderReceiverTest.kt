package com.sahl.tasks

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Intent
import android.content.Context
import android.os.Handler
import android.os.Looper
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class HabitReminderReceiverTest {
    @Test fun bootRestoresEverySlotAndEditsArchiveAndDeleteCancelUnusedAlarms() {
        val app = RuntimeEnvironment.getApplication()
        val repo = TaskRepo.get(app)
        val manager = shadowOf(app.getSystemService(AlarmManager::class.java))
        val habit = Habit("multi-habit", "Read").withReminderTimes(listOf(360, 540, 720, 900, 1080))
        fun alarmCount() = manager.scheduledAlarms.count {
            shadowOf(it.operation).savedIntent?.action == TaskReminderReceiver.HABIT_REMINDER
        }
        fun drain() {
            val barrier = CountDownLatch(1)
            repo.io({ barrier.countDown() })
            assertTrue(barrier.await(10, TimeUnit.SECONDS))
            shadowOf(Looper.getMainLooper()).idle()
        }

        repo.db.upsert(habit)
        TaskReminderReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        drain()
        assertEquals(5, alarmCount())
        repo.saveHabit(habit.withReminderTimes(listOf(540, 900)))
        drain()
        assertEquals(2, alarmCount())
        repo.archiveHabit(habit.id, true)
        drain()
        assertEquals(0, alarmCount())
        repo.archiveHabit(habit.id, false)
        drain()
        assertEquals(2, alarmCount())
        repo.deleteHabit(habit.id)
        drain()
        assertEquals(0, alarmCount())
    }

    @Test fun reminderAndDoneWriteLogDismissAndRearm() {
        val app = RuntimeEnvironment.getApplication()
        val repo = TaskRepo.get(app)
        val sync = FolderSyncManager.get(app)
        app.getSharedPreferences("sahl_tasks_sync", Context.MODE_PRIVATE).edit().putString("folder_uri", "content://test/tree/folder").commit()
        val id = "receiver-habit-test"
        val today = LocalDate.now().toEpochDay()
        repo.db.upsert(Habit(id, "Water", goalType = HabitGoal.COUNT, targetCount = 4, reminderTimeMin = 600))
        fun send(action: String) {
            TaskReminderReceiver().onReceive(app, Intent(app, TaskReminderReceiver::class.java).setAction(action).setData(TaskScheduler.habitUri(id)))
            val barrier = CountDownLatch(1)
            repo.io({ barrier.countDown() })
            assertTrue(barrier.await(10, TimeUnit.SECONDS))
            shadowOf(Looper.getMainLooper()).idle()
        }
        send(TaskReminderReceiver.HABIT_REMINDER)
        val notifications = shadowOf(app.getSystemService(NotificationManager::class.java))
        assertTrue(notifications.allNotifications.isNotEmpty())
        val posted = app.getSystemService(NotificationManager::class.java)
            .activeNotifications.firstOrNull { it.tag == "habit:$id" }?.notification
        assertNotNull(posted)
        assertTrue(posted!!.flags and android.app.Notification.FLAG_NO_CLEAR != 0)
        assertTrue(posted.flags and android.app.Notification.FLAG_ONGOING_EVENT != 0)
        assertNotNull(posted.deleteIntent)

        // Simulate Clear All wiping notifications, then deleteIntent silently re-posting while incomplete.
        app.getSystemService(NotificationManager::class.java).cancelAll()
        assertTrue(notifications.allNotifications.isEmpty())
        send(TaskReminderReceiver.HABIT_DISMISSED)
        val reposted = app.getSystemService(NotificationManager::class.java)
            .activeNotifications.firstOrNull { it.tag == "habit:$id" }?.notification
        assertNotNull(reposted)
        assertEquals(NotificationHelper.PINNED_CHANNEL, reposted!!.channelId)

        send(TaskReminderReceiver.HABIT_DONE)
        val handlerField = sync.javaClass.getDeclaredField("main").apply { isAccessible = true }
        val runnableField = sync.javaClass.getDeclaredField("exportRunnable").apply { isAccessible = true }
        assertTrue((handlerField.get(sync) as Handler).hasCallbacks(runnableField.get(sync) as Runnable))
        sync.disconnect()
        assertEquals(4, repo.db.habitLogs(id, today, today).single().value)
        assertTrue(notifications.allNotifications.isEmpty())
        assertTrue(shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms.isNotEmpty())
    }

    @Test fun missedHabitReminderTodayIsCaughtUpOnRefreshAndClearedWhenLogged() {
        val app = RuntimeEnvironment.getApplication()
        val manager = app.getSystemService(NotificationManager::class.java)
        val zone = java.time.ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val noon = today.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val id = "missed-habit-test"
        TaskDb(app).use { db ->
            db.upsert(Habit(id, "Quran", reminderTimeMin = 5 * 60))
            TaskScheduler.refresh(app, db, updateWidgets = false, now = noon)
            val notif = manager.activeNotifications.firstOrNull { it.tag == "habit:$id" }?.notification
            assertNotNull(notif)
            assertTrue(notif!!.flags and android.app.Notification.FLAG_NO_CLEAR != 0)

            db.upsert(HabitLog(id, today.toEpochDay(), 1, "", noon + 1))
            TaskScheduler.refresh(app, db, updateWidgets = false, now = noon + 1000)
            assertNull(manager.activeNotifications.firstOrNull { it.tag == "habit:$id" })
        }
    }
}
