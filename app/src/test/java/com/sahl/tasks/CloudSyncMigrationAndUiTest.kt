package com.sahl.tasks

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class CloudSyncMigrationAndUiTest {

    @Test
    @Config(sdk = [34])
    fun upgradesDatabaseFromVersion9To10WithoutDataLossAndBackfillsSyncMetadata() {
        val app = RuntimeEnvironment.getApplication()
        app.deleteDatabase(TaskDb.NAME)

        // Seed a realistic version-9 database with active + tombstoned tasks, habits, and habit check-in notes.
        val dbFile = app.getDatabasePath(TaskDb.NAME)
        dbFile.parentFile?.mkdirs()
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
            db.execSQL("""CREATE TABLE lists (
                id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, color_hex TEXT NOT NULL DEFAULT '#1E8A70',
                sort_order INTEGER NOT NULL DEFAULT 0, updated_at INTEGER NOT NULL DEFAULT 0, deleted_at INTEGER NOT NULL DEFAULT 0
            )""")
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
                is_pinned_to_top INTEGER NOT NULL DEFAULT 0, focus_minutes INTEGER NOT NULL DEFAULT 0
            )""")
            db.execSQL("""CREATE TABLE checklist_items (
                id TEXT PRIMARY KEY NOT NULL, task_id TEXT NOT NULL, text TEXT NOT NULL DEFAULT '',
                is_done INTEGER NOT NULL DEFAULT 0, sort_order INTEGER NOT NULL DEFAULT 0,
                updated_at INTEGER NOT NULL DEFAULT 0, deleted_at INTEGER NOT NULL DEFAULT 0
            )""")
            db.execSQL("""CREATE TABLE focus_sessions (
                id TEXT PRIMARY KEY NOT NULL, epoch_day INTEGER NOT NULL DEFAULT 0, minutes INTEGER NOT NULL DEFAULT 0
            )""")
            db.execSQL("""CREATE TABLE task_templates (
                id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, title TEXT NOT NULL, notes TEXT NOT NULL DEFAULT '',
                priority INTEGER NOT NULL DEFAULT 0, list_id TEXT, subtasks_json TEXT NOT NULL DEFAULT '[]',
                default_reminder_offset_min INTEGER NOT NULL DEFAULT -1, created_at INTEGER NOT NULL DEFAULT 0
            )""")
            db.execSQL("""CREATE TABLE habits (
                id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, notes TEXT NOT NULL,
                frequency_type TEXT NOT NULL, weekdays_csv TEXT NOT NULL, weekly_target INTEGER NOT NULL,
                goal_type TEXT NOT NULL, target_count INTEGER NOT NULL, unit_label TEXT NOT NULL, color_hex TEXT NOT NULL,
                reminder_time_min INTEGER, prayer_anchor TEXT NOT NULL, is_archived INTEGER NOT NULL,
                sort_order INTEGER NOT NULL, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, deleted_at INTEGER NOT NULL,
                extra_reminder_times_json TEXT NOT NULL DEFAULT '[]', prompt_note_on_check_in INTEGER NOT NULL DEFAULT 0
            )""")
            db.execSQL("""CREATE TABLE habit_logs (
                id TEXT PRIMARY KEY NOT NULL, habit_id TEXT NOT NULL, epoch_day INTEGER NOT NULL,
                value INTEGER NOT NULL, note TEXT NOT NULL DEFAULT '', updated_at INTEGER NOT NULL, deleted_at INTEGER NOT NULL
            )""")

            db.execSQL("INSERT INTO lists VALUES ('list-1', 'Work', '#1E8A70', 0, 1000, 0)")
            db.execSQL("""INSERT INTO tasks VALUES (
                'task-active', 'list-1', 'Ship sync', 'Zero data loss', 20800, 540, 3, 0, 0, 1, 'release',
                1000, 1500, 0, 0, 10, 'DAILY:1', '', '[]', 0, 0, 1, 25
            )""")
            db.execSQL("""INSERT INTO tasks VALUES (
                'task-deleted', NULL, 'Old deleted', '', NULL, NULL, 0, 0, 0, 2, '',
                900, 1200, 1200, 0, -1, '', '', '[]', 0, 0, 0, 0
            )""")
            db.execSQL("""INSERT INTO habits VALUES (
                'habit-1', 'Fajr Reading', '15 mins', 'DAILY', '', 1, 'CHECK', 1, '', '#E5BC54',
                330, '', 0, 0, 1000, 1400, 0, '[]', 1
            )""")
            db.execSQL("""INSERT INTO habit_logs VALUES (
                'habit-1_20800', 'habit-1', 20800, 1, 'Read 5 pages peacefully', 1450, 0
            )""")
            db.execSQL("""INSERT INTO habit_logs VALUES (
                'habit-1_20799', 'habit-1', 20799, 0, '', 1460, 1460
            )""")
            db.version = 9
        }

        TaskDb(app).use { db ->
            assertEquals(TaskDb.VERSION, db.writableDatabase.version)

            // Verify all existing user records survived migration intact
            val activeTask = db.task("task-active")!!
            assertEquals("Ship sync", activeTask.title)
            assertEquals("Zero data loss", activeTask.notes)
            assertEquals(3, activeTask.priority)
            assertEquals("DAILY:1", activeTask.recurrenceRule)
            assertEquals(25, activeTask.focusMinutes)

            val habit = db.habits().single()
            assertEquals("habit-1", habit.id)
            assertEquals("Fajr Reading", habit.name)
            assertTrue(habit.promptNoteOnCheckIn)

            val log = db.habitLogs("habit-1", 20800, 20800).single()
            assertEquals(1, log.value)
            assertEquals("Read 5 pages peacefully", log.note)

            // Verify backfilled sync_id and deleted tombstone columns directly in SQLite
            db.readableDatabase.rawQuery("SELECT id, sync_id, deleted FROM tasks ORDER BY id", null).use { c ->
                assertTrue(c.moveToNext())
                assertEquals("task-active", c.getString(0))
                assertEquals("task-active", c.getString(1))
                assertEquals(0, c.getInt(2))
                assertTrue(c.moveToNext())
                assertEquals("task-deleted", c.getString(0))
                assertEquals("task-deleted", c.getString(1))
                assertEquals(1, c.getInt(2))
            }
            db.readableDatabase.rawQuery("SELECT id, sync_id, deleted FROM habits", null).use { c ->
                assertTrue(c.moveToNext())
                assertEquals("habit-1", c.getString(0))
                assertEquals("habit-1", c.getString(1))
                assertEquals(0, c.getInt(2))
            }
            db.readableDatabase.rawQuery("SELECT epoch_day, deleted FROM habit_logs ORDER BY epoch_day", null).use { c ->
                assertTrue(c.moveToNext())
                assertEquals(20799L, c.getLong(0))
                assertEquals(1, c.getInt(1))
                assertTrue(c.moveToNext())
                assertEquals(20800L, c.getLong(0))
                assertEquals(0, c.getInt(1))
            }
        }
    }

    @Test
    @Config(sdk = [30, 34])
    fun settingsRendersAccountAndSyncCardInBothLanguagesAndThemes() {
        val app = RuntimeEnvironment.getApplication()
        for (lang in listOf("en", "ar")) for (theme in listOf("light", "dark")) {
            SahlUi.prefs(app).edit().putString("lang", lang).putString("theme", theme).commit()
            val ctrl = Robolectric.buildActivity(SettingsActivity::class.java).setup()
            val activity = ctrl.get()
            val labels = descendants(activity.window.decorView).filterIsInstance<TextView>().map { it.text.toString() }.toList()
            assertTrue("Missing Account & Sync header ($lang/$theme)", labels.contains(activity.getString(R.string.section_account_sync)))
            assertTrue("Missing Sign in with Google button ($lang/$theme)", labels.contains(activity.getString(R.string.cloud_sync_sign_in)))
            assertTrue("Missing sync description ($lang/$theme)", labels.contains(activity.getString(R.string.cloud_sync_desc)))
            ctrl.pause().stop().destroy()
        }
    }

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(descendants(view.getChildAt(i)))
    }
}
