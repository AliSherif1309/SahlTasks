package com.sahl.tasks

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.res.Configuration
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class ProNotificationsTest {
    @Test fun calculatesDeduplicatesAndCapsReminderTimes() {
        val due = 200_000_000L
        val task = Task("task", title = "Reminders", reminderOffsetMin = 0, extraReminders = listOf(
            TaskReminder.BeforeDue(0), TaskReminder.Exact(due), TaskReminder.BeforeDue(15),
            TaskReminder.BeforeDue(60), TaskReminder.BeforeDue(1440), TaskReminder.Exact(due + 1),
        ))
        assertEquals(5, task.reminderChoices().size)
        assertEquals(listOf(due - 86_400_000, due - 3_600_000, due - 900_000, due), TaskScheduler.reminderTimes(task, due))
        assertEquals(listOf(due), TaskScheduler.reminderTimes(task, null))
        val codes = (0..4).map { TaskScheduler.reminderRequestCode(task.id, it) }
        assertEquals(5, codes.toSet().size)
        assertEquals(codes, (0..4).map { TaskScheduler.reminderRequestCode(task.copy(title = "Renamed").id, it) })
        assertNotEquals(codes.first(), TaskScheduler.reminderRequestCode("other-task", 0))
    }

    @Test fun repeatsAreBoundedByCountAndElapsedTime() {
        val start = 1_000L
        for (minutes in listOf(5, 10)) {
            val first = requireNotNull(TaskScheduler.FollowUp.start(start, start, minutes))
            assertEquals(start + minutes * 60_000L, first.at)
            val followUps = generateSequence(first) { it.next(it.at) }.toList()
            assertEquals(12, followUps.size)
            assertTrue(followUps.last().at <= start + 120 * 60_000L)
            assertNull(first.next(first.until))
        }
        assertNull(TaskScheduler.FollowUp.start(start, start, 0))
    }

    @Test fun completingAndSnoozingCancelActualFollowUpAlarms() {
        val app = RuntimeEnvironment.getApplication()
        val now = System.currentTimeMillis()
        val at = now + 60_000
        TaskDb(app).use { db ->
            val completed = Task("complete", title = "Complete", isPinnedNotification = true,
                constantAlertIntervalMin = 5, extraReminders = listOf(TaskReminder.Exact(at)),
                dueDateEpochDay = LocalDate.now().toEpochDay(), recurrenceRule = "DAILY:1")
            val snoozed = completed.copy(id = "snooze", isPinnedNotification = false)
            db.upsert(completed)
            db.upsert(snoozed)
            fun pending(task: Task, slot: Int): PendingIntent? {
                val uri = TaskScheduler.taskUri(task.id).buildUpon().appendQueryParameter("slot", slot.toString()).build()
                val intent = Intent(app, TaskReminderReceiver::class.java).setData(uri).setAction(TaskReminderReceiver.REMINDER)
                return PendingIntent.getBroadcast(app, TaskScheduler.reminderRequestCode(task.id, slot), intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE)
            }
            TaskScheduler.refresh(app, db, now = now)
            assertNotNull(pending(completed, 0))
            TaskScheduler.refresh(app, db, alarmFired = true, now = at)
            assertNotNull(pending(completed, MAX_TASK_REMINDERS))
            assertNotNull(pending(snoozed, MAX_TASK_REMINDERS))
            val manager = app.getSystemService(NotificationManager::class.java)
            assertTrue(manager.activeNotifications.any { it.tag == "pinned:" + completed.id && it.isOngoing })
            db.setCompleted(completed.id, true, at, at)
            TaskScheduler.snooze(app, db, snoozed.id, 15)
            assertNull(pending(snoozed, MAX_TASK_REMINDERS))
            TaskScheduler.refresh(app, db, now = at + 1)
            assertNull(pending(completed, MAX_TASK_REMINDERS))
            assertNotNull(pending(snoozed, MAX_TASK_REMINDERS + 1))
            assertFalse(manager.activeNotifications.any { it.tag == "pinned:" + completed.id })
            val successor = requireNotNull(db.task(RecurrenceEngine.successorId(completed.id)))
            assertFalse(successor.isPinnedNotification)
            assertTrue(successor.reminderChoices().isEmpty())
        }
    }

    @Test fun briefingCountsAndFormatsInEnglishAndArabic() {
        val day = LocalDate.of(2026, 12, 9)
        val today = day.toEpochDay()
        val tasks = (1..4).map { Task("task$it", title = "Task $it", dueDateEpochDay = today, sortOrder = it.toLong()) }
        val overdue = Task("overdue", title = "Past due", dueDateEpochDay = today - 1)
        val older = Task("older", title = "Older task", dueDateEpochDay = today - 3)
        val habits = listOf(
            Habit("remaining", "Remaining", frequencyType = HabitFrequency.WEEKDAYS, weekdaysCsv = "3"),
            Habit("finished", "Finished"),
            Habit("off-day", "Off day", frequencyType = HabitFrequency.WEEKDAYS, weekdaysCsv = "1"),
            Habit("weekly", "Weekly target met", frequencyType = HabitFrequency.WEEKLY_TARGET, weeklyTarget = 1),
            Habit("archived", "Archived", isArchived = true),
        )
        val logs = listOf(HabitLog("finished", today, 1), HabitLog("weekly", today - 1, 1))
        val summary = MorningBriefingScheduler.summarize(day, tasks + overdue + older + overdue.copy(isCompleted = true), habits, logs)
        assertEquals(MorningBriefingScheduler.Summary(4, 2, 1, tasks.map { it.title },
            listOf(overdue.title, older.title)), summary)
        assertFalse(summary.empty)
        assertTrue(MorningBriefingScheduler.summarize(day, emptyList(), emptyList(), emptyList()).empty)

        val app = RuntimeEnvironment.getApplication()
        fun localized(lang: String) = app.createConfigurationContext(
            Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(lang)) })
        val en = localized("en")
        val enTail = listOf("Tasks due today: 4") + tasks.map { it.title } + "Habits remaining today: 1"
        assertEquals(listOf("Overdue: Past due", "Overdue: Older task") + enTail,
            NotificationHelper.briefingLines(en, summary, true))
        assertEquals(listOf("Overdue: 2") + enTail, NotificationHelper.briefingLines(en, summary, false))
        val ar = localized("ar")
        val arTail = listOf("المهام المستحقة اليوم: ${Fmt.number(ar, 4)}") + tasks.map { it.title } +
            "العادات المتبقية اليوم: ${Fmt.number(ar, 1)}"
        assertEquals(listOf("متأخرة: Past due", "متأخرة: Older task") + arTail,
            NotificationHelper.briefingLines(ar, summary, true))
        assertEquals(listOf("المهام المتأخرة: ${Fmt.number(ar, 2)}") + arTail,
            NotificationHelper.briefingLines(ar, summary, false))
        for (context in listOf(en, ar)) {
            val shown = NotificationHelper.briefingCard(context, summary, true)
            val hidden = NotificationHelper.briefingCard(context, summary, false)
            assertEquals(2, shown.overflow)
            assertEquals(1, hidden.overflow)
            assertEquals(listOf(R.drawable.dot_sahl_coral, R.drawable.dot_sahl_coral,
                R.drawable.dot_sahl_emerald, R.drawable.dot_sahl_emerald, R.drawable.dot_sahl_gold), shown.rows.map { it.dot })
            assertEquals(context.getString(R.string.briefing_overdue_task, overdue.title), shown.rows.first().text)
            assertEquals(context.getString(R.string.briefing_overdue_count, Fmt.number(context, 2)), hidden.rows.first().text)
            assertFalse(hidden.rows.any { it.text.contains(older.title) || it.text.contains(overdue.title) })
            assertEquals(context.getString(R.string.briefing_habits_count, Fmt.number(context, 1)), shown.rows.last().text)
        }
        assertTrue(MorningBriefingScheduler.showOverdueTitlesInBriefing(app))
        MorningBriefingScheduler.setShowOverdueTitlesInBriefing(app, false)
        assertFalse(MorningBriefingScheduler.showOverdueTitlesInBriefing(en))
    }

    @Test fun backupAndDatabasePreserveSettingsAndOldBackupDefaults() {
        val app = RuntimeEnvironment.getApplication()
        val task = Task("backup", title = "Settings", reminderOffsetMin = 15, isPinnedNotification = true,
            constantAlertIntervalMin = 10, extraReminders = listOf(TaskReminder.BeforeDue(1440), TaskReminder.Exact(2_000_000_000L)))
        TaskDb(app).use { db ->
            db.upsert(task)
            assertEquals(task, db.task(task.id))
            val backup = TasksBackup.export(db.snapshot("device", 42))
            assertEquals(task, TasksBackup.parse(backup).tasks.single())
            val legacy = JSONObject(backup).apply {
                put("schemaVersion", 1)
                getJSONArray("tasks").getJSONObject(0).apply {
                    remove("extraReminders")
                    remove("isPinnedNotification")
                    remove("constantAlertIntervalMin")
                    put("reminderOffsetMin", 30)
                }
            }
            assertEquals(task.copy(reminderOffsetMin = 30, extraReminders = emptyList(), isPinnedNotification = false,
                constantAlertIntervalMin = 0), TasksBackup.parse(legacy.toString()).tasks.single())
        }
    }

    @Test fun todayAndRecurringTasksAreNotBuriedUnderOverdueInDigestOrBriefing() {
        val friday = LocalDate.of(2026, 12, 18)
        val today = friday.toEpochDay()
        val overdue = (1..4).map {
            Task("overdue-$it", title = "Overdue $it", dueDateEpochDay = today - (10 - it), priority = 2)
        }
        val ordinaryToday = Task("today-plain", title = "Plain today", dueDateEpochDay = today, priority = 1)
        val fridayCharity = Task(
            "friday-charity",
            title = "صدقة الجمعة",
            dueDateEpochDay = today,
            priority = 1,
            recurrenceRule = "WEEKLY:1:5",
        )
        val futureTask = Task("tomorrow", title = "Tomorrow task", dueDateEpochDay = today + 1)
        val all = overdue + ordinaryToday + fridayCharity + futureTask

        val prioritized = NotificationHelper.prioritizeTodayDigestTasks(all, today)
        assertEquals(6, prioritized.size)
        assertFalse(prioritized.any { it.id == futureTask.id })
        assertEquals(fridayCharity.id, prioritized.first().id)
        assertEquals(ordinaryToday.id, prioritized[1].id)
        assertTrue(prioritized.take(3).any { it.title == "صدقة الجمعة" })

        val summary = MorningBriefingScheduler.summarize(friday, all, emptyList(), emptyList())
        assertEquals(listOf("صدقة الجمعة", "Plain today"), summary.titles)
        val app = RuntimeEnvironment.getApplication()
        val card = NotificationHelper.briefingCard(app, summary, showOverdueTitles = true)
        assertTrue(card.rows.any { it.text == "صدقة الجمعة" })
        assertEquals(2, card.overflow)
    }
}
