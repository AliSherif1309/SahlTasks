package com.sahl.tasks

import android.app.Notification
import android.app.NotificationManager
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class PremiumFeaturesTest {
    @Test fun pinnedTaskAndStatusBarNotificationsResistClearAll() {
        val app = RuntimeEnvironment.getApplication()
        val manager = app.getSystemService(NotificationManager::class.java)
        val today = LocalDate.now().toEpochDay()
        TaskDb(app).use { db ->
            val task = Task("pin1", title = "Keep pinned", dueDateEpochDay = today, isPinnedNotification = true)
            val overdue = Task("od1", title = "Late task", dueDateEpochDay = today - 1)
            db.upsert(task)
            db.upsert(overdue)

            NotificationHelper.setStatusBarEnabled(app, true)
            TaskScheduler.refresh(app, db)

            val pinnedNotif = manager.activeNotifications.firstOrNull { it.tag == "pinned:pin1" }?.notification
            assertNotNull(pinnedNotif)
            assertTrue(pinnedNotif!!.flags and Notification.FLAG_NO_CLEAR != 0)
            assertTrue(pinnedNotif.flags and Notification.FLAG_ONGOING_EVENT != 0)
            assertNotNull(pinnedNotif.deleteIntent)

            val barNotif = manager.activeNotifications.firstOrNull { it.id == NotificationHelper.STATUS_BAR_ID }?.notification
            assertNotNull(barNotif)
            assertTrue(barNotif!!.flags and Notification.FLAG_NO_CLEAR != 0)
            assertTrue(barNotif.flags and Notification.FLAG_ONGOING_EVENT != 0)
            assertNotNull(barNotif.deleteIntent)

            // Simulate OS "Clear All" wiping notifications, then deleteIntent triggering force repost.
            manager.cancelAll()
            assertTrue(manager.activeNotifications.isEmpty())
            TaskScheduler.refresh(app, db, updateWidgets = false, forcePinnedTaskId = task.id)
            assertTrue(manager.activeNotifications.any { it.tag == "pinned:pin1" })
            assertTrue(manager.activeNotifications.any { it.id == NotificationHelper.STATUS_BAR_ID })

            NotificationHelper.setStatusBarEnabled(app, false)
            TaskScheduler.refresh(app, db)
            assertFalse(manager.activeNotifications.any { it.id == NotificationHelper.STATUS_BAR_ID })
        }
    }

    @Test fun calendarEngineBuildsMonthGridGroupsTasksAndFormatsHijri() {
        val month = YearMonth.of(2026, 12)
        val cells = CalendarEngine.monthCells(month, DayOfWeek.SUNDAY)
        assertTrue(cells.size % 7 == 0)
        assertEquals(31, cells.count { it != null })
        assertEquals(LocalDate.of(2026, 12, 1), cells.first { it != null })
        assertEquals(LocalDate.of(2026, 12, 31), cells.last { it != null })

        val day1 = LocalDate.of(2026, 12, 10).toEpochDay()
        val active = Task("a", title = "A", dueDateEpochDay = day1)
        val done = Task("b", title = "B", dueDateEpochDay = day1, isCompleted = true)
        val grouped = CalendarEngine.tasksByDay(listOf(active, done))
        assertEquals(listOf(active), grouped[day1])

        assertTrue(CalendarEngine.hijriLabel(LocalDate.of(2026, 12, 10), Locale.ENGLISH).isNotEmpty())
        assertTrue(CalendarEngine.hijriMonthSpan(month, Locale.ENGLISH).isNotEmpty())
    }

    @Test fun smartFiltersAndTagsWorkAccurately() {
        val today = 20_000L
        val overdue = Task("1", title = "Late", dueDateEpochDay = today - 2, tagsCsv = "Work,Urgent")
        val high = Task("2", title = "Big", dueDateEpochDay = today, priority = 3, tagsCsv = "work")
        val done = Task("3", title = "Done", dueDateEpochDay = today - 1, priority = 3, isCompleted = true, tagsCsv = "Work")
        val list = listOf(overdue, high, done)

        assertTrue(TaskRules.isVisibleIn(overdue, SmartView.OVERDUE, null, today))
        assertFalse(TaskRules.isVisibleIn(high, SmartView.OVERDUE, null, today))
        assertTrue(TaskRules.isVisibleIn(high, SmartView.HIGH_PRIORITY, null, today))
        assertFalse(TaskRules.isVisibleIn(overdue, SmartView.HIGH_PRIORITY, null, today))
        assertTrue(TaskRules.isVisibleIn(overdue, SmartView.TAG, "work", today))
        assertTrue(TaskRules.isVisibleIn(high, SmartView.TAG, "Work", today))
        assertFalse(TaskRules.isVisibleIn(done, SmartView.TAG, "Work", today))

        val tags = TaskRules.allTags(list)
        assertEquals(listOf("Work" to 2, "Urgent" to 1), tags)
    }

    @Test fun statsEngineComputesStreaksFocusAndHabits() {
        val zone = ZoneId.of("UTC")
        val today = LocalDate.of(2026, 12, 10)
        val todayMs = today.atStartOfDay(zone).toInstant().toEpochMilli() + 3600_000L
        val yestMs = today.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() + 3600_000L
        val tasks = listOf(
            Task("t1", title = "Done today", isCompleted = true, completedAt = todayMs),
            Task("t2", title = "Done yesterday", isCompleted = true, completedAt = yestMs),
            Task("t3", title = "Overdue", dueDateEpochDay = today.toEpochDay() - 1),
            Task("t4", title = "Future", dueDateEpochDay = today.toEpochDay() + 2),
        )
        val habit = Habit("h1", "Read")
        val logs = listOf(
            HabitLog("h1", today.toEpochDay(), 1),
            HabitLog("h1", today.toEpochDay() - 1, 1),
        )
        val focus = listOf(
            FocusSessionLog("f1", today.toEpochDay(), 25),
            FocusSessionLog("f2", today.toEpochDay() - 2, 40),
        )
        val report = StatsEngine.compute(tasks, listOf(habit), logs, focus, today, zone)
        assertEquals(1, report.completedToday)
        assertEquals(2, report.completedWeek)
        assertEquals(2, report.completedTotal)
        assertEquals(2, report.activeTasks)
        assertEquals(1, report.overdueTasks)
        assertEquals(25, report.focusTodayMin)
        assertEquals(65, report.focusWeekMin)
        assertEquals(65, report.focusTotalMin)
        assertEquals(2, report.completionStreakDays)
        assertEquals(1, report.habitsDoneToday)
        assertEquals(1, report.habitsScheduledToday)
        assertEquals(2, report.bestHabitStreak)
        assertEquals(7, report.last7Days.size)
    }

    @Test fun quickAddParsesTagsAndPriorityInEnglishAndArabic() {
        val now = LocalDateTime.of(2026, 12, 9, 12, 0)
        val r1 = QuickAddParser.parse("Ship release tomorrow 6pm #work #launch !!!", now)
        assertEquals("Ship release", r1.cleanTitle)
        assertEquals(now.toLocalDate().plusDays(1), r1.dueDate)
        assertEquals(LocalTime.of(18, 0), r1.dueTime)
        assertEquals(listOf("work", "launch"), r1.tags)
        assertEquals(3, r1.priority)

        val r2 = QuickAddParser.parse("مراجعة المشروع #عمل !متوسط", now)
        assertEquals("مراجعة المشروع", r2.cleanTitle)
        assertNull(r2.dueDate)
        assertEquals(listOf("عمل"), r2.tags)
        assertEquals(2, r2.priority)
    }

    @Test fun stopwatchCountsUpAcrossPauseAndResume() {
        val minute = FocusTimer.MINUTE_MS
        val start = FocusTimer.Clock(elapsed = 1000L, wall = 10_000L, boot = 1)
        val sw = FocusTimer.Session("sw1", "task1", isBreak = false, duration = 0L, leftAtStart = 0L, started = start, isStopwatch = true)
        val t1 = start.copy(elapsed = 1000L + 7 * minute, wall = 10_000L + 7 * minute)
        assertEquals(7 * minute, sw.elapsed(t1))
        assertEquals(Long.MAX_VALUE, sw.remaining(t1))
        assertEquals(7, sw.earnedMinutes(t1))

        val paused = sw.pause(t1)
        val t2 = t1.copy(elapsed = t1.elapsed + 10 * minute, wall = t1.wall + 10 * minute)
        assertEquals(7 * minute, paused.elapsed(t2))

        val resumed = paused.resume(t2)
        val t3 = t2.copy(elapsed = t2.elapsed + 5 * minute, wall = t2.wall + 5 * minute)
        assertEquals(12 * minute, resumed.elapsed(t3))
        assertEquals(12, resumed.earnedMinutes(t3))
    }

    @Test fun statusBarNotificationRendersInteractiveMiniDashboard() {
        val app = RuntimeEnvironment.getApplication()
        val manager = app.getSystemService(NotificationManager::class.java)
        val today = LocalDate.now().toEpochDay()
        val nowMs = System.currentTimeMillis()
        TaskDb(app).use { db ->
            db.upsert(Task("od1", title = "صلة رحم", dueDateEpochDay = today - 3))
            db.upsert(Task("od2", title = "Pay bill", dueDateEpochDay = today - 1))
            db.upsert(Task("td1", title = "Submit report", dueDateEpochDay = today, dueTimeMin = 17 * 60 + 30, priority = 3))
            db.upsert(Task("td2", title = "Read book", dueDateEpochDay = today))
            db.upsert(Task("done1", title = "Morning walk", dueDateEpochDay = today, isCompleted = true, completedAt = nowMs))

            NotificationHelper.setStatusBarEnabled(app, true)
            TaskScheduler.refresh(app, db)

            val notif = manager.activeNotifications.firstOrNull { it.id == NotificationHelper.STATUS_BAR_ID }?.notification
            assertNotNull(notif)
            assertEquals(R.layout.sahl_notif_statusbar_collapsed, notif!!.contentView.layoutId)
            assertEquals(R.layout.sahl_notif_statusbar_expanded, notif.bigContentView.layoutId)
            assertEquals(3, notif.actions.size)

            val expandedView = notif.bigContentView.apply(app, android.widget.FrameLayout(app))
            assertEquals(android.view.View.VISIBLE, expandedView.findViewById<android.view.View>(R.id.sahl_sb_pill_overdue).visibility)
            assertEquals(android.view.View.VISIBLE, expandedView.findViewById<android.view.View>(R.id.sahl_sb_pill_today).visibility)
            assertEquals(android.view.View.VISIBLE, expandedView.findViewById<android.view.View>(R.id.sahl_sb_progress).visibility)
            assertEquals(android.view.View.VISIBLE, expandedView.findViewById<android.view.View>(R.id.sahl_sb_row_1).visibility)
            assertEquals(android.view.View.VISIBLE, expandedView.findViewById<android.view.View>(R.id.sahl_sb_row_2).visibility)
            assertEquals(android.view.View.VISIBLE, expandedView.findViewById<android.view.View>(R.id.sahl_sb_row_3).visibility)
            assertEquals(android.view.View.VISIBLE, expandedView.findViewById<android.view.View>(R.id.sahl_sb_more).visibility)
            assertEquals("Submit report", expandedView.findViewById<android.widget.TextView>(R.id.sahl_sb_title_1).text.toString())
            assertEquals("Read book", expandedView.findViewById<android.widget.TextView>(R.id.sahl_sb_title_2).text.toString())
            assertEquals("Pay bill", expandedView.findViewById<android.widget.TextView>(R.id.sahl_sb_title_3).text.toString())

            val collapsedView = notif.contentView.apply(app, android.widget.FrameLayout(app))
            assertEquals("Submit report", collapsedView.findViewById<android.widget.TextView>(R.id.sahl_sb_next_title).text.toString())

            NotificationHelper.setStatusBarEnabled(app, false)
        }
    }

    @Test fun fmtDateShowsYearForEarlierMonthsInSameYear() {
        val app = RuntimeEnvironment.getApplication()
        val today = LocalDate.of(2026, 12, 11).toEpochDay()
        assertTrue(Fmt.date(app, LocalDate.of(2026, 1, 13).toEpochDay(), today).contains("2026"))
        assertTrue(Fmt.date(app, LocalDate.of(2026, 11, 27).toEpochDay(), today).contains("2026"))
        assertFalse(Fmt.date(app, LocalDate.of(2026, 12, 8).toEpochDay(), today).contains("2026"))
        assertFalse(Fmt.date(app, LocalDate.of(2026, 12, 20).toEpochDay(), today).contains("2026"))
        assertTrue(Fmt.date(app, LocalDate.of(2025, 9, 1).toEpochDay(), today).contains("2025"))
        assertTrue(Fmt.date(app, LocalDate.of(2027, 1, 13).toEpochDay(), today).contains("2027"))
    }
}
