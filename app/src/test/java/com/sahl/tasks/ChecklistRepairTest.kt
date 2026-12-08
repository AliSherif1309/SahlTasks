package com.sahl.tasks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChecklistRepairTest {
    @Test
    fun repairsVersionTwoChecklistsInPlaceAndIsIdempotentAcrossDevices() {
        val app = RuntimeEnvironment.getApplication()
        val legacyItems = listOf(
            ChecklistItem("before", "open", "Before", false, 3, 100),
            ChecklistItem("open-row", "open", "الرحلة نفسها 3600 ▪ خط eSim ▫ Pack", false, 5, 101),
            ChecklistItem("after", "open", "After", false, 5, 102),
            ChecklistItem("done-row", "done", "طبخ للأطباق ▪ مراية ▪ خاتم هبة ▫ Drill", true, 0, 103),
            ChecklistItem("deleted", "open", "Deleted ▪ label", false, 2, 104, deletedAt = 104),
            ChecklistItem("unaffected", "other", "Other", true, 8, 105),
        )
        val repairStamps = mutableListOf<Long>()
        fun migrateLegacyCopy(deviceId: String): Snapshot {
            TaskDb(app).use { db ->
                legacyItems.forEach { db.upsert(it) }
                db.writableDatabase.version = 2
            }
            return TaskDb(app) { repairStamps.add(it) }.use { db ->
                val open = db.checklist("open")
                val done = db.checklist("done")
                assertEquals(listOf("Before" to false, "الرحلة نفسها 3600" to false,
                    "خط eSim" to true, "Pack" to false, "After" to false), open.map { it.text to it.isDone })
                assertEquals(listOf("طبخ للأطباق" to true, "مراية" to true, "خاتم هبة" to true, "Drill" to false),
                    done.map { it.text to it.isDone })
                assertEquals(listOf(0L, 1L, 2L, 3L, 4L), open.map { it.sortOrder })
                assertEquals(listOf(0L, 1L, 2L, 3L), done.map { it.sortOrder })
                assertEquals("open-row", open[1].id)
                assertEquals("done-row", done.first().id)
                assertTrue((open + done).all { it.updatedAt > 105 })
                assertEquals(listOf(legacyItems[4], legacyItems[5]),
                    db.allItems().filter { it.id == "deleted" || it.id == "unaffected" })
                db.snapshot(deviceId, 200).also { db.writableDatabase.version = 2 }
            }
        }

        val first = migrateLegacyCopy("first")
        TaskDb(app) { repairStamps.add(it) }.use { db ->
            assertEquals(first.checklistItems, db.allItems())
            assertEquals(TaskDb.VERSION, db.writableDatabase.version)
        }
        assertEquals(1, repairStamps.size)

        app.deleteDatabase(TaskDb.NAME)
        val second = migrateLegacyCopy("second")
        assertEquals(first.checklistItems.map { it.id }.toSet(), second.checklistItems.map { it.id }.toSet())
        val stale = first.copy(deviceId = "stale", checklistItems = legacyItems)
        val merged = FolderSyncEngine.merge(first, listOf(stale, second)).merged
        assertEquals(first.checklistItems.sortedBy { it.id }.map { it.copy(updatedAt = 0) },
            merged.checklistItems.map { it.copy(updatedAt = 0) })
    }
}
