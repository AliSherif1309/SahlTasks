package com.sahl.tasks

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class ProOrganizationTest {
    @Test fun pinnedTasksLeadActiveSortsIndependentlyOfNotificationPins() {
        val regular = Task("regular", title = "Regular", dueDateEpochDay = 1, priority = 3,
            isPinnedNotification = true, completedAt = 2)
        val pinned = Task("pinned", title = "Pinned", dueDateEpochDay = 2, sortOrder = 1,
            isPinnedToTop = true, completedAt = 1)
        SortMode.entries.forEach { sort ->
            assertEquals(listOf(pinned, regular), TaskRules.sort(listOf(regular, pinned), sort, SmartView.LIST))
        }
        assertEquals(listOf(regular, pinned), TaskRules.sort(listOf(pinned, regular), SortMode.DUE, SmartView.COMPLETED))
    }

    @Test fun matrixClassifiesPrioritiesAndOnlyDelegatesSoonDueLowPriority() {
        val today = 25L
        val task = Task("task", title = "Task")
        assertEquals(MatrixQuadrant.DO_FIRST, MatrixQuadrant.of(task.copy(priority = 3), today))
        assertEquals(MatrixQuadrant.SCHEDULE, MatrixQuadrant.of(task.copy(priority = 2, dueDateEpochDay = today), today))
        assertEquals(MatrixQuadrant.DELEGATE, MatrixQuadrant.of(task.copy(priority = 1, dueDateEpochDay = today + 1), today))
        assertEquals(MatrixQuadrant.LATER, MatrixQuadrant.of(task.copy(priority = 1, dueDateEpochDay = today + 2), today))
        assertEquals(MatrixQuadrant.LATER, MatrixQuadrant.of(task, today))
    }

    @Test fun templatesCanBeCreatedUpdatedInstantiatedAndDeleted() {
        TaskDb(RuntimeEnvironment.getApplication()).use { db ->
            db.upsert(TaskList("work", "Work"))
            val source = Task("source", listId = "work", title = "Prepare report", notes = "Use the latest data",
                priority = 2, isPinnedToTop = true, isPinnedNotification = true, reminderOffsetMin = 15)
            db.upsert(source)
            db.upsert(ChecklistItem("later", source.id, "Send", sortOrder = 2))
            db.upsert(ChecklistItem("first", source.id, "Review", sortOrder = 1, isDone = true))
            db.upsert(ChecklistItem("deleted", source.id, "Draft", deletedAt = 1))
            val template = requireNotNull(db.createTemplate(source.id, 10))
            val renamed = template.copy(name = "Weekly report")
            db.upsert(renamed)
            assertEquals(listOf(renamed), db.templates())

            val task = requireNotNull(db.instantiateTemplate(template.id, 20))
            assertNotEquals(source.id, task.id)
            assertEquals(source.title, task.title)
            assertEquals(source.notes, task.notes)
            assertEquals(source.priority, task.priority)
            assertEquals(source.listId, task.listId)
            assertEquals(source.reminderOffsetMin, task.reminderOffsetMin)
            assertFalse(task.isPinnedToTop)
            assertFalse(task.isPinnedNotification)
            assertTrue(requireNotNull(db.task(source.id)).isPinnedToTop)
            val items = db.checklist(task.id)
            assertEquals(listOf("Review", "Send"), items.map { it.text })
            assertTrue(items.none { it.isDone || it.id in setOf("first", "later") })
            db.upsert(TaskList("work", "Work", deletedAt = 21))
            assertNull(requireNotNull(db.instantiateTemplate(template.id, 22)).listId)
            db.deleteTemplate(template.id)
            assertTrue(db.templates().isEmpty())
            assertNull(db.instantiateTemplate(template.id, 23))
            assertEquals(2, db.checklist(task.id).size)
        }
    }

    @Test fun backsUpAndRestoresPinsAndTemplatesAndReadsOlderBackups() {
        val legacyJson = """{"schemaVersion":1,"appId":"com.sahl.tasks","deviceId":"old","exportedAt":1,
            "lists":[],"tasks":[{"id":"legacy","title":"Legacy","updatedAt":1}],"checklistItems":[]}"""
        val legacy = TasksBackup.parse(legacyJson)
        assertFalse(legacy.tasks.single().isPinnedToTop)
        assertTrue(legacy.taskTemplates.isEmpty())
        TaskDb(RuntimeEnvironment.getApplication()).use { db ->
            val task = Task("task", title = "Checklist template", isPinnedToTop = true)
            db.upsert(task)
            db.upsert(ChecklistItem("item", task.id, "مراجعة"))
            val template = requireNotNull(db.createTemplate(task.id, 2))
            val snapshot = db.snapshot("device", 2, includeTemplates = true)
            val parsed = TasksBackup.parse(TasksBackup.export(snapshot))
            assertEquals(snapshot, parsed)

            db.deleteTemplate(template.id)
            db.upsert(task.copy(isPinnedToTop = false))
            val plan = TasksBackup.restorePlan(parsed, db.snapshot("device", 3), 4)
            db.applyAll(plan.lists, plan.tasks, plan.checklistItems, plan.habits, plan.habitLogs, plan.taskTemplates)
            assertTrue(requireNotNull(db.task(task.id)).isPinnedToTop)
            assertEquals(listOf(template), db.templates())
        }
    }
}
