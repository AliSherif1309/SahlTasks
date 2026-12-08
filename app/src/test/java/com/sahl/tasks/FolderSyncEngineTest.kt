package com.sahl.tasks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderSyncEngineTest {

    private fun list(id: String, name: String, upd: Long, del: Long = 0) =
        TaskList(id = id, name = name, updatedAt = upd, deletedAt = del)

    private fun task(id: String, title: String, upd: Long, del: Long = 0, listId: String? = null) =
        Task(id = id, listId = listId, title = title, updatedAt = upd, deletedAt = del)

    private fun item(id: String, taskId: String, text: String, done: Boolean, upd: Long, del: Long = 0, order: Long = 0) =
        ChecklistItem(id = id, taskId = taskId, text = text, isDone = done, sortOrder = order, updatedAt = upd, deletedAt = del)

    @Test
    fun twoDeviceConcurrentEditsToDifferentTasksAndSameTaskChecklistMergeWithoutLoss() {
        val sharedTask = task("t-shared", "Weekly groceries", upd = 100)
        val devA = Snapshot(
            deviceId = "devA", exportedAt = 200,
            lists = listOf(list("l1", "Home", upd = 100)),
            tasks = listOf(sharedTask, task("t-a", "Only on A", upd = 150, listId = "l1")),
            checklistItems = listOf(
                item("c1", "t-shared", "Milk", done = true, upd = 180, order = 0),
                item("c2", "t-shared", "Bread", done = false, upd = 110, order = 1),
            ),
        )
        val devB = Snapshot(
            deviceId = "devB", exportedAt = 210,
            lists = listOf(list("l1", "Home", upd = 100), list("l2", "Work", upd = 160)),
            tasks = listOf(sharedTask, task("t-b", "Only on B", upd = 170, listId = "l2")),
            checklistItems = listOf(
                item("c1", "t-shared", "Milk", done = false, upd = 105, order = 0),
                item("c2", "t-shared", "Whole wheat bread", done = true, upd = 190, order = 1),
                item("c3", "t-shared", "Dates", done = false, upd = 195, order = 2),
            ),
        )

        val mergedA = FolderSyncEngine.merge(devA, listOf(devB), now = 300)
        val mergedB = FolderSyncEngine.merge(devB, listOf(devA), now = 300)

        assertTrue(mergedA.changed)
        assertTrue(mergedB.changed)
        assertEquals(mergedA.merged.lists, mergedB.merged.lists)
        assertEquals(mergedA.merged.tasks, mergedB.merged.tasks)
        assertEquals(mergedA.merged.checklistItems, mergedB.merged.checklistItems)

        assertEquals(setOf("l1", "l2"), mergedA.merged.lists.map { it.id }.toSet())
        assertEquals(setOf("t-shared", "t-a", "t-b"), mergedA.merged.tasks.map { it.id }.toSet())
        val itemsById = mergedA.merged.checklistItems.associateBy { it.id }
        assertEquals(3, itemsById.size)
        assertTrue(itemsById["c1"]!!.isDone) // A's newer edit (180 > 105)
        assertEquals("Whole wheat bread", itemsById["c2"]!!.text) // B's newer edit (190 > 110)
        assertTrue(itemsById["c2"]!!.isDone)
        assertEquals("Dates", itemsById["c3"]!!.text) // Added on B
    }

    @Test
    fun threeDeviceConcurrentEditsAreOrderIndependent() {
        val d1 = Snapshot("dev1", 100, listOf(list("l1", "Personal", 10)),
            listOf(task("t1", "Plan trip", 50), task("t2", "Book flights", 60)),
            listOf(item("i1", "t1", "Passport", true, 80)))
        val d2 = Snapshot("dev2", 110, listOf(list("l1", "Personal", 10)),
            listOf(task("t1", "Plan Ramadan trip", 90), task("t3", "Pack bag", 70)),
            listOf(item("i2", "t1", "Charger", false, 85)))
        val d3 = Snapshot("dev3", 120, listOf(list("l1", "Personal", 10), list("l2", "Family", 95)),
            listOf(task("t1", "Plan trip", 40), task("t4", "Call mom", 100)),
            listOf(item("i3", "t1", "Prayer mat", true, 99)))

        val r123 = FolderSyncEngine.merge(d1, listOf(d2, d3), now = 500).merged
        val r132 = FolderSyncEngine.merge(d1, listOf(d3, d2), now = 500).merged
        val r231 = FolderSyncEngine.merge(d2, listOf(d3, d1), now = 500).merged

        assertEquals(r123.lists, r132.lists)
        assertEquals(r123.tasks, r132.tasks)
        assertEquals(r123.checklistItems, r132.checklistItems)
        assertEquals(r123.tasks, r231.tasks)
        assertEquals(r123.checklistItems, r231.checklistItems)

        assertEquals("Plan Ramadan trip", r123.tasks.first { it.id == "t1" }.title)
        assertEquals(setOf("i1", "i2", "i3"), r123.checklistItems.map { it.id }.toSet())
    }

    @Test
    fun lwwTimestampAndDeterministicDeviceIdTieBreaker() {
        val devA = Snapshot("devA", 200, emptyList(), listOf(task("t1", "From A", upd = 500)), emptyList())
        val devZ = Snapshot("devZ", 200, emptyList(), listOf(task("t1", "From Z", upd = 500)), emptyList())

        val fromA = FolderSyncEngine.merge(devA, listOf(devZ), now = 600).merged
        val fromZ = FolderSyncEngine.merge(devZ, listOf(devA), now = 600).merged

        // Same updatedAt (500): lexicographically higher deviceId ("devZ" > "devA") wins deterministically
        assertEquals("From Z", fromA.tasks.single().title)
        assertEquals("From Z", fromZ.tasks.single().title)
    }

    @Test
    fun tombstoneDeletionsPropagateAndDoNotResurrect() {
        val devA = Snapshot("devA", 300, emptyList(),
            listOf(task("t1", "Old title", upd = 100)),
            listOf(item("c1", "t1", "Step 1", false, upd = 100)))
        val devB = Snapshot("devB", 310, emptyList(),
            listOf(task("t1", "Old title", upd = 250, del = 250)),
            listOf(item("c1", "t1", "Step 1", false, upd = 250, del = 250)))

        val merged = FolderSyncEngine.merge(devA, listOf(devB), now = 400)
        assertEquals(250L, merged.merged.tasks.single().deletedAt)
        assertEquals(250L, merged.merged.checklistItems.single().deletedAt)

        // A third stale device still holding upd=150 must NOT resurrect the deleted task
        val staleC = Snapshot("devC", 320, emptyList(),
            listOf(task("t1", "Stale edit", upd = 150, del = 0)), emptyList())
        val mergedAgain = FolderSyncEngine.merge(merged.merged, listOf(staleC), now = 500)
        assertEquals(250L, mergedAgain.merged.tasks.single().deletedAt)
        assertFalse(mergedAgain.changed)
    }

    @Test
    fun malformedAndForeignFilesAreSkippedSafely() {
        assertNull(FolderSyncEngine.parseOrNull("{truncated json"))
        assertNull(FolderSyncEngine.parseOrNull(""))
        assertNull(FolderSyncEngine.parseOrNull("""{"schemaVersion":1,"appId":"com.other.app","lists":[],"tasks":[],"checklistItems":[]}"""))
        assertNull(FolderSyncEngine.parseOrNull("""{"schemaVersion":99,"appId":"com.sahl.tasks","lists":[],"tasks":[],"checklistItems":[]}"""))

        val valid = Snapshot("devB", 200, emptyList(), listOf(task("t1", "Valid task", 150)), emptyList())
        val rawFiles = listOf("{broken", FolderSyncEngine.toJson(valid), "not json at all")
        val parsedRemotes = rawFiles.mapNotNull { FolderSyncEngine.parseOrNull(it) }
        assertEquals(1, parsedRemotes.size)

        val local = Snapshot("devA", 100, emptyList(), emptyList(), emptyList())
        val res = FolderSyncEngine.merge(local, parsedRemotes, now = 300)
        assertEquals(1, res.merged.tasks.size)
        assertEquals("Valid task", res.merged.tasks.single().title)
    }

    @Test
    fun fileNameMatching() {
        assertEquals("abc123", FolderSyncEngine.deviceIdFromFileName("sahl_tasks_abc123.json"))
        assertEquals("sahl_tasks_abc123.json", FolderSyncEngine.fileNameFor("abc123"))
        assertNull(FolderSyncEngine.deviceIdFromFileName("other.json"))
        assertNull(FolderSyncEngine.deviceIdFromFileName("sahl_tasks_abc123.json.tmp"))
        assertNotNull(FolderSyncEngine.deviceIdFromFileName("sahl_tasks_dev_1-a.json"))
    }
}
