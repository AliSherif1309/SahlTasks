package com.sahl.tasks

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class HabitSyncTest {
    @Test fun backupRoundTripsRemindersAndAcceptsLegacySingleTime() {
        val habit = Habit("h", "Read", prayerAnchor = "fajr", updatedAt = 1)
            .withReminderTimes(listOf(1200, 480, 900, 720, 600))
        val snapshot = Snapshot("local", 1, emptyList(), emptyList(), emptyList(), habits = listOf(habit))
        val backup = TasksBackup.export(snapshot)
        assertEquals(snapshot, TasksBackup.parse(backup))
        val legacy = JSONObject(backup)
        val record = legacy.getJSONArray("habits").getJSONObject(0)
        assertEquals(480, record.getInt("reminderTimeMin"))
        record.remove("extraReminderTimes")
        assertEquals(habit.copy(extraReminderTimes = emptyList()), TasksBackup.parse(legacy.toString()).habits.single())
    }

    @Test fun backupNormalizesUnsortedDuplicateAndExcessReminderTimes() {
        val raw = Habit("h", "Read", reminderTimeMin = 1200,
            extraReminderTimes = listOf(900, 480, 480, 600, 720, 0, -1, 1440), prayerAnchor = "fajr")
        val snapshot = Snapshot("local", 1, emptyList(), emptyList(), emptyList(), habits = listOf(raw))
        val restored = TasksBackup.parse(TasksBackup.export(snapshot)).habits.single()
        assertEquals(listOf(0, 480, 600, 720, 900), restored.reminderTimes())
        assertEquals(0, restored.reminderTimeMin)
        assertEquals(listOf(480, 600, 720, 900), restored.extraReminderTimes)
        assertEquals("fajr", restored.prayerAnchor)
        val legacy = JSONObject(TasksBackup.export(snapshot))
        legacy.getJSONArray("habits").getJSONObject(0).remove("extraReminderTimes")
        assertEquals(listOf(0), TasksBackup.parse(legacy.toString()).habits.single().reminderTimes())
    }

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
