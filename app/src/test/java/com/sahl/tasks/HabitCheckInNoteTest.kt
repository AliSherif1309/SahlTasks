package com.sahl.tasks

import android.content.Context
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HabitCheckInNoteTest {

    private fun descendants(root: View): List<View> {
        val out = mutableListOf<View>()
        fun walk(v: View) {
            out += v
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
        }
        walk(root)
        return out
    }

    private fun drainDb(repo: TaskRepo) {
        val latch = java.util.concurrent.CountDownLatch(1)
        repo.io({ }, { latch.countDown() })
        val deadline = System.currentTimeMillis() + 5_000L
        while (latch.count > 0 && System.currentTimeMillis() < deadline) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(10)
        }
        ShadowLooper.idleMainLooper()
        assertEquals("Timed out waiting for DB executor", 0L, latch.count)
    }

    @Test
    fun migrationFromVersion8PreservesHabitsAndLogsAndDefaultsPromptFlag() {
        val app = RuntimeEnvironment.getApplication()
        app.deleteDatabase(TaskDb.NAME)
        app.openOrCreateDatabase(TaskDb.NAME, Context.MODE_PRIVATE, null).use { db ->
            db.execSQL("""CREATE TABLE lists (
                id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, color_hex TEXT NOT NULL DEFAULT '#1E8A70',
                sort_order INTEGER NOT NULL DEFAULT 0, updated_at INTEGER NOT NULL DEFAULT 0, deleted_at INTEGER NOT NULL DEFAULT 0
            )""")
            db.execSQL("""CREATE TABLE tasks (
                id TEXT PRIMARY KEY NOT NULL, list_id TEXT, title TEXT NOT NULL, notes TEXT NOT NULL DEFAULT '',
                due_date_epoch_day INTEGER, due_time_min INTEGER, priority INTEGER NOT NULL DEFAULT 0,
                is_completed INTEGER NOT NULL DEFAULT 0, completed_at INTEGER NOT NULL DEFAULT 0,
                sort_order INTEGER NOT NULL DEFAULT 0, tags_csv TEXT NOT NULL DEFAULT '',
                created_at INTEGER NOT NULL DEFAULT 0, updated_at INTEGER NOT NULL DEFAULT 0,
                deleted_at INTEGER NOT NULL DEFAULT 0, trashed_at INTEGER NOT NULL DEFAULT 0,
                reminder_offset_min INTEGER NOT NULL DEFAULT -1, recurrence_rule TEXT NOT NULL DEFAULT '',
                prayer_anchor TEXT NOT NULL DEFAULT '', extra_reminders_json TEXT NOT NULL DEFAULT '[]',
                is_pinned_notification INTEGER NOT NULL DEFAULT 0, constant_alert_interval_min INTEGER NOT NULL DEFAULT 0,
                is_pinned_to_top INTEGER NOT NULL DEFAULT 0, focus_minutes INTEGER NOT NULL DEFAULT 0
            )""")
            db.execSQL("""CREATE TABLE checklist_items (
                id TEXT PRIMARY KEY NOT NULL, task_id TEXT NOT NULL, text TEXT NOT NULL DEFAULT '',
                is_done INTEGER NOT NULL DEFAULT 0, sort_order INTEGER NOT NULL DEFAULT 0,
                updated_at INTEGER NOT NULL DEFAULT 0, deleted_at INTEGER NOT NULL DEFAULT 0
            )""")
            db.execSQL("""CREATE TABLE focus_sessions (
                id TEXT PRIMARY KEY NOT NULL, epoch_day INTEGER NOT NULL DEFAULT 0, minutes INTEGER NOT NULL DEFAULT 0
            )""")
            db.execSQL("""CREATE TABLE task_templates (
                id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, title TEXT NOT NULL, notes TEXT NOT NULL DEFAULT '',
                priority INTEGER NOT NULL DEFAULT 0, list_id TEXT, subtasks_json TEXT NOT NULL DEFAULT '[]',
                default_reminder_offset_min INTEGER NOT NULL DEFAULT -1, created_at INTEGER NOT NULL DEFAULT 0
            )""")
            db.execSQL("""CREATE TABLE habits (
                id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, notes TEXT NOT NULL,
                frequency_type TEXT NOT NULL, weekdays_csv TEXT NOT NULL, weekly_target INTEGER NOT NULL,
                goal_type TEXT NOT NULL, target_count INTEGER NOT NULL, unit_label TEXT NOT NULL, color_hex TEXT NOT NULL,
                reminder_time_min INTEGER, prayer_anchor TEXT NOT NULL, is_archived INTEGER NOT NULL,
                sort_order INTEGER NOT NULL, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, deleted_at INTEGER NOT NULL,
                extra_reminder_times_json TEXT NOT NULL DEFAULT '[]'
            )""")
            db.execSQL("""CREATE TABLE habit_logs (
                id TEXT PRIMARY KEY NOT NULL, habit_id TEXT NOT NULL, epoch_day INTEGER NOT NULL,
                value INTEGER NOT NULL, note TEXT NOT NULL, updated_at INTEGER NOT NULL, deleted_at INTEGER NOT NULL
            )""")
            db.execSQL("""INSERT INTO habits VALUES (
                'h1', 'Walk', 'General description', 'DAILY', '', 1, 'CHECK', 1, '', '#0D9488',
                480, '', 0, 0, 1000, 1000, 0, '[]'
            )""")
            db.execSQL("""INSERT INTO habit_logs VALUES (
                'h1_20500', 'h1', 20500, 1, 'Sunny morning', 1001, 0
            )""")
            db.version = 8
        }

        TaskDb(app).use { db ->
            assertEquals(TaskDb.VERSION, db.writableDatabase.version)
            val habit = db.habits().single()
            assertEquals("Walk", habit.name)
            assertEquals("General description", habit.notes)
            assertFalse(habit.promptNoteOnCheckIn)

            val log = db.habitLogs("h1", 20500, 20500).single()
            assertEquals(1, log.value)
            assertEquals("Sunny morning", log.note)

            db.upsert(habit.copy(promptNoteOnCheckIn = true, updatedAt = 2000))
            assertTrue(db.habits().single().promptNoteOnCheckIn)
        }
    }

    @Test
    fun saveEditClearPerDayNotesPreservesValueStreaksAndHabitDescription() {
        val app = RuntimeEnvironment.getApplication()
        app.deleteDatabase(TaskDb.NAME)
        val today = LocalDate.of(2026, 12, 18)
        val day1 = today.minusDays(1).toEpochDay()
        val day2 = today.toEpochDay()

        TaskDb(app).use { db ->
            val habit = Habit(
                id = "h-read",
                name = "Read",
                notes = "Before bed",
                goalType = HabitGoal.COUNT,
                targetCount = 2,
                createdAt = 1L,
                updatedAt = 1L,
            )
            db.upsert(habit)
            db.upsert(HabitLog(habit.id, day1, value = 2, note = "", updatedAt = 10L))
            db.upsert(HabitLog(habit.id, day2, value = 2, note = "", updatedAt = 11L))

            val beforeStats = HabitEngine.stats(habit, db.habitLogs(habit.id), today)
            assertEquals(2, beforeStats.currentStreak)
            assertEquals(2, beforeStats.totalCompletions)

            // Save note on day2 only
            val saved = db.updateHabitLogNote(habit.id, day2, "  Chapter 4 finished  ", 20L)
            assertNotNull(saved)
            assertEquals("Chapter 4 finished", saved!!.note)
            assertEquals(2, saved.value)
            assertEquals("", db.habitLogs(habit.id, day1, day1).single().note)

            // Edit note on day2
            val edited = db.updateHabitLogNote(habit.id, day2, "Chapter 4 and 5", 30L)
            assertEquals("Chapter 4 and 5", edited!!.note)
            assertEquals(2, edited.value)

            // Clear note on day2 with null or blank
            val cleared = db.updateHabitLogNote(habit.id, day2, null, 40L)
            assertEquals("", cleared!!.note)
            assertEquals(2, cleared.value)

            // Habit general description and stats remain untouched
            assertEquals("Before bed", db.habits().single().notes)
            val afterStats = HabitEngine.stats(habit, db.habitLogs(habit.id), today)
            assertEquals(beforeStats, afterStats)
        }
    }

    @Test
    fun backupAndSyncRoundTripPromptFlagAndNoteWithLegacyDefaults() {
        val habit = Habit(
            id = "h-note",
            name = "Journal",
            notes = "Evening reflection",
            promptNoteOnCheckIn = true,
            updatedAt = 10L,
        )
        val log = HabitLog("h-note", 20500L, value = 1, note = "Great progress today", updatedAt = 11L)
        val snap = Snapshot(
            deviceId = "devA",
            exportedAt = 100L,
            lists = emptyList(),
            tasks = emptyList(),
            checklistItems = emptyList(),
            habits = listOf(habit),
            habitLogs = listOf(log),
        )

        val json = TasksBackup.export(snap)
        val parsed = TasksBackup.parse(json)
        assertEquals(snap, parsed)
        assertTrue(parsed.habits.single().promptNoteOnCheckIn)
        assertEquals("Great progress today", parsed.habitLogs.single().note)

        // Legacy backup without promptNoteOnCheckIn and with null/missing note
        val legacyObj = JSONObject(json)
        legacyObj.getJSONArray("habits").getJSONObject(0).remove("promptNoteOnCheckIn")
        legacyObj.getJSONArray("habitLogs").getJSONObject(0).put("note", JSONObject.NULL)
        val legacyParsed = TasksBackup.parse(legacyObj.toString())
        assertFalse(legacyParsed.habits.single().promptNoteOnCheckIn)
        assertEquals("", legacyParsed.habitLogs.single().note)

        legacyObj.getJSONArray("habitLogs").getJSONObject(0).remove("note")
        assertEquals("", TasksBackup.parse(legacyObj.toString()).habitLogs.single().note)
    }

    @Test
    fun habitsViewShowsSnackbarOrAutoPromptsAndDisplaysNoteIndicator() {
        val app = RuntimeEnvironment.getApplication()
        app.deleteDatabase(TaskDb.NAME)
        val repo = TaskRepo.get(app)
        val today = Fmt.today()
        val normalHabit = Habit(Ids.uuid(), "Stretch", sortOrder = 0L, promptNoteOnCheckIn = false, updatedAt = 1L)
        val promptHabit = Habit(Ids.uuid(), "Journal", sortOrder = 1L, promptNoteOnCheckIn = true, updatedAt = 2L)
        val notedHabit = Habit(Ids.uuid(), "Walk", sortOrder = 2L, promptNoteOnCheckIn = false, updatedAt = 3L)
        repo.db.upsert(normalHabit)
        repo.db.upsert(promptHabit)
        repo.db.upsert(notedHabit)
        repo.db.upsert(HabitLog(notedHabit.id, today, value = 1, note = "30 mins in the park", updatedAt = 4L))

        val ctrl = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = ctrl.get()
        // Switch to Habits tab
        descendants(activity.window.decorView)
            .filterIsInstance<TextView>()
            .first { it.text.toString() == activity.getString(R.string.habit_tab) }
            .performClick()
        drainDb(repo)

        val habitsView = descendants(activity.window.decorView).filterIsInstance<HabitsView>().single()
        // Noted habit displays the note indicator
        val indicator = descendants(habitsView).single { it.tag == "habit_note_indicator" }
        assertTrue(descendants(indicator).filterIsInstance<TextView>().any { it.text.toString() == "30 mins in the park" })

        // Ticking normalHabit done shows banner with Add note action
        val doneButtons = descendants(habitsView).filter { it.contentDescription?.toString() == activity.getString(R.string.habit_done) }
        assertEquals(2, doneButtons.size)
        doneButtons[0].performClick()
        drainDb(repo)

        val banner = descendants(habitsView).single { it.tag == "habit_checkin_banner" }
        assertEquals(View.VISIBLE, banner.visibility)
        val bannerAction = descendants(banner).filterIsInstance<TextView>().single { it.tag == "habit_checkin_banner_action" }
        assertEquals(activity.getString(R.string.habit_note_add), bannerAction.text.toString())

        // Ticking promptHabit done automatically opens quick-note dialog with Skip and Save
        val remainingDone = descendants(habitsView).single { it.contentDescription?.toString() == activity.getString(R.string.habit_done) }
        remainingDone.performClick()
        drainDb(repo)

        val latestDialog = ShadowDialog.getLatestDialog()
        assertNotNull(latestDialog)
        assertTrue(latestDialog.isShowing)
        val dialogRoot = latestDialog.window!!.decorView
        val input = descendants(dialogRoot).filterIsInstance<EditText>().single { it.tag == "habit_note_input" }
        assertTrue(descendants(dialogRoot).filterIsInstance<TextView>().any { it.text.toString() == activity.getString(R.string.habit_note_skip) })
        input.setText("Wrote 3 gratitude items")
        descendants(dialogRoot).filterIsInstance<TextView>().single { it.text.toString() == activity.getString(R.string.save) }.performClick()
        drainDb(repo)

        val savedLog = repo.db.habitLogs(promptHabit.id, today, today).single()
        assertEquals(1, savedLog.value)
        assertEquals("Wrote 3 gratitude items", savedLog.note)
    }

    @Test
    fun habitDetailShowsNotesHistoryAndTogglesPromptSetting() {
        val app = RuntimeEnvironment.getApplication()
        app.deleteDatabase(TaskDb.NAME)
        val repo = TaskRepo.get(app)
        val today = Fmt.today()
        val id = Ids.uuid()
        repo.db.upsert(Habit(id, "Meditation", promptNoteOnCheckIn = false, updatedAt = 1L))
        repo.db.upsert(HabitLog(id, today, value = 1, note = "Calm 10 min session", updatedAt = 2L))

        val intent = Intent(app, HabitDetailActivity::class.java).putExtra(HabitDetailActivity.EXTRA_HABIT_ID, id)
        val ctrl = Robolectric.buildActivity(HabitDetailActivity::class.java, intent).setup()
        drainDb(repo)

        val activity = ctrl.get()
        val root = activity.window.decorView
        val notesCard = descendants(root).single { it.tag == "hd_notes_history_card" }
        assertTrue(descendants(notesCard).filterIsInstance<TextView>().any { it.text.toString() == "Calm 10 min session" })

        // Open editor and toggle Ask for note on check-in
        descendants(root).single { it.contentDescription?.toString() == activity.getString(R.string.hd_edit) }.performClick()
        val toggleContainer = descendants(root).single { it.tag == "habit_prompt_note_toggle" } as ViewGroup
        toggleContainer.getChildAt(0).performClick()
        descendants(root).filterIsInstance<TextView>().single { it.text.toString() == activity.getString(R.string.hd_save) }.performClick()
        drainDb(repo)

        assertTrue(repo.db.habits().single { it.id == id }.promptNoteOnCheckIn)
    }
}
