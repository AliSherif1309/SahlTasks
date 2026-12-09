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
        val app = RuntimeEnvironment.getApplication()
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

    @Test fun historicalRowsNeverConsumeActiveBackfillEvenWhenDueDateChanged() {
        val csv = "List Name,Title,Due Date,Repeat,Status,taskId\n" +
            "Work,Review,2027-01-24,,2,historical\n" +
            "Work,Review,2027-01-24,FREQ=MONTHLY;INTERVAL=1;BYMONTHDAY=24,0,active"
        val first = TickTickImporter.import(csv, db.lists(), now = 100)
        db.applyAll(first.newLists, listOf(first.tasks.last().copy(id = "legacy", title = "  REVIEW  ",
            recurrenceRule = "None", dueDateEpochDay = null, notes = "Local edit")), emptyList())
        repeat(2) { db.applyTickTickImport(TickTickImporter.import(csv, db.lists(), now = 200L + it)) }
        assertEquals(2, db.tasks().size)
        val active = db.tasks().single { !it.isCompleted }
        assertEquals("legacy", active.id)
        assertEquals("Local edit", active.notes)
        assertTrue(active.recurrenceRule.contains("BYMONTHDAY=24"))
        assertTrue(db.tasks().single { it.isCompleted }.recurrenceRule.isEmpty())
    }

    @Test fun unparsedNonEmptyRepeatCountIsReported() {
        val result = TickTickImporter.import("List Name,Title,Repeat\nWork,A,FREQ=UNKNOWN\nWork,B,\nWork,C,FREQ=DAILY;INTERVAL=30", emptyList())
        assertEquals(1, result.unparsedRepeats)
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
