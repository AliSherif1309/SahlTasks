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
            .activeNotifications.firstOrNull { it.tag == TaskScheduler.HABIT_DIGEST_TAG && it.id == TaskScheduler.HABIT_DIGEST_ID }?.notification
        assertNotNull(posted)
        assertTrue(posted!!.flags and android.app.Notification.FLAG_NO_CLEAR != 0)
        assertTrue(posted.flags and android.app.Notification.FLAG_ONGOING_EVENT != 0)
        assertNotNull(posted.deleteIntent)

        // Simulate Clear All wiping notifications, then deleteIntent silently re-posting while incomplete.
        app.getSystemService(NotificationManager::class.java).cancelAll()
        assertTrue(notifications.allNotifications.isEmpty())
        send(TaskReminderReceiver.HABIT_DISMISSED)
        val reposted = app.getSystemService(NotificationManager::class.java)
            .activeNotifications.firstOrNull { it.tag == TaskScheduler.HABIT_DIGEST_TAG && it.id == TaskScheduler.HABIT_DIGEST_ID }?.notification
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
            val notif = manager.activeNotifications.firstOrNull { it.tag == TaskScheduler.HABIT_DIGEST_TAG && it.id == TaskScheduler.HABIT_DIGEST_ID }?.notification
            assertNotNull(notif)
            assertTrue(notif!!.flags and android.app.Notification.FLAG_NO_CLEAR != 0)

            db.upsert(HabitLog(id, today.toEpochDay(), 1, "", noon + 1))
            TaskScheduler.refresh(app, db, updateWidgets = false, now = noon + 1000)
            assertNull(manager.activeNotifications.firstOrNull { it.tag == TaskScheduler.HABIT_DIGEST_TAG && it.id == TaskScheduler.HABIT_DIGEST_ID })
        }
    }

    @Test fun missedNonDailyHabitCatchupAlarmCancelsOnPartialAndLogsMissedDateOnDone() {
        val app = RuntimeEnvironment.getApplication()
        val repo = TaskRepo.get(app)
        val alarmManager = shadowOf(app.getSystemService(AlarmManager::class.java))
        val notifManager = app.getSystemService(NotificationManager::class.java)
        val zone = java.time.ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val yesterday = today.minusDays(1)
        val morning = today.atTime(8, 0).atZone(zone).toInstant().toEpochMilli()
        val id = "catchup-non-daily-habit"
        val habit = Habit(
            id = id,
            name = "Strength",
            frequencyType = HabitFrequency.WEEKDAYS,
            weekdaysCsv = yesterday.dayOfWeek.value.toString(),
            goalType = HabitGoal.COUNT,
            targetCount = 3,
            reminderTimeMin = 22 * 60,
            createdAt = yesterday.atTime(7, 0).atZone(zone).toInstant().toEpochMilli(),
        )
        fun catchupAlarmCount() = alarmManager.scheduledAlarms.count {
            shadowOf(it.operation).savedIntent?.action == TaskReminderReceiver.HABIT_CATCHUP_REMINDER &&
                shadowOf(it.operation).savedIntent?.data?.lastPathSegment == id
        }

        repo.db.upsert(habit)
        TaskScheduler.refresh(app, repo.db, updateWidgets = false, now = morning)
        assertEquals(1, catchupAlarmCount())

        // Marking yesterday PARTIAL automatically cancels the catch-up alarm.
        repo.db.upsert(HabitLog(id, yesterday.toEpochDay(), 1, "", morning + 1))
        TaskScheduler.refresh(app, repo.db, updateWidgets = false, now = morning + 2)
        assertEquals(0, catchupAlarmCount())

        // Reset yesterday to MISSED and post catch-up notification.
        repo.db.upsert(HabitLog(id, yesterday.toEpochDay(), 0, "", morning + 3))
        assertTrue(TaskScheduler.postHabitCatchup(app, repo.db, id, now = morning + 4, zone = zone))
        assertNotNull(notifManager.activeNotifications.firstOrNull { it.tag == TaskScheduler.HABIT_CATCHUP_TAG_PREFIX + id })

        // Trigger HABIT_DONE for yesterday's missed date and verify log + dismissal.
        val doneIntent = Intent(app, TaskReminderReceiver::class.java)
            .setAction(TaskReminderReceiver.HABIT_DONE)
            .setData(TaskScheduler.habitUri(id).buildUpon().appendQueryParameter("day", yesterday.toEpochDay().toString()).build())
            .putExtra(TaskReminderReceiver.EXTRA_EPOCH_DAY, yesterday.toEpochDay())
        TaskReminderReceiver().onReceive(app, doneIntent)
        val barrier = CountDownLatch(1)
        repo.io({ barrier.countDown() })
        assertTrue(barrier.await(10, TimeUnit.SECONDS))
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(3, repo.db.habitLogs(id, yesterday.toEpochDay(), yesterday.toEpochDay()).single().value)
        assertNull(notifManager.activeNotifications.firstOrNull { it.tag == TaskScheduler.HABIT_CATCHUP_TAG_PREFIX + id })
    }

    @Test fun multipleDueHabitsShareSingleDigestAndCompleteIndividually() {
        val app = RuntimeEnvironment.getApplication()
        val repo = TaskRepo.get(app)
        val notifManager = app.getSystemService(NotificationManager::class.java)
        val zone = java.time.ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val noon = today.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val day = today.toEpochDay()
        val h1 = Habit("digest-h1", "Quran", reminderTimeMin = 6 * 60, sortOrder = 1)
        val h2 = Habit("digest-h2", "Water", goalType = HabitGoal.COUNT, targetCount = 4, reminderTimeMin = 7 * 60, sortOrder = 2)
        val h3 = Habit("digest-h3", "Walk", reminderTimeMin = 8 * 60, sortOrder = 3)
        listOf(h1, h2, h3).forEach { repo.db.upsert(it) }

        fun drain() {
            val barrier = CountDownLatch(1)
            repo.io({ barrier.countDown() })
            assertTrue(barrier.await(10, TimeUnit.SECONDS))
            shadowOf(Looper.getMainLooper()).idle()
        }

        TaskScheduler.refresh(app, repo.db, updateWidgets = false, now = noon)
        val digestNotifications = notifManager.activeNotifications.filter { it.tag == TaskScheduler.HABIT_DIGEST_TAG }
        assertEquals(1, digestNotifications.size)
        assertTrue(notifManager.activeNotifications.none { it.tag?.startsWith("habit:") == true })
        val firstDigest = digestNotifications.single().notification
        assertEquals(3, firstDigest.actions.size)
        val actionUris = firstDigest.actions.mapNotNull { shadowOf(it.actionIntent).savedIntent?.data?.toString() }.toSet()
        assertEquals(3, actionUris.size)

        // Complete h1 via its PendingIntent action intent -> digest refreshes in place with 2 remaining.
        val completeH1 = shadowOf(firstDigest.actions[0].actionIntent).savedIntent
        TaskReminderReceiver().onReceive(app, completeH1)
        drain()
        assertEquals(1, repo.db.habitLogs(h1.id, day, day).single().value)
        val afterOne = notifManager.activeNotifications.filter { it.tag == TaskScheduler.HABIT_DIGEST_TAG }
        assertEquals(1, afterOne.size)
        assertEquals(2, afterOne.single().notification.actions.size)

        // Complete h2 and h3 -> digest notification is canceled when none remain.
        TaskReminderReceiver().onReceive(app, shadowOf(afterOne.single().notification.actions[0].actionIntent).savedIntent)
        drain()
        assertEquals(4, repo.db.habitLogs(h2.id, day, day).single().value)
        val afterTwo = notifManager.activeNotifications.filter { it.tag == TaskScheduler.HABIT_DIGEST_TAG }
        assertEquals(1, afterTwo.size)
        assertEquals(1, afterTwo.single().notification.actions.size)

        TaskReminderReceiver().onReceive(app, shadowOf(afterTwo.single().notification.actions[0].actionIntent).savedIntent)
        drain()
        assertEquals(1, repo.db.habitLogs(h3.id, day, day).single().value)
        assertTrue(notifManager.activeNotifications.none { it.tag == TaskScheduler.HABIT_DIGEST_TAG })
    }

    @Test fun specificDaysHabitWithoutReminderAppearsInUiAndDigestOnSunday() {
        val app = RuntimeEnvironment.getApplication()
        val repo = TaskRepo.get(app)
        val notifManager = app.getSystemService(NotificationManager::class.java)
        val zone = java.time.ZoneId.systemDefault()
        // Sunday, December 20, 2026 (ISO DayOfWeek.SUNDAY = 7)
        val sunday = LocalDate.of(2026, 12, 20)
        assertEquals(java.time.DayOfWeek.SUNDAY, sunday.dayOfWeek)
        val noon = sunday.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val day = sunday.toEpochDay()

        val shampoo = Habit(
            id = "himalaya-shampoo",
            name = "Himalaya Shampoo",
            frequencyType = HabitFrequency.WEEKDAYS,
            weekdaysCsv = "7", // Sunday in ISO day-of-week
            goalType = HabitGoal.CHECK,
            reminderTimeMin = null,
            sortOrder = 1,
        )
        val quran = Habit(
            id = "quran-daily",
            name = "Quran",
            frequencyType = HabitFrequency.DAILY,
            goalType = HabitGoal.COUNT,
            targetCount = 10,
            reminderTimeMin = 6 * 60,
            sortOrder = 2,
        )
        val reading = Habit(
            id = "reading-ar",
            name = "قراءة",
            frequencyType = HabitFrequency.DAILY,
            goalType = HabitGoal.CHECK,
            reminderTimeMin = 7 * 60,
            sortOrder = 3,
        )
        val mondayOnly = Habit(
            id = "monday-only",
            name = "Monday Stretch",
            frequencyType = HabitFrequency.WEEKDAYS,
            weekdaysCsv = "1",
            sortOrder = 4,
        )
        val archivedSunday = Habit(
            id = "archived-sun",
            name = "Archived Sunday",
            frequencyType = HabitFrequency.WEEKDAYS,
            weekdaysCsv = "7",
            isArchived = true,
            sortOrder = 5,
        )
        val completedSunday = Habit(
            id = "completed-sun",
            name = "Completed Sunday",
            frequencyType = HabitFrequency.WEEKDAYS,
            weekdaysCsv = "7",
            sortOrder = 6,
        )
        val allHabits = listOf(shampoo, quran, reading, mondayOnly, archivedSunday, completedSunday)
        val logs = listOf(HabitLog(completedSunday.id, day, 1, "", noon))
        allHabits.forEach { repo.db.upsert(it) }
        logs.forEach { repo.db.upsert(it) }

        val uiScheduledIds = HabitEngine.partitionForDay(
            allHabits.filter { !it.isArchived }, logs, sunday, sunday, zone,
        ).scheduled.filter { !HabitEngine.isCompletedForDate(it.habit, logs.associateBy { l -> l.habitId }, sunday) }.map { it.habit.id }
        val digestIds = TaskScheduler.dueHabitsForDigest(allHabits, logs, noon, zone, emptyList(), emptySet()).map { it.id }

        val expectedIds = listOf(shampoo.id, quran.id, reading.id)
        assertEquals(expectedIds, uiScheduledIds)
        assertEquals(expectedIds, digestIds)

        TaskScheduler.refresh(app, repo.db, updateWidgets = false, now = noon)
        val digest = notifManager.activeNotifications.single { it.tag == TaskScheduler.HABIT_DIGEST_TAG }.notification
        assertEquals(3, digest.actions.size)
        assertTrue(digest.actions[0].title.toString().contains("Himalaya Shampoo"))
        assertTrue(digest.actions[1].title.toString().contains("Quran"))
        assertTrue(digest.actions[2].title.toString().contains("قراءة"))

        // Ticking Himalaya Shampoo via its notification Done action removes it immediately and refreshes count to 2.
        val doneShampoo = shadowOf(digest.actions[0].actionIntent).savedIntent
        assertEquals(day, doneShampoo.getLongExtra(TaskReminderReceiver.EXTRA_EPOCH_DAY, -1L))
        val afterManualComplete = TaskScheduler.dueHabitsForDigest(
            allHabits,
            logs + HabitLog(shampoo.id, day, 1, "", noon + 1),
            noon + 1,
            zone,
            emptyList(),
            emptySet(),
        ).map { it.id }
        assertEquals(listOf(quran.id, reading.id), afterManualComplete)
    }

    @Test fun specificDaysMappingMatchesAllSevenDaysBetweenUiAndDigest() {
        val zone = java.time.ZoneId.systemDefault()
        // Dec 14, 2026 (Mon=1) through Dec 20, 2026 (Sun=7)
        for (isoDay in 1..7) {
            val date = LocalDate.of(2026, 12, 13 + isoDay)
            assertEquals(isoDay, date.dayOfWeek.value)
            val habit = Habit(
                id = "day-$isoDay",
                name = "Day $isoDay",
                frequencyType = HabitFrequency.WEEKDAYS,
                weekdaysCsv = isoDay.toString(),
            )
            val now = date.atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
            assertTrue(HabitEngine.scheduled(habit, date))
            assertEquals(listOf(habit.id), HabitEngine.partitionForDay(listOf(habit), emptyList(), date, date, zone).scheduled.map { it.habit.id })
            assertEquals(listOf(habit.id), TaskScheduler.dueHabitsForDigest(listOf(habit), emptyList(), now, zone, emptyList(), emptySet()).map { it.id })

            val nextDate = date.plusDays(1)
            val nextNow = nextDate.atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
            assertFalse(HabitEngine.scheduled(habit, nextDate))
            assertTrue(HabitEngine.partitionForDay(listOf(habit), emptyList(), nextDate, nextDate, zone).scheduled.isEmpty())
            assertTrue(TaskScheduler.dueHabitsForDigest(listOf(habit), emptyList(), nextNow, zone, emptyList(), emptySet()).isEmpty())
        }
    }
}
