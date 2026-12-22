package com.sahl.tasks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class CloudSyncEngineTest {

    @Test
    fun habitLogKeyFormatAndParsing() {
        val day = LocalDate.of(2026, 12, 22).toEpochDay()
        val habitUuid = "550e8400-e29b-41d4-a716-446655440000"
        val docId = CloudSyncEngine.habitLogDocId(habitUuid, day)
        assertEquals("550e8400-e29b-41d4-a716-446655440000_2026-12-22", docId)

        val parsed = CloudSyncEngine.parseHabitLogDocId(docId)
        assertEquals(habitUuid to day, parsed)

        // Handles habit IDs containing underscores
        val withUnderscore = "habit_morning_walk_2026-12-22"
        assertEquals("habit_morning_walk" to day, CloudSyncEngine.parseHabitLogDocId(withUnderscore))

        // Rejects malformed keys
        assertNull(CloudSyncEngine.parseHabitLogDocId("no_date_here"))
        assertNull(CloudSyncEngine.parseHabitLogDocId("_2026-12-22"))
        assertNull(CloudSyncEngine.parseHabitLogDocId("h1_20500"))
        assertNull(CloudSyncEngine.parseHabitLogDocId("h1_2026-13-45"))
    }

    @Test
    fun taskFirestoreSchemaMappingAndIdMapping() {
        val workList = TaskList(id = "list-work", name = "Work", updatedAt = 100L)
        val dueDay = LocalDate.of(2026, 12, 25).toEpochDay()
        val task = Task(
            id = "task-uuid-1",
            listId = "list-work",
            title = "Prepare release",
            notes = "Verify checksums",
            dueDateEpochDay = dueDay,
            dueTimeMin = 9 * 60 + 30,
            priority = 3,
            isCompleted = true,
            completedAt = 5_000L,
            recurrenceRule = "WEEKLY:1:MON,THU",
            updatedAt = 6_000L,
            deletedAt = 0L,
        )

        val map = CloudSyncEngine.taskToFirestoreMap(task, mapOf("list-work" to "Work"))
        assertEquals("task-uuid-1", map["id"])
        assertEquals("Prepare release", map["title"])
        assertEquals("Verify checksums", map["notes"])
        assertEquals("2026-12-25", map["dueDate"])
        assertEquals("09:30", map["dueTime"])
        assertEquals(3, map["priority"])
        assertEquals(true, map["completed"])
        assertEquals(5_000L, map["completedAt"])
        assertEquals("WEEKLY:1:MON,THU", map["recurrence"])
        assertEquals("Work", map["category"])
        assertEquals(6_000L, map["updatedAt"])
        assertEquals(false, map["deleted"])

        val remote = CloudSyncEngine.parseRemoteTask("task-uuid-1", map)!!
        assertEquals("task-uuid-1", remote.id)
        assertEquals(dueDay, remote.dueDateEpochDay)
        assertEquals(570, remote.dueTimeMin)
        assertEquals(3, remote.priority)
        assertEquals("Work", remote.category)
        assertEquals("WEEKLY:1:MON,THU", remote.recurrence)
        assertFalse(remote.deleted)

        // Category from Web PWA auto-maps deterministically to a local TaskList
        val webOnlyMap = mapOf<String, Any?>(
            "id" to "web-task-1",
            "title" to "Buy dates",
            "notes" to "Ajwa",
            "dueDate" to "2026-12-26",
            "dueTime" to "18:05",
            "priority" to "high",
            "completed" to false,
            "completedAt" to null,
            "recurrence" to "daily",
            "category" to "Groceries",
            "updatedAt" to 9_000L,
            "deleted" to false,
        )
        val parsedWeb = CloudSyncEngine.parseRemoteTask("web-task-1", webOnlyMap)!!
        val plan = CloudSyncEngine.merge(
            localLists = listOf(workList),
            localTasks = emptyList(),
            localHabits = emptyList(),
            localHabitLogs = emptyList(),
            remoteTasks = listOf(parsedWeb),
            pushAllLocal = false,
        )
        assertEquals(1, plan.listsToSaveLocally.size)
        assertEquals("Groceries", plan.listsToSaveLocally.single().name)
        assertEquals(CloudSyncEngine.categoryListId("Groceries"), plan.listsToSaveLocally.single().id)
        val savedTask = plan.tasksToSaveLocally.single()
        assertEquals("web-task-1", savedTask.id)
        assertEquals(plan.listsToSaveLocally.single().id, savedTask.listId)
        assertEquals(LocalDate.of(2026, 12, 26).toEpochDay(), savedTask.dueDateEpochDay)
        assertEquals(18 * 60 + 5, savedTask.dueTimeMin)
        assertEquals(3, savedTask.priority)
        assertEquals("DAILY:1", savedTask.recurrenceRule)
    }

    @Test
    fun habitAndHabitLogFirestoreSchemaMapping() {
        val habit = Habit(
            id = "habit-uuid-1",
            name = "Morning Quran",
            frequencyType = HabitFrequency.WEEKDAYS,
            weekdaysCsv = "1,3,5",
            colorHex = "#E5BC54",
            reminderTimeMin = 6 * 60 + 15,
            isArchived = false,
            updatedAt = 2_000L,
            promptNoteOnCheckIn = true,
        )
        val hMap = CloudSyncEngine.habitToFirestoreMap(habit)
        assertEquals("habit-uuid-1", hMap["id"])
        assertEquals("Morning Quran", hMap["name"])
        assertEquals("weekdays", hMap["frequency"])
        assertEquals(listOf(1, 3, 5), hMap["targetDays"])
        assertEquals("06:15", hMap["reminderTime"])
        assertEquals("#E5BC54", hMap["color"])
        assertEquals(false, hMap["archived"])
        assertEquals(2_000L, hMap["updatedAt"])
        assertEquals(false, hMap["deleted"])

        val day = LocalDate.of(2026, 12, 22).toEpochDay()
        val log = HabitLog(
            habitId = "habit-uuid-1",
            epochDay = day,
            value = 1,
            note = "Surah Al-Kahf",
            updatedAt = 3_000L,
            deletedAt = 0L,
        )
        val lMap = CloudSyncEngine.habitLogToFirestoreMap(log, habit)
        assertEquals("habit-uuid-1", lMap["habitId"])
        assertEquals("2026-12-22", lMap["date"])
        assertEquals(true, lMap["completed"])
        assertEquals("Surah Al-Kahf", lMap["note"])
        assertEquals(3_000L, lMap["updatedAt"])
        assertEquals(false, lMap["deleted"])
    }

    @Test
    fun lastWriteWinsConflictResolutionPreservesAndroidMetadata() {
        val localTask = Task(
            id = "t1",
            title = "Old local title",
            notes = "Old notes",
            priority = 1,
            updatedAt = 1_000L,
            focusMinutes = 45,
            prayerAnchor = "fajr",
            isPinnedToTop = true,
            extraReminders = listOf(TaskReminder.BeforeDue(15)),
        )
        // Web PWA writes newer update with ONLY the shared 12 fields (omits focusMinutes, prayerAnchor, etc.)
        val remoteNewer = CloudSyncEngine.parseRemoteTask(
            "t1",
            mapOf(
                "id" to "t1",
                "title" to "Updated on Web",
                "notes" to "From browser",
                "dueDate" to "2026-12-30",
                "dueTime" to "14:00",
                "priority" to 3,
                "completed" to false,
                "completedAt" to null,
                "recurrence" to "",
                "category" to "",
                "updatedAt" to 2_000L,
                "deleted" to false,
            ),
        )!!

        val planRemoteWins = CloudSyncEngine.merge(
            localLists = emptyList(),
            localTasks = listOf(localTask),
            localHabits = emptyList(),
            localHabitLogs = emptyList(),
            remoteTasks = listOf(remoteNewer),
            pushAllLocal = true,
        )
        assertEquals(1, planRemoteWins.tasksToSaveLocally.size)
        assertTrue(planRemoteWins.tasksToPush.isEmpty())
        val merged = planRemoteWins.tasksToSaveLocally.single()
        assertEquals("Updated on Web", merged.title)
        assertEquals("From browser", merged.notes)
        assertEquals(3, merged.priority)
        assertEquals(2_000L, merged.updatedAt)
        // Preserved local Android-only fields!
        assertEquals(45, merged.focusMinutes)
        assertEquals("fajr", merged.prayerAnchor)
        assertTrue(merged.isPinnedToTop)
        assertEquals(listOf(TaskReminder.BeforeDue(15)), merged.extraReminders)

        // Now test local newer wins & queues push to Firestore
        val localNewer = merged.copy(title = "Edited back on Android", updatedAt = 3_000L)
        val planLocalWins = CloudSyncEngine.merge(
            localLists = emptyList(),
            localTasks = listOf(localNewer),
            localHabits = emptyList(),
            localHabitLogs = emptyList(),
            remoteTasks = listOf(remoteNewer),
            pushAllLocal = true,
        )
        assertTrue(planLocalWins.tasksToSaveLocally.isEmpty())
        assertEquals(1, planLocalWins.tasksToPush.size)
        assertEquals("Edited back on Android", planLocalWins.tasksToPush.single().second["title"])
        assertEquals(3_000L, planLocalWins.tasksToPush.single().second["updatedAt"])
    }

    @Test
    fun tombstoneDeletionPropagatesBothWaysAndWinsTimestampTies() {
        val localActive = Task(id = "t-del-remote", title = "Delete me on web", updatedAt = 1_000L)
        val remoteTombstone = CloudSyncEngine.RemoteTask(
            id = "t-del-remote",
            title = "Delete me on web",
            updatedAt = 1_000L, // exact timestamp tie -> tombstone must win
            deleted = true,
        )

        val localDeleted = Task(id = "t-del-local", title = "Deleted locally", updatedAt = 2_000L, deletedAt = 2_000L)
        val remoteStillAlive = CloudSyncEngine.RemoteTask(
            id = "t-del-local",
            title = "Deleted locally",
            updatedAt = 2_000L, // exact timestamp tie -> tombstone must win
            deleted = false,
        )

        val plan = CloudSyncEngine.merge(
            localLists = emptyList(),
            localTasks = listOf(localActive, localDeleted),
            localHabits = emptyList(),
            localHabitLogs = emptyList(),
            remoteTasks = listOf(remoteTombstone, remoteStillAlive),
            pushAllLocal = true,
        )
        val savedTombstone = plan.tasksToSaveLocally.single()
        assertEquals("t-del-remote", savedTombstone.id)
        assertTrue(savedTombstone.deletedAt > 0L)

        val pushedTombstone = plan.tasksToPush.single()
        assertEquals("t-del-local", pushedTombstone.first)
        assertEquals(true, pushedTombstone.second["deleted"])
    }

    @Test
    fun firstSignInMergeCombinesLocalAndRemoteWithoutDuplicatesOrDataLoss() {
        val day = LocalDate.of(2026, 12, 22).toEpochDay()
        val localTask = Task(id = "local-t", title = "Local offline task", updatedAt = 500L)
        val localHabit = Habit(id = "local-h", name = "Local habit", updatedAt = 500L)
        val localLog = HabitLog(habitId = "local-h", epochDay = day, value = 1, note = "Felt great", updatedAt = 501L)

        val remoteTask = CloudSyncEngine.RemoteTask(id = "web-t", title = "Web task", updatedAt = 600L)
        val remoteHabit = CloudSyncEngine.RemoteHabit(id = "web-h", name = "Web habit", updatedAt = 600L)
        val remoteLog = CloudSyncEngine.RemoteHabitLog(
            docId = CloudSyncEngine.habitLogDocId("web-h", day),
            habitId = "web-h",
            epochDay = day,
            completed = true,
            note = "Checked from laptop",
            updatedAt = 601L,
        )

        val plan = CloudSyncEngine.merge(
            localLists = emptyList(),
            localTasks = listOf(localTask),
            localHabits = listOf(localHabit),
            localHabitLogs = listOf(localLog),
            remoteTasks = listOf(remoteTask),
            remoteHabits = listOf(remoteHabit),
            remoteHabitLogs = listOf(remoteLog),
            pushAllLocal = true,
        )

        // Remote records pulled locally
        assertEquals(listOf("web-t"), plan.tasksToSaveLocally.map { it.id })
        assertEquals(listOf("web-h"), plan.habitsToSaveLocally.map { it.id })
        assertEquals(1, plan.habitLogsToSaveLocally.size)
        assertEquals("Checked from laptop", plan.habitLogsToSaveLocally.single().note)

        // Local records pushed to cloud (including check-in note)
        assertEquals(listOf("local-t"), plan.tasksToPush.map { it.first })
        assertEquals(listOf("local-h"), plan.habitsToPush.map { it.first })
        assertEquals(listOf("local-h_2026-12-22"), plan.habitLogsToPush.map { it.first })
        assertEquals("Felt great", plan.habitLogsToPush.single().second["note"])

        // Re-running merge when identical produces zero local writes and zero pushes (no echo loop)
        val echoedRemoteLocalTask = CloudSyncEngine.parseRemoteTask("local-t", plan.tasksToPush.single().second)!!
        val secondPass = CloudSyncEngine.merge(
            localLists = emptyList(),
            localTasks = listOf(localTask),
            localHabits = emptyList(),
            localHabitLogs = emptyList(),
            remoteTasks = listOf(echoedRemoteLocalTask),
            pushAllLocal = true,
        )
        assertFalse(secondPass.hasLocalChanges)
        assertFalse(secondPass.hasRemotePushes)
    }
}
