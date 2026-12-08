package com.sahl.tasks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class TasksBackupTest {

    @Test
    fun fullJsonExportImportRoundTrip() {
        val snap = Snapshot(
            deviceId = "dev123",
            exportedAt = 1_700_000_000_000L,
            lists = listOf(TaskList("l1", "العمل", "#0B5D4B", 1, updatedAt = 100)),
            tasks = listOf(
                Task(
                    id = "t1", listId = "l1", title = "مراجعة الخطة", notes = "سطر 1\nسطر 2",
                    dueDateEpochDay = 20500L, dueTimeMin = 540, priority = 3, isCompleted = false,
                    sortOrder = 1, tagsCsv = "مهم,عمل", createdAt = 90, updatedAt = 120,
                ),
                Task(
                    id = "t2", listId = null, title = "Deleted task", updatedAt = 130, deletedAt = 130,
                ),
            ),
            checklistItems = listOf(
                ChecklistItem("c1", "t1", "الخطوة الأولى", isDone = true, sortOrder = 0, updatedAt = 125),
                ChecklistItem("c2", "t1", "Step 2", isDone = false, sortOrder = 1, updatedAt = 126),
            ),
        )

        val json = TasksBackup.export(snap)
        val parsed = TasksBackup.parse(json)
        assertEquals(snap, parsed)

        val sum = TasksBackup.summary(parsed)
        assertEquals(TasksBackup.Summary(lists = 1, tasks = 1, checklistItems = 2), sum)
    }

    @Test
    fun restorePlanReStampsBackupAndTombstonesRemovedLocalRecords() {
        val current = Snapshot(
            deviceId = "dev1", exportedAt = 100,
            lists = listOf(TaskList("l-old", "Old", updatedAt = 50)),
            tasks = listOf(Task("t-old", title = "Old task", updatedAt = 50)),
            checklistItems = emptyList(),
        )
        val backup = Snapshot(
            deviceId = "dev0", exportedAt = 20,
            lists = listOf(TaskList("l-new", "Restored", updatedAt = 20)),
            tasks = listOf(Task("t-new", listId = "l-new", title = "Restored task", updatedAt = 20)),
            checklistItems = emptyList(),
        )

        val plan = TasksBackup.restorePlan(backup, current, now = 999L)
        assertEquals(2, plan.lists.size)
        assertEquals(999L, plan.lists.first { it.id == "l-new" }.updatedAt)
        assertEquals(999L, plan.lists.first { it.id == "l-old" }.deletedAt)
        assertEquals(999L, plan.tasks.first { it.id == "t-old" }.deletedAt)
    }

    @Test
    fun rejectsCorruptedWrongAppIdAndInvalidPayloads() {
        val badPayloads = listOf(
            "",
            "not json",
            """{"schemaVersion":1,"appId":"com.wrong.app","lists":[],"tasks":[],"checklistItems":[]}""",
            """{"schemaVersion":99,"appId":"com.sahl.tasks","lists":[],"tasks":[],"checklistItems":[]}""",
            """{"schemaVersion":1,"appId":"com.sahl.tasks","lists":[{"id":"dup","name":"A","updatedAt":1},{"id":"dup","name":"B","updatedAt":1}],"tasks":[],"checklistItems":[]}""",
            """{"schemaVersion":1,"appId":"com.sahl.tasks","lists":[],"tasks":[],"checklistItems":[{"id":"c1","taskId":"missing","text":"Orphan","updatedAt":1}]}""",
        )
        for (payload in badPayloads) {
            try {
                TasksBackup.parse(payload)
                fail("Expected BackupException for: $payload")
            } catch (e: TasksBackup.BackupException) {
                assertTrue(e.message!!.isNotEmpty())
            }
        }
    }
}
