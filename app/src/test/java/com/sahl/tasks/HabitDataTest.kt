package com.sahl.tasks

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HabitDataTest {
    @Test fun upgradeAndRoundTrip() {
        val app = RuntimeEnvironment.getApplication()
        app.deleteDatabase(TaskDb.NAME)
        TaskDb(app).use { db ->
            db.upsert(Task("t", title = "Task", updatedAt = 1))
            db.upsert(ChecklistItem("i", "t", "Item", updatedAt = 1))
            db.writableDatabase.execSQL("DROP TABLE habit_logs")
            db.writableDatabase.execSQL("DROP TABLE habits")
            db.writableDatabase.version = 2
        }
        TaskDb(app) {}.use { db ->
            assertEquals("Task", db.task("t")?.title)
            assertEquals("Item", db.checklist("t").single().text)
            val habit = Habit("h", "Water", goalType = HabitGoal.COUNT, targetCount = 4, updatedAt = 2)
                .withReminderTimes(listOf(480, 720, 1200))
            val log = HabitLog("h", 20000, 3, "note", 3)
            db.applyAll(emptyList(), emptyList(), emptyList(), listOf(habit), listOf(log))
            assertEquals(habit, db.habits().single())
            assertEquals(log, db.habitLogs("h", 20000, 20000).single())
            assertEquals(TaskDb.VERSION, db.writableDatabase.version)
        }
    }
}
