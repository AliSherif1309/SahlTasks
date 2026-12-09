package com.sahl.tasks

import android.content.Context

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HabitDataTest {
    @Test fun versionSixPreservesRemindersAndDefaultsTaskFocusMinutes() {
        val app = RuntimeEnvironment.getApplication()
        app.deleteDatabase(TaskDb.NAME)
        app.openOrCreateDatabase(TaskDb.NAME, Context.MODE_PRIVATE, null).use { db ->
            db.execSQL("""CREATE TABLE tasks (
                id TEXT PRIMARY KEY NOT NULL, list_id TEXT, title TEXT NOT NULL, notes TEXT NOT NULL DEFAULT '',
                due_date_epoch_day INTEGER, due_time_min INTEGER, priority INTEGER NOT NULL DEFAULT 0,
                is_completed INTEGER NOT NULL DEFAULT 0, completed_at INTEGER NOT NULL DEFAULT 0,
                sort_order INTEGER NOT NULL DEFAULT 0, tags_csv TEXT NOT NULL DEFAULT '',
                created_at INTEGER NOT NULL DEFAULT 0, updated_at INTEGER NOT NULL DEFAULT 0,
                deleted_at INTEGER NOT NULL DEFAULT 0, trashed_at INTEGER NOT NULL DEFAULT 0,
                reminder_offset_min INTEGER NOT NULL DEFAULT -1, recurrence_rule TEXT NOT NULL DEFAULT '',
                prayer_anchor TEXT NOT NULL DEFAULT '', extra_reminders_json TEXT NOT NULL DEFAULT '[]',
                is_pinned_notification INTEGER NOT NULL DEFAULT 0, constant_alert_interval_min INTEGER NOT NULL DEFAULT 0,
                is_pinned_to_top INTEGER NOT NULL DEFAULT 0
            )""")
            db.execSQL("INSERT INTO tasks (id, title) VALUES ('t', 'Read')")
            db.execSQL("""CREATE TABLE habits (
                id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, notes TEXT NOT NULL,
                frequency_type TEXT NOT NULL, weekdays_csv TEXT NOT NULL, weekly_target INTEGER NOT NULL,
                goal_type TEXT NOT NULL, target_count INTEGER NOT NULL, unit_label TEXT NOT NULL, color_hex TEXT NOT NULL,
                reminder_time_min INTEGER, prayer_anchor TEXT NOT NULL, is_archived INTEGER NOT NULL,
                sort_order INTEGER NOT NULL, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, deleted_at INTEGER NOT NULL
            )""")
            db.execSQL("""INSERT INTO habits VALUES (
                'h', 'Read', '', 'DAILY', '', 1, 'CHECK', 1, '', '#0D9488', 480, 'fajr', 0, 0, 1, 1, 0
            )""")
            db.version = 6
        }
        TaskDb(app).use { db ->
            assertEquals(Task("t", title = "Read"), db.task("t"))
            val habit = db.habits().single()
            assertEquals(listOf(480), habit.reminderTimes())
            assertEquals("fajr", habit.prayerAnchor)
            db.upsert(habit.withReminderTimes(listOf(360, 480, 1200)))
            assertEquals(360, db.habits().single().reminderTimeMin)
            assertEquals(listOf(480, 1200), db.habits().single().extraReminderTimes)
        }
    }

    @Test fun upgradeAndRoundTrip() {
        val app = RuntimeEnvironment.getApplication()
        app.deleteDatabase(TaskDb.NAME)
        TaskDb(app).use { db ->
            db.upsert(Task("t", title = "Task", updatedAt = 1))
            db.upsert(ChecklistItem("i", "t", "Item", updatedAt = 1))
            db.writableDatabase.execSQL("DROP TABLE habit_logs")
            db.writableDatabase.execSQL("DROP TABLE habits")
            db.writableDatabase.version = 2
        }
        TaskDb(app) {}.use { db ->
            assertEquals("Task", db.task("t")?.title)
            assertEquals("Item", db.checklist("t").single().text)
            val habit = Habit("h", "Water", goalType = HabitGoal.COUNT, targetCount = 4, updatedAt = 2)
                .withReminderTimes(listOf(480, 720, 1200))
            val log = HabitLog("h", 20000, 3, "note", 3)
            db.applyAll(emptyList(), emptyList(), emptyList(), listOf(habit), listOf(log))
            assertEquals(habit, db.habits().single())
            assertEquals(log, db.habitLogs("h", 20000, 20000).single())
            assertEquals(TaskDb.VERSION, db.writableDatabase.version)
        }
    }
}
