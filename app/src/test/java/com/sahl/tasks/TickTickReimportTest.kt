package com.sahl.tasks

import android.app.Application
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class TickTickReimportTest {
    private lateinit var db: TaskDb
    private val csv = "List Name,Title,Due Date,Repeat,taskId,Content\nWork,Review,2027-01-31,FREQ=MONTHLY;BYMONTHDAY=31,review,Notes"

    @Before fun setup() {
        val app = RuntimeEnvironment.getApplication<Application>()
        app.deleteDatabase(TaskDb.NAME)
        db = TaskDb(app)
    }

    @After fun close() { db.close() }

    private fun parsed(now: Long = 100) = TickTickImporter.import(csv, db.lists(), now = now)

    @Test fun reimportBackfillsOnlyMissingRecurrenceWithoutDuplicatingOrClobberingEdits() {
        val first = parsed()
        db.applyAll(first.newLists, first.tasks.map { it.copy(recurrenceRule = "", notes = "Local notes", priority = 3) }, emptyList())
        val original = db.tasks().single()
        db.applyTickTickImport(parsed(200))
        val backfilled = db.tasks().single()
        assertEquals(original.copy(recurrenceRule = first.tasks.single().recurrenceRule, updatedAt = 200), backfilled)
        db.applyTickTickImport(parsed(300))
        assertEquals(backfilled, db.tasks().single())
        db.upsert(backfilled.copy(recurrenceRule = "WEEKLY:2"))
        db.applyTickTickImport(parsed(400))
        assertEquals("WEEKLY:2", db.tasks().single().recurrenceRule)
    }

    @Test fun fallbackIdentityMatchesTitleListAndDueAndDoesNotResurrectDeletedTasks() {
        val first = parsed()
        db.applyAll(first.newLists, first.tasks.map { it.copy(id = "legacy", recurrenceRule = "None") }, emptyList())
        db.applyTickTickImport(parsed(200))
        assertEquals("legacy", db.tasks().single().id)
        assertTrue(db.tasks().single().recurrenceRule.contains("BYMONTHDAY=31"))
        val original = first.tasks.single().copy(deletedAt = 500, updatedAt = 500)
        db.upsert(original)
        db.applyTickTickImport(parsed(600))
        assertEquals(original, db.task(original.id, includeDeleted = true))
    }

    @Test fun firstImportIsIdempotentAndMonthlyCompletionPreservesTheList() {
        db.applyTickTickImport(parsed())
        db.applyTickTickImport(parsed(200))
        val task = db.tasks().single()
        val completed = LocalDate.parse("2027-01-31").atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        db.setCompleted(task.id, true, completed, 300)
        val next = requireNotNull(db.task(RecurrenceEngine.successorId(task.id)))
        assertEquals(task.listId, next.listId)
        assertEquals(LocalDate.parse("2027-02-28").toEpochDay(), next.dueDateEpochDay)
        db.setCompleted(task.id, true, completed, 400)
        assertEquals(2, db.tasks().size)
    }
}
