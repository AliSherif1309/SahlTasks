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
        send(TaskReminderReceiver.HABIT_DONE)
        val handlerField = sync.javaClass.getDeclaredField("main").apply { isAccessible = true }
        val runnableField = sync.javaClass.getDeclaredField("exportRunnable").apply { isAccessible = true }
        assertTrue((handlerField.get(sync) as Handler).hasCallbacks(runnableField.get(sync) as Runnable))
        sync.disconnect()
        assertEquals(4, repo.db.habitLogs(id, today, today).single().value)
        assertTrue(notifications.allNotifications.isEmpty())
        assertTrue(shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms.isNotEmpty())
    }
}
