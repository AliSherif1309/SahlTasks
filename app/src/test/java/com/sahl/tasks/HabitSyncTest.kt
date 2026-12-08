package com.sahl.tasks

import org.junit.Assert.*
import org.junit.Test

class HabitSyncTest {
    @Test fun mergeTombstonesAndBackups() {
        val h = Habit("h", "Read", updatedAt = 1)
        val log = HabitLog("h", 10, 1, updatedAt = 1)
        val local = Snapshot("a", 1, emptyList(), emptyList(), emptyList(), habits = listOf(h), habitLogs = listOf(log))
        val remote = local.copy(deviceId = "b", habits = listOf(h.copy(name = "New", updatedAt = 2)),
            habitLogs = listOf(log.copy(updatedAt = 3, deletedAt = 3)))
        val merged = FolderSyncEngine.merge(local, listOf(remote)).merged
        assertEquals("New", merged.habits.single().name)
        assertEquals(3L, merged.habitLogs.single().deletedAt)
        assertEquals(merged, TasksBackup.parse(TasksBackup.export(merged)))
        val legacy = """{"schemaVersion":2,"appId":"com.sahl.tasks","lists":[],"tasks":[],"checklistItems":[]}"""
        assertTrue(TasksBackup.parse(legacy).habits.isEmpty())
        val plan = TasksBackup.restorePlan(TasksBackup.parse(legacy), local, 9)
        assertEquals(9L, plan.habits.single().deletedAt)
        assertEquals(9L, plan.habitLogs.single().deletedAt)
    }
}
