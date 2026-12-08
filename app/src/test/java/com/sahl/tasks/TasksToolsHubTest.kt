package com.sahl.tasks

import android.content.Context
import com.sahl.tasks.TasksToolsHub.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TasksToolsHubTest {
    @Test fun evaluatesReadinessAcrossSupportedApiLevels() {
        for (sdk in 26..35) {
            val setup = TasksToolsHub.evaluate(sdk, permission = false, enabled = true, exact = false,
                unrestricted = false, folder = false, adhan = false)
            assertEquals(if (sdk < 33) Status.READY else Status.SETUP, setup.notifications)
            assertEquals(if (sdk < 31) Status.READY else Status.SETUP, setup.alarms)
            assertEquals(Status.SETUP, setup.battery)
            assertEquals(Status.OPTIONAL, setup.folder)
            assertEquals(Status.OPTIONAL, setup.adhan)
            val ready = TasksToolsHub.evaluate(sdk, true, true, true, true, true, true)
            assertEquals(TasksToolsHub.Readiness(Status.READY, Status.READY, Status.UNRESTRICTED, Status.CONNECTED, Status.CONNECTED), ready)
            assertEquals(Status.SETUP, TasksToolsHub.evaluate(sdk, true, false, true, true, true, true).notifications)
        }
    }

    @Test fun migratesTheV1DbWithoutLosingRecords() {
        val app = RuntimeEnvironment.getApplication()
        app.deleteDatabase(TaskDb.NAME)
        app.openOrCreateDatabase(TaskDb.NAME, Context.MODE_PRIVATE, null).use { db ->
            db.execSQL("""CREATE TABLE tasks (
                id TEXT PRIMARY KEY NOT NULL, list_id TEXT, title TEXT NOT NULL, notes TEXT NOT NULL DEFAULT '',
                due_date_epoch_day INTEGER, due_time_min INTEGER, priority INTEGER NOT NULL DEFAULT 0,
                is_completed INTEGER NOT NULL DEFAULT 0, completed_at INTEGER NOT NULL DEFAULT 0,
                sort_order INTEGER NOT NULL DEFAULT 0, tags_csv TEXT NOT NULL DEFAULT '',
                created_at INTEGER NOT NULL DEFAULT 0, updated_at INTEGER NOT NULL DEFAULT 0,
                deleted_at INTEGER NOT NULL DEFAULT 0, trashed_at INTEGER NOT NULL DEFAULT 0)""")
            db.execSQL("""CREATE TABLE checklist_items (
                id TEXT PRIMARY KEY NOT NULL, task_id TEXT NOT NULL, text TEXT NOT NULL, is_done INTEGER NOT NULL,
                sort_order INTEGER NOT NULL, updated_at INTEGER NOT NULL, deleted_at INTEGER NOT NULL)""")
            db.execSQL("CREATE TABLE lists (id TEXT PRIMARY KEY, name TEXT, color_hex TEXT, sort_order INTEGER, updated_at INTEGER, deleted_at INTEGER)")
            db.execSQL("INSERT INTO lists VALUES ('list','List','#1E8A70',17,25,0)")
            db.execSQL("INSERT INTO tasks (id,list_id,title,due_time_min,trashed_at) VALUES ('old','list','Original',540,12)")
            db.execSQL("INSERT INTO checklist_items VALUES ('check','old','Keep this',1,0,9,0)")
            db.version = 1
        }
        TaskDb(app).use { db ->
            val old = requireNotNull(db.task("old"))
            assertEquals(Task("old", "list", "Original", dueTimeMin = 540, trashedAt = 12), old)
            assertTrue(db.checklist("old").single().isDone)
            assertEquals("List", db.lists().single().name)
            db.upsert(old.copy(reminderOffsetMin = 30, recurrenceRule = "DAILY:3", prayerAnchor = "MAGHRIB:+10"))
            assertEquals(30, db.task("old")?.reminderOffsetMin)
            assertEquals("DAILY:3", db.task("old")?.recurrenceRule)
            assertEquals("MAGHRIB:+10", db.task("old")?.prayerAnchor)
            assertEquals(TaskDb.VERSION, db.readableDatabase.version)
        }
    }

    @Test fun readsAndMergesPhase1SnapshotsAndRestoresPhase2Fields() {
        val phase1 = """{"schemaVersion":1,"appId":"com.sahl.tasks","deviceId":"old","exportedAt":10,
            "lists":[],"tasks":[{"id":"task","title":"Phase 1","updatedAt":9}],
            "checklistItems":[{"id":"item","taskId":"task","text":"Step","updatedAt":10}]}"""
        val imported = TasksBackup.parse(phase1)
        assertEquals(Task("task", title = "Phase 1", updatedAt = 9), imported.tasks.single())
        val local = Snapshot("new", 0, emptyList(), emptyList(), emptyList())
        val sync = FolderSyncEngine.merge(local, listOf(FolderSyncEngine.parseStrict(phase1)), 20)
        assertEquals(imported.tasks, sync.changedTasks)
        assertEquals(imported.checklistItems, sync.changedItems)
        val phase2Task = imported.tasks.single().copy(reminderOffsetMin = 60, recurrenceRule = "AFTER_COMPLETE:3D", prayerAnchor = "FAJR:+15")
        val updated = imported.copy(tasks = listOf(phase2Task))
        assertEquals(updated, TasksBackup.parse(TasksBackup.export(updated)))
        assertEquals(phase2Task.copy(updatedAt = 99), TasksBackup.restorePlan(updated, local, 99).tasks.single())
    }

    @Test fun completingTwiceDoesNotDuplicateOrResurrectTheNextOccurrence() {
        val app = RuntimeEnvironment.getApplication()
        TaskDb(app).use { db ->
            db.upsert(Task("repeat", title = "Repeat", recurrenceRule = "AFTER_COMPLETE:1D"))
            db.upsert(ChecklistItem("step", "repeat", "Step", isDone = true))
            db.setCompleted("repeat", true, 1000, 1000)
            db.setCompleted("repeat", true, 2000, 2000)
            val successor = db.tasks().single { it.id != "repeat" }
            assertEquals(false, db.checklist(successor.id).single().isDone)
            assertEquals(1000L, db.task("repeat")?.completedAt)
            db.upsert(successor.copy(deletedAt = 3000, updatedAt = 3000))
            db.setCompleted("repeat", false, 4000, 4000)
            db.setCompleted("repeat", true, 5000, 5000)
            assertEquals(1, db.tasks().size)
            assertEquals(3000L, db.task(successor.id, includeDeleted = true)?.deletedAt)
        }
    }

    @Test fun undoRecurringCompletionTombstonesSuccessorAndCanBeCompletedAgain() {
        val app = RuntimeEnvironment.getApplication()
        TaskDb(app).use { db ->
            db.upsert(Task("undo-repeat", title = "Repeat", recurrenceRule = "DAILY:1"))
            db.upsert(ChecklistItem("undo-step", "undo-repeat", "Step", isDone = true))
            db.setCompleted("undo-repeat", true, 1000, 1000)
            val successorId = RecurrenceEngine.successorId("undo-repeat")
            assertEquals(true, db.task("undo-repeat")?.isCompleted)
            assertEquals(false, db.checklist(successorId).single().isDone)
            assertEquals(true, db.undoRecurringCompletion("undo-repeat", 1000, 2000))
            assertEquals(false, db.task("undo-repeat")?.isCompleted)
            assertEquals(null, db.task(successorId))
            assertEquals(2000L, db.task(successorId, includeDeleted = true)?.deletedAt)
            assertEquals(2000L, db.allItems(true).single { it.taskId == successorId }.deletedAt)
            db.setCompleted("undo-repeat", true, 3000, 3000)
            assertEquals(0L, db.task(successorId)?.deletedAt)
            assertEquals(false, db.checklist(successorId).single().isDone)
        }
    }

    @Test fun undoDoesNotOverwriteAnEditedSuccessor() {
        val app = RuntimeEnvironment.getApplication()
        TaskDb(app).use { db ->
            db.upsert(Task("changed-repeat", title = "Repeat", recurrenceRule = "DAILY:1"))
            db.setCompleted("changed-repeat", true, 1000, 1000)
            val next = requireNotNull(db.task(RecurrenceEngine.successorId("changed-repeat")))
            db.upsert(next.copy(title = "Edited", updatedAt = 1500))
            assertEquals(false, db.undoRecurringCompletion("changed-repeat", 1000, 2000))
            assertEquals("Edited", db.task(next.id)?.title)
            assertEquals(true, db.task("changed-repeat")?.isCompleted)
        }
    }
}
