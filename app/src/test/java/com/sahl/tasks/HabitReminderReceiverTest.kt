package com.sahl.tasks

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Intent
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
@Config(sdk = [28])
class HabitReminderReceiverTest {
    @Test fun reminderAndDoneWriteLogDismissAndRearm() {
        val app = RuntimeEnvironment.getApplication()
        val repo = TaskRepo.get(app)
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
        assertEquals(4, repo.db.habitLogs(id, today, today).single().value)
        assertTrue(notifications.allNotifications.isEmpty())
        assertTrue(shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms.isNotEmpty())
    }
}
