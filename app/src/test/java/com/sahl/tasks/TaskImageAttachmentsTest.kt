package com.sahl.tasks

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TaskImageAttachmentsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test
    fun imageNamesValidationRejectsTraversalAndKeepsSafeNames() {
        assertTrue(ImageNames.isSafe("550e8400-e29b-41d4-a716-446655440000.jpg"))
        assertTrue(ImageNames.isSafe("photo_1.jpeg"))
        assertFalse(ImageNames.isSafe(""))
        assertFalse(ImageNames.isSafe("../secret.jpg"))
        assertFalse(ImageNames.isSafe("dir/file.jpg"))
        assertFalse(ImageNames.isSafe("dir\\file.jpg"))
        assertFalse(ImageNames.isSafe(".hidden"))

        val sanitized = ImageNames.sanitize(listOf("a.jpg", "../b.jpg", "a.jpg", " c.png ", "bad/name.jpg"))
        assertEquals(listOf("a.jpg", "c.png"), sanitized)
    }

    @Test
    fun taskDbUpgradesFromV10ToV11AndRoundTripsImagePaths() {
        val dbFile = context.getDatabasePath("upgrade_images_test.db")
        dbFile.parentFile?.mkdirs()
        dbFile.delete()

        val raw = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        raw.execSQL("""CREATE TABLE lists (id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL,
            color_hex TEXT NOT NULL, sort_order INTEGER NOT NULL, updated_at INTEGER NOT NULL, deleted_at INTEGER NOT NULL)""")
        raw.execSQL("""CREATE TABLE tasks (id TEXT PRIMARY KEY NOT NULL, list_id TEXT, title TEXT NOT NULL,
            notes TEXT NOT NULL DEFAULT '', due_date_epoch_day INTEGER, due_time_min INTEGER,
            priority INTEGER NOT NULL DEFAULT 0, is_completed INTEGER NOT NULL DEFAULT 0,
            completed_at INTEGER NOT NULL DEFAULT 0, sort_order INTEGER NOT NULL DEFAULT 0,
            tags_csv TEXT NOT NULL DEFAULT '', created_at INTEGER NOT NULL DEFAULT 0,
            updated_at INTEGER NOT NULL DEFAULT 0, deleted_at INTEGER NOT NULL DEFAULT 0,
            trashed_at INTEGER NOT NULL DEFAULT 0, reminder_offset_min INTEGER NOT NULL DEFAULT -1,
            recurrence_rule TEXT NOT NULL DEFAULT '', prayer_anchor TEXT NOT NULL DEFAULT '',
            extra_reminders_json TEXT NOT NULL DEFAULT '[]', is_pinned_notification INTEGER NOT NULL DEFAULT 0,
            constant_alert_interval_min INTEGER NOT NULL DEFAULT 0, is_pinned_to_top INTEGER NOT NULL DEFAULT 0,
            focus_minutes INTEGER NOT NULL DEFAULT 0, sync_id TEXT NOT NULL DEFAULT '', deleted INTEGER NOT NULL DEFAULT 0)""")
        raw.execSQL("""CREATE TABLE checklist_items (id TEXT PRIMARY KEY NOT NULL, task_id TEXT NOT NULL,
            text TEXT NOT NULL DEFAULT '', is_done INTEGER NOT NULL DEFAULT 0,
            sort_order INTEGER NOT NULL DEFAULT 0, updated_at INTEGER NOT NULL DEFAULT 0, deleted_at INTEGER NOT NULL DEFAULT 0)""")
        raw.execSQL("""CREATE TABLE habits (id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, notes TEXT NOT NULL,
            frequency_type TEXT NOT NULL, weekdays_csv TEXT NOT NULL, weekly_target INTEGER NOT NULL,
            goal_type TEXT NOT NULL, target_count INTEGER NOT NULL, unit_label TEXT NOT NULL, color_hex TEXT NOT NULL,
            reminder_time_min INTEGER, prayer_anchor TEXT NOT NULL, is_archived INTEGER NOT NULL,
            sort_order INTEGER NOT NULL, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, deleted_at INTEGER NOT NULL,
            extra_reminder_times_json TEXT NOT NULL DEFAULT '[]', prompt_note_on_check_in INTEGER NOT NULL DEFAULT 0,
            sync_id TEXT NOT NULL DEFAULT '', deleted INTEGER NOT NULL DEFAULT 0)""")
        raw.execSQL("""CREATE TABLE habit_logs (id TEXT PRIMARY KEY NOT NULL, habit_id TEXT NOT NULL,
            epoch_day INTEGER NOT NULL, value INTEGER NOT NULL, note TEXT NOT NULL DEFAULT '',
            updated_at INTEGER NOT NULL, deleted_at INTEGER NOT NULL, deleted INTEGER NOT NULL DEFAULT 0)""")
        raw.execSQL("INSERT INTO tasks (id, title, sync_id) VALUES ('t-old', 'Existing task', 't-old')")
        raw.version = 10
        raw.close()

        val helper = TaskDb(context) { }
        // Point helper at the upgraded v10 DB by using onUpgrade directly on the opened file
        val upgraded = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        helper.onUpgrade(upgraded, 10, TaskDb.VERSION)
        val cols = upgraded.rawQuery("PRAGMA table_info(tasks)", null).use { c ->
            buildSet { while (c.moveToNext()) add(c.getString(1)) }
        }
        assertTrue("image_paths_json column missing after v10->v11 upgrade", "image_paths_json" in cols)
        upgraded.close()
        helper.close()
        dbFile.delete()

        // Verify round-trip via fresh TaskDb
        val freshDb = TaskDb(context) { }
        val task = Task(id = "t-img-1", title = "With images", imagePaths = listOf("one.jpg", "two.jpg"), updatedAt = 100L)
        freshDb.upsert(task)
        val loaded = freshDb.task("t-img-1")
        assertEquals(listOf("one.jpg", "two.jpg"), loaded?.imagePaths)
        freshDb.close()
    }

    @Test
    fun folderSyncAndBackupPreserveImagePathsAndStayBackwardCompatible() {
        val t = Task(id = "t1", title = "Receipt", imagePaths = listOf("img1.jpg", "img2.jpg"), updatedAt = 500L)
        val snap = Snapshot(deviceId = "dev1", exportedAt = 500L, lists = emptyList(), tasks = listOf(t), checklistItems = emptyList())

        val json = TasksBackup.export(snap)
        val parsed = TasksBackup.parse(json)
        assertEquals(listOf("img1.jpg", "img2.jpg"), parsed.tasks.single().imagePaths)

        // Legacy snapshot without imagePaths field must load with emptyList()
        val legacyObj = JSONObject(json)
        legacyObj.getJSONArray("tasks").getJSONObject(0).remove("imagePaths")
        val legacyParsed = TasksBackup.parse(legacyObj.toString())
        assertEquals(emptyList<String>(), legacyParsed.tasks.single().imagePaths)
    }

    @Test
    fun cloudSyncMergePreservesLocalImagePathsWhenRemoteOmitsThem() {
        val local = Task(id = "t1", title = "Old title", imagePaths = listOf("keep.jpg"), updatedAt = 100L)
        val remote = CloudSyncEngine.RemoteTask(id = "t1", title = "New web title", updatedAt = 200L, imagePaths = null)
        val plan = CloudSyncEngine.merge(
            localLists = emptyList(),
            localTasks = listOf(local),
            localHabits = emptyList(),
            localHabitLogs = emptyList(),
            remoteTasks = listOf(remote),
            pushAllLocal = false,
        )
        val merged = plan.tasksToSaveLocally.single()
        assertEquals("New web title", merged.title)
        assertEquals(listOf("keep.jpg"), merged.imagePaths)
    }

    @Test
    fun deleteUnreferencedRemovesOnlyOrphanFiles() {
        val dir = TaskImages.dir(context)
        val keep = File(dir, "keep.jpg").apply { writeText("keep") }
        val orphan = File(dir, "orphan.jpg").apply { writeText("orphan") }
        try {
            TaskImages.deleteUnreferenced(context, listOf("keep.jpg", "orphan.jpg"), setOf("keep.jpg"))
            assertTrue(keep.exists())
            assertFalse(orphan.exists())
        } finally {
            keep.delete()
            orphan.delete()
        }
    }
}
