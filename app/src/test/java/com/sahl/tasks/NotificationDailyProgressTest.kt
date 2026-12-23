package com.sahl.tasks

import android.app.NotificationManager
import android.content.Intent
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class NotificationDailyProgressTest {

    @Test
    fun habitDigestProgressCoversZeroPartialAndFullCompletion() {
        val zone = ZoneId.of("UTC")
        // Sunday, December 20, 2026 (ISO Sunday = 7)
        val today = LocalDate.of(2026, 12, 20)
        val day = today.toEpochDay()
        val noon = today.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

        val h1 = Habit("h1", "Quran", frequencyType = HabitFrequency.DAILY)
        val h2 = Habit("h2", "Walk", frequencyType = HabitFrequency.DAILY)
        val h3 = Habit("h3", "Water", frequencyType = HabitFrequency.DAILY, goalType = HabitGoal.COUNT, targetCount = 4)
        val h4 = Habit("h4", "Sunday Read", frequencyType = HabitFrequency.WEEKDAYS, weekdaysCsv = "7")
        val h5 = Habit("h5", "Stretch", frequencyType = HabitFrequency.DAILY)
        val mondayOnly = Habit("h-mon", "Monday Gym", frequencyType = HabitFrequency.WEEKDAYS, weekdaysCsv = "1")
        val archived = Habit("h-arch", "Archived", frequencyType = HabitFrequency.DAILY, isArchived = true)
        val deleted = Habit("h-del", "Deleted", frequencyType = HabitFrequency.DAILY, deletedAt = noon)
        val allHabits = listOf(h1, h2, h3, h4, h5, mondayOnly, archived, deleted)

        // 0 / 5 completed (partial count log and unscheduled/deleted logs must not count as done)
        val zeroLogs = listOf(
            HabitLog(h3.id, day, value = 2, note = "", updatedAt = noon),
            HabitLog(mondayOnly.id, day, value = 1, note = "", updatedAt = noon),
            HabitLog(h5.id, day, value = 1, note = "", updatedAt = noon, deletedAt = noon),
        )
        val zero = HabitEngine.digestProgressForDate(allHabits, zeroLogs, today)
        assertEquals(0, zero.completedToday)
        assertEquals(5, zero.totalDueToday)
        assertEquals(5, zero.remaining.size)

        // 2 / 5 completed (h1 done, h3 meets targetCount=4, h4/h2/h5 remain)
        val partialLogs = listOf(
            HabitLog(h1.id, day, value = 1, note = "", updatedAt = noon),
            HabitLog(h3.id, day, value = 4, note = "", updatedAt = noon),
            HabitLog(h2.id, day - 1, value = 1, note = "", updatedAt = noon), // yesterday ignored
        )
        val partial = HabitEngine.digestProgressForDate(allHabits, partialLogs, today)
        assertEquals(2, partial.completedToday)
        assertEquals(5, partial.totalDueToday)
        assertEquals(listOf(h2.id, h4.id, h5.id), partial.remaining.map { it.id })

        // 5 / 5 completed
        val fullLogs = listOf(h1, h2, h4, h5).map { HabitLog(it.id, day, value = 1, note = "", updatedAt = noon) } +
            HabitLog(h3.id, day, value = 4, note = "", updatedAt = noon)
        val full = HabitEngine.digestProgressForDate(allHabits, fullLogs, today)
        assertEquals(5, full.completedToday)
        assertEquals(5, full.totalDueToday)
        assertTrue(full.remaining.isEmpty())
    }

    @Test
    fun habitDigestNotificationDisplaysEmeraldProgressBadgeAndUpdatesToAllDone() {
        val app = RuntimeEnvironment.getApplication()
        val nm = app.getSystemService(NotificationManager::class.java)
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val day = today.toEpochDay()
        val noon = today.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

        val habits = (1..5).map { i ->
            Habit("prog-h$i", "Habit $i", frequencyType = HabitFrequency.DAILY, reminderTimeMin = 6 * 60 + i, sortOrder = i.toLong())
        }

        TaskDb(app).use { db ->
            habits.forEach { db.upsert(it) }
            // Complete 2 of 5
            db.upsert(HabitLog("prog-h1", day, 1, "", noon))
            db.upsert(HabitLog("prog-h2", day, 1, "", noon))

            TaskScheduler.refresh(app, db, updateWidgets = false, now = noon)
            val notif = nm.activeNotifications.firstOrNull {
                it.tag == TaskScheduler.HABIT_DIGEST_TAG && it.id == TaskScheduler.HABIT_DIGEST_ID
            }?.notification
            assertNotNull(notif)

            val expectedBadge = app.getString(
                R.string.habit_digest_done_progress,
                Fmt.number(app, 2),
                Fmt.number(app, 5),
            )
            val expectedTitle = app.getString(R.string.habit_digest_title, Fmt.number(app, 3))

            val collapsed = notif!!.contentView.apply(app, FrameLayout(app))
            val collapsedBadge = collapsed.findViewById<TextView>(R.id.sahl_notif_status)
            assertEquals(View.VISIBLE, collapsedBadge.visibility)
            assertEquals(expectedBadge, collapsedBadge.text.toString())
            assertEquals(expectedTitle, collapsed.findViewById<TextView>(R.id.sahl_notif_title).text.toString())

            val expanded = notif.bigContentView.apply(app, FrameLayout(app))
            val expandedBadge = expanded.findViewById<TextView>(R.id.sahl_hd_pill)
            assertEquals(View.VISIBLE, expandedBadge.visibility)
            assertEquals(expectedBadge, expandedBadge.text.toString())
            assertEquals(expectedTitle, expanded.findViewById<TextView>(R.id.sahl_hd_title).text.toString())
            val progressBar = expanded.findViewById<ProgressBar>(R.id.sahl_hd_progress)
            assertEquals(View.VISIBLE, progressBar.visibility)
            assertEquals(40, progressBar.progress)
            assertEquals("Habit 3", expanded.findViewById<TextView>(R.id.sahl_hd_name_1).text.toString())
            assertEquals("Habit 4", expanded.findViewById<TextView>(R.id.sahl_hd_name_2).text.toString())
            assertEquals("Habit 5", expanded.findViewById<TextView>(R.id.sahl_hd_name_3).text.toString())
            assertEquals(View.GONE, expanded.findViewById<View>(R.id.sahl_hd_row_4).visibility)

            // Complete remaining 3 -> notification is canceled (existing all-done behavior)
            for (i in 3..5) db.upsert(HabitLog("prog-h$i", day, 1, "", noon + i))
            TaskScheduler.refresh(app, db, updateWidgets = false, now = noon + 10)
            assertNull(nm.activeNotifications.firstOrNull {
                it.tag == TaskScheduler.HABIT_DIGEST_TAG && it.id == TaskScheduler.HABIT_DIGEST_ID
            })
        }
    }

    @Test
    fun habitDigestProgressBadgeSupportsArabicLocale() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = SahlUi.prefs(app)
        val oldLang = prefs.getString("lang", null)
        prefs.edit().putString("lang", "ar").commit()
        try {
            val localized = SahlUi.localize(app)
            val nm = app.getSystemService(NotificationManager::class.java)
            val day = LocalDate.now().toEpochDay()
            val habits = (1..5).map { i -> Habit("ar-h$i", "عادة $i", sortOrder = i.toLong()) }
            val due = habits.drop(2)

            assertTrue(
                TaskScheduler.postHabitDigest(
                    app, due, emptyMap(), day, silent = true,
                    completedHabitsToday = 2, totalHabitsDueToday = 5,
                ),
            )
            val notif = nm.activeNotifications.firstOrNull {
                it.tag == TaskScheduler.HABIT_DIGEST_TAG && it.id == TaskScheduler.HABIT_DIGEST_ID
            }?.notification
            assertNotNull(notif)

            val expectedArBadge = localized.getString(
                R.string.habit_digest_done_progress,
                Fmt.number(localized, 2),
                Fmt.number(localized, 5),
            )
            val collapsed = notif!!.contentView.apply(localized, FrameLayout(localized))
            assertEquals(expectedArBadge, collapsed.findViewById<TextView>(R.id.sahl_notif_status).text.toString())

            val expanded = notif.bigContentView.apply(localized, FrameLayout(localized))
            assertEquals(expectedArBadge, expanded.findViewById<TextView>(R.id.sahl_hd_pill).text.toString())
            assertTrue(expectedArBadge.contains("مكتمل"))
        } finally {
            prefs.edit().apply {
                if (oldLang == null) remove("lang") else putString("lang", oldLang)
            }.commit()
        }
    }

    @Test
    fun statusBarDoneTodayCountExcludesInboxAndFutureAndIncludesTodayAndOverdue() {
        val zone = ZoneId.of("UTC")
        val today = LocalDate.of(2026, 12, 23).toEpochDay()
        val noonToday = LocalDate.ofEpochDay(today).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val yesterdayMs = LocalDate.ofEpochDay(today - 1).atTime(23, 59).atZone(zone).toInstant().toEpochMilli()

        val tasks = listOf(
            Task(id = "today-done", title = "Today", dueDateEpochDay = today, isCompleted = true, completedAt = noonToday),
            Task(id = "overdue-done", title = "Overdue", dueDateEpochDay = today - 2, isCompleted = true, completedAt = noonToday),
            Task(id = "inbox-done", title = "Inbox", dueDateEpochDay = null, isCompleted = true, completedAt = noonToday),
            Task(id = "future-done", title = "Future", dueDateEpochDay = today + 1, isCompleted = true, completedAt = noonToday),
            Task(id = "yesterday-done", title = "Old", dueDateEpochDay = today, isCompleted = true, completedAt = yesterdayMs),
            Task(id = "trashed-done", title = "Trash", dueDateEpochDay = today, isCompleted = true, completedAt = noonToday, trashedAt = noonToday),
            Task(id = "deleted-done", title = "Deleted", dueDateEpochDay = today, isCompleted = true, completedAt = noonToday, deletedAt = noonToday),
            Task(id = "open-today", title = "Open", dueDateEpochDay = today, isCompleted = false),
        )

        assertEquals(2, NotificationHelper.statusBarDoneTodayCount(tasks, today, zone))
    }

    @Test
    fun statusBarNotificationHidesDonePillWhenOnlyInboxCompletedAndShowsWhenTodayOrOverdueCompleted() {
        val app = RuntimeEnvironment.getApplication()
        val repo = TaskRepo.get(app)
        val nm = app.getSystemService(NotificationManager::class.java)
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val day = today.toEpochDay()
        val noon = today.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

        NotificationHelper.setStatusBarEnabled(app, true)
        repo.db.upsert(Task(id = "open-1", title = "Ship update", dueDateEpochDay = day))
        repo.db.upsert(Task(id = "inbox-done", title = "Buy snacks", dueDateEpochDay = null, isCompleted = true, completedAt = noon))
        repo.db.upsert(Task(id = "future-done", title = "Next week prep", dueDateEpochDay = day + 3, isCompleted = true, completedAt = noon))

        TaskScheduler.refresh(app, repo.db, updateWidgets = false, now = noon, forceStatusBar = true)
        val notifZero = nm.activeNotifications.firstOrNull { it.id == NotificationHelper.STATUS_BAR_ID }?.notification
        assertNotNull(notifZero)
        assertEquals(View.GONE, notifZero!!.contentView.apply(app, FrameLayout(app)).findViewById<View>(R.id.sahl_sb_done_count).visibility)
        assertEquals(View.GONE, notifZero.bigContentView.apply(app, FrameLayout(app)).findViewById<View>(R.id.sahl_sb_progress_label).visibility)

        // Complete one Today task and one Overdue task -> badge shows 2 done (still excludes inbox + future).
        repo.db.upsert(Task(id = "today-done", title = "Email team", dueDateEpochDay = day, isCompleted = true, completedAt = noon))
        repo.db.upsert(Task(id = "overdue-done", title = "Pay bill", dueDateEpochDay = day - 1, isCompleted = true, completedAt = noon))

        TaskScheduler.refresh(app, repo.db, updateWidgets = false, now = noon, forceStatusBar = true)
        val notifTwo = nm.activeNotifications.firstOrNull { it.id == NotificationHelper.STATUS_BAR_ID }?.notification
        assertNotNull(notifTwo)
        val collapsedTwo = notifTwo!!.contentView.apply(app, FrameLayout(app))
        val donePill = collapsedTwo.findViewById<TextView>(R.id.sahl_sb_done_count)
        assertEquals(View.VISIBLE, donePill.visibility)
        assertEquals(app.getString(R.string.status_bar_done_count, Fmt.number(app, 2)), donePill.text.toString())

        val expandedTwo = notifTwo.bigContentView.apply(app, FrameLayout(app))
        val progressLabel = expandedTwo.findViewById<TextView>(R.id.sahl_sb_progress_label)
        assertEquals(View.VISIBLE, progressLabel.visibility)
        assertEquals(
            app.getString(R.string.status_bar_progress_fmt, Fmt.number(app, 2), Fmt.number(app, 3)),
            progressLabel.text.toString(),
        )

        // Dismiss repost also uses scoped count.
        nm.cancel(NotificationHelper.STATUS_BAR_ID)
        TaskReminderReceiver().onReceive(app, Intent(app, TaskReminderReceiver::class.java).setAction(TaskReminderReceiver.STATUS_BAR_DISMISSED))
        val barrier = CountDownLatch(1)
        repo.io({ barrier.countDown() })
        assertTrue(barrier.await(10, TimeUnit.SECONDS))
        shadowOf(Looper.getMainLooper()).idle()

        val reposted = nm.activeNotifications.firstOrNull { it.id == NotificationHelper.STATUS_BAR_ID }?.notification
        assertNotNull(reposted)
        val repostedDone = reposted!!.contentView.apply(app, FrameLayout(app)).findViewById<TextView>(R.id.sahl_sb_done_count)
        assertEquals(View.VISIBLE, repostedDone.visibility)
        assertEquals(app.getString(R.string.status_bar_done_count, Fmt.number(app, 2)), repostedDone.text.toString())
    }
}
