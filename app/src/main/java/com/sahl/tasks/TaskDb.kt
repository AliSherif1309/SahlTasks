package com.sahl.tasks

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONArray
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Pure [SQLiteOpenHelper] store (`sahl_tasks.db`, WAL). UUID primary keys and sync metadata
 * (`updated_at`, `deleted_at` tombstones) on every table. Checklists are unlimited per task.
 *
 * All methods are synchronous and must run on [TaskRepo]'s single background thread.
 */
class TaskDb(
    context: Context,
    private val onChecklistRepair: (Long) -> Unit = { stamp -> TaskRepo.get(context).onChecklistRepair(stamp) },
) : SQLiteOpenHelper(context, NAME, null, VERSION) {
    companion object {
        const val NAME = "sahl_tasks.db"
        const val VERSION = 11
        private val PHASE_TWO_COLUMNS = listOf(
            "reminder_offset_min INTEGER NOT NULL DEFAULT -1",
            "recurrence_rule TEXT NOT NULL DEFAULT ''",
            "prayer_anchor TEXT NOT NULL DEFAULT ''",
        )
    }

    init { setWriteAheadLoggingEnabled(true) }

    private var checklistRepairStamp: Long? = null

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(false) // tombstones + out-of-order sync arrivals; integrity is logical
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE lists (
                id TEXT PRIMARY KEY NOT NULL,
                name TEXT NOT NULL,
                color_hex TEXT NOT NULL DEFAULT '$DEFAULT_LIST_COLOR',
                sort_order INTEGER NOT NULL DEFAULT 0,
                updated_at INTEGER NOT NULL DEFAULT 0,
                deleted_at INTEGER NOT NULL DEFAULT 0)"""
        )
        db.execSQL(
            """CREATE TABLE tasks (
                id TEXT PRIMARY KEY NOT NULL,
                list_id TEXT,
                title TEXT NOT NULL,
                notes TEXT NOT NULL DEFAULT '',
                due_date_epoch_day INTEGER,
                due_time_min INTEGER,
                priority INTEGER NOT NULL DEFAULT 0 CHECK (priority BETWEEN 0 AND 3),
                is_completed INTEGER NOT NULL DEFAULT 0,
                completed_at INTEGER NOT NULL DEFAULT 0,
                sort_order INTEGER NOT NULL DEFAULT 0,
                tags_csv TEXT NOT NULL DEFAULT '',
                created_at INTEGER NOT NULL DEFAULT 0,
                updated_at INTEGER NOT NULL DEFAULT 0,
                deleted_at INTEGER NOT NULL DEFAULT 0,
                trashed_at INTEGER NOT NULL DEFAULT 0)"""
        )
        db.execSQL(
            """CREATE TABLE checklist_items (
                id TEXT PRIMARY KEY NOT NULL,
                task_id TEXT NOT NULL,
                text TEXT NOT NULL DEFAULT '',
                is_done INTEGER NOT NULL DEFAULT 0,
                sort_order INTEGER NOT NULL DEFAULT 0,
                updated_at INTEGER NOT NULL DEFAULT 0,
                deleted_at INTEGER NOT NULL DEFAULT 0)"""
        )
        addPhaseTwoColumns(db)
        createHabitTables(db)
        addHabitReminderColumn(db)
        addHabitCheckInNoteSchema(db)
        addNotificationColumns(db)
        addOrganizationSchema(db)
        addFocusSchema(db)
        addCloudSyncSchema(db)
        addTaskImageSchema(db)
        db.execSQL("CREATE INDEX idx_tasks_list ON tasks(list_id, deleted_at)")
        db.execSQL("CREATE INDEX idx_items_task ON checklist_items(task_id, deleted_at)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) addPhaseTwoColumns(db)
        if (oldVersion < 3) checklistRepairStamp = repairCollapsedChecklistItems(db)
        if (oldVersion < 4) createHabitTables(db)
        if (oldVersion < 5) addNotificationColumns(db)
        if (oldVersion < 6) addOrganizationSchema(db)
        if (oldVersion < 7) addHabitReminderColumn(db)
        if (oldVersion < 8) addFocusSchema(db)
        if (oldVersion < 9) addHabitCheckInNoteSchema(db)
        if (oldVersion < 10) addCloudSyncSchema(db)
        if (oldVersion < 11) addTaskImageSchema(db)
    }

    private fun addTaskImageSchema(db: SQLiteDatabase) = addTaskColumns(db, listOf(
        "image_paths_json TEXT NOT NULL DEFAULT '[]'",
    ))

    private fun addCloudSyncSchema(db: SQLiteDatabase) {
        addMissingColumns(db, "tasks", listOf(
            "sync_id TEXT NOT NULL DEFAULT ''",
            "deleted INTEGER NOT NULL DEFAULT 0",
        ))
        addMissingColumns(db, "habits", listOf(
            "sync_id TEXT NOT NULL DEFAULT ''",
            "deleted INTEGER NOT NULL DEFAULT 0",
        ))
        addMissingColumns(db, "habit_logs", listOf(
            "deleted INTEGER NOT NULL DEFAULT 0",
        ))
        db.execSQL("UPDATE tasks SET sync_id = id WHERE sync_id = ''")
        db.execSQL("UPDATE habits SET sync_id = id WHERE sync_id = ''")
        db.execSQL("UPDATE tasks SET deleted = CASE WHEN deleted_at > 0 THEN 1 ELSE 0 END")
        db.execSQL("UPDATE habits SET deleted = CASE WHEN deleted_at > 0 THEN 1 ELSE 0 END")
        db.execSQL("UPDATE habit_logs SET deleted = CASE WHEN deleted_at > 0 THEN 1 ELSE 0 END")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_tasks_sync_id ON tasks(sync_id)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_habits_sync_id ON habits(sync_id)")
    }

    private fun addFocusSchema(db: SQLiteDatabase) {
        addTaskColumns(db, listOf("focus_minutes INTEGER NOT NULL DEFAULT 0"))
        db.execSQL("CREATE TABLE IF NOT EXISTS focus_sessions (id TEXT PRIMARY KEY NOT NULL)")
        addMissingColumns(db, "focus_sessions", listOf(
            "epoch_day INTEGER NOT NULL DEFAULT 0", "minutes INTEGER NOT NULL DEFAULT 0",
        ))
    }

    private fun addOrganizationSchema(db: SQLiteDatabase) {
        addTaskColumns(db, listOf("is_pinned_to_top INTEGER NOT NULL DEFAULT 0"))
        db.execSQL("""CREATE TABLE IF NOT EXISTS task_templates (
            id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, title TEXT NOT NULL,
            notes TEXT NOT NULL DEFAULT '', priority INTEGER NOT NULL DEFAULT 0,
            list_id TEXT, subtasks_json TEXT NOT NULL DEFAULT '[]',
            default_reminder_offset_min INTEGER NOT NULL DEFAULT -1, created_at INTEGER NOT NULL DEFAULT 0
        )""")
    }

    private fun addNotificationColumns(db: SQLiteDatabase) = addTaskColumns(db, listOf(
        "extra_reminders_json TEXT NOT NULL DEFAULT '[]'",
        "is_pinned_notification INTEGER NOT NULL DEFAULT 0",
        "constant_alert_interval_min INTEGER NOT NULL DEFAULT 0",
    ))

    private fun addTaskColumns(db: SQLiteDatabase, columns: List<String>) = addMissingColumns(db, "tasks", columns)

    private fun addMissingColumns(db: SQLiteDatabase, table: String, columns: List<String>) {
        val existing = db.rawQuery("PRAGMA table_info($table)", null).use { cursor ->
            buildSet { while (cursor.moveToNext()) add(cursor.getString(1)) }
        }
        columns.filter { it.substringBefore(' ') !in existing }.forEach { db.execSQL("ALTER TABLE $table ADD COLUMN $it") }
    }

    private fun createHabitTables(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS habits (id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, notes TEXT NOT NULL,
            frequency_type TEXT NOT NULL, weekdays_csv TEXT NOT NULL, weekly_target INTEGER NOT NULL,
            goal_type TEXT NOT NULL, target_count INTEGER NOT NULL, unit_label TEXT NOT NULL, color_hex TEXT NOT NULL,
            reminder_time_min INTEGER, prayer_anchor TEXT NOT NULL, is_archived INTEGER NOT NULL,
            sort_order INTEGER NOT NULL, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, deleted_at INTEGER NOT NULL)""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS habit_logs (id TEXT PRIMARY KEY NOT NULL, habit_id TEXT NOT NULL,
            epoch_day INTEGER NOT NULL, value INTEGER NOT NULL, note TEXT NOT NULL, updated_at INTEGER NOT NULL, deleted_at INTEGER NOT NULL)""")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_habits_archived ON habits(deleted_at, is_archived, sort_order)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS idx_habit_logs_day ON habit_logs(habit_id, epoch_day)")
    }

    private fun addHabitReminderColumn(db: SQLiteDatabase) = addMissingColumns(db, "habits",
        listOf("extra_reminder_times_json TEXT NOT NULL DEFAULT '[]'"))

    private fun addHabitCheckInNoteSchema(db: SQLiteDatabase) {
        addMissingColumns(db, "habits", listOf("prompt_note_on_check_in INTEGER NOT NULL DEFAULT 0"))
        db.execSQL("""CREATE TABLE IF NOT EXISTS habit_logs (id TEXT PRIMARY KEY NOT NULL, habit_id TEXT NOT NULL,
            epoch_day INTEGER NOT NULL, value INTEGER NOT NULL, note TEXT NOT NULL DEFAULT '', updated_at INTEGER NOT NULL, deleted_at INTEGER NOT NULL)""")
        addMissingColumns(db, "habit_logs", listOf("note TEXT NOT NULL DEFAULT ''"))
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        // SQLiteOpenHelper commits the migration before calling onOpen.
        val stamp = checklistRepairStamp ?: return
        checklistRepairStamp = null
        onChecklistRepair(stamp)
    }

    private fun repairCollapsedChecklistItems(db: SQLiteDatabase): Long? {
        val collapsed = db.rawQuery(
            """SELECT * FROM checklist_items
                WHERE deleted_at = 0 AND (instr(text, '▪') > 0 OR instr(text, '▫') > 0)""",
            null,
        ).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.toItem()) }
        }
        val repairs = collapsed.mapNotNull { item ->
            val parts = TickTickImporter.splitChecklistMarkers(item.text, item.isDone)
            parts.takeIf { it.isNotEmpty() }?.let { item to it }
        }.groupBy { (item, _) -> item.taskId }

        var latestStamp: Long? = null
        for ((taskId, taskRepairs) in repairs) {
            val partsById = taskRepairs.associate { (item, parts) -> item.id to parts }
            val existing = db.rawQuery(
                "SELECT * FROM checklist_items WHERE task_id = ? ORDER BY sort_order, rowid",
                arrayOf(taskId),
            ).use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.toItem()) }
            }
            val existingIds = existing.map { it.id }.toHashSet()
            val stamp = maxOf(System.currentTimeMillis(), existing.maxOf { it.updatedAt } + 1)
            var order = 0L
            for (item in existing) {
                if (item.deletedAt != 0L) continue
                val parts = partsById[item.id]
                val first = parts?.first()
                val updated = item.copy(text = first?.text ?: item.text, isDone = first?.done ?: item.isDone, sortOrder = order++)
                if (updated != item) {
                    db.update("checklist_items", values(updated.copy(updatedAt = stamp)), "id = ?", arrayOf(item.id))
                }
                parts?.drop(1)?.forEachIndexed { index, part ->
                    // The same collapsed row yields the same child IDs on every device.
                    val id = Ids.checklistRepairChild(item.id, index + 1)
                    if (id !in existingIds) {
                        val child = ChecklistItem(id, taskId, part.text, part.done, order++, stamp)
                        db.insertOrThrow("checklist_items", null, values(child))
                    }
                }
            }
            latestStamp = maxOf(latestStamp ?: 0L, stamp)
        }
        return latestStamp
    }

    private fun addPhaseTwoColumns(db: SQLiteDatabase) {
        PHASE_TWO_COLUMNS.forEach { db.execSQL("ALTER TABLE tasks ADD COLUMN $it") }
    }

    // ------------------------------------------------------------------ mapping

    private fun Cursor.str(c: String): String = getString(getColumnIndexOrThrow(c)) ?: ""
    private fun Cursor.strOrNull(c: String): String? = getColumnIndexOrThrow(c).let { if (isNull(it)) null else getString(it) }
    private fun Cursor.long(c: String): Long = getLong(getColumnIndexOrThrow(c))
    private fun Cursor.longOrNull(c: String): Long? = getColumnIndexOrThrow(c).let { if (isNull(it)) null else getLong(it) }

    private fun Cursor.toList() = TaskList(str("id"), str("name"), str("color_hex"), long("sort_order"), long("updated_at"), long("deleted_at"))
    private fun Cursor.toTask() = Task(
        id = str("id"), listId = strOrNull("list_id"), title = str("title"), notes = str("notes"),
        dueDateEpochDay = longOrNull("due_date_epoch_day"), dueTimeMin = longOrNull("due_time_min")?.toInt(),
        priority = long("priority").toInt(), isCompleted = long("is_completed") != 0L, completedAt = long("completed_at"),
        sortOrder = long("sort_order"), tagsCsv = str("tags_csv"), createdAt = long("created_at"),
        updatedAt = long("updated_at"), deletedAt = long("deleted_at"), trashedAt = long("trashed_at"),
        reminderOffsetMin = long("reminder_offset_min").toInt(),
        recurrenceRule = str("recurrence_rule"), prayerAnchor = str("prayer_anchor"),
        extraReminders = FolderSyncEngine.readReminders(org.json.JSONArray(str("extra_reminders_json"))),
        isPinnedNotification = long("is_pinned_notification") != 0L,
        isPinnedToTop = long("is_pinned_to_top") != 0L,
        focusMinutes = long("focus_minutes").toInt(),
        constantAlertIntervalMin = long("constant_alert_interval_min").toInt().validAlertInterval(),
        imagePaths = FolderSyncEngine.readImagePaths(runCatching { JSONArray(str("image_paths_json")) }.getOrNull()),
    )
    private fun Cursor.toItem() = ChecklistItem(str("id"), str("task_id"), str("text"), long("is_done") != 0L,
        long("sort_order"), long("updated_at"), long("deleted_at"))

    private fun <T> query(sql: String, args: Array<String>?, map: Cursor.() -> T): List<T> =
        readableDatabase.rawQuery(sql, args).use { c -> buildList { while (c.moveToNext()) add(c.map()) } }

    private fun values(l: TaskList) = ContentValues().apply {
        put("id", l.id); put("name", l.name); put("color_hex", l.colorHex); put("sort_order", l.sortOrder)
        put("updated_at", l.updatedAt); put("deleted_at", l.deletedAt)
    }
    private fun values(t: Task) = ContentValues().apply {
        put("id", t.id); put("sync_id", t.id); put("list_id", t.listId); put("title", t.title); put("notes", t.notes)
        put("due_date_epoch_day", t.dueDateEpochDay); put("due_time_min", t.dueTimeMin); put("priority", t.priority.coerceIn(0, 3))
        put("is_completed", if (t.isCompleted) 1 else 0); put("completed_at", t.completedAt); put("sort_order", t.sortOrder)
        put("tags_csv", t.tagsCsv); put("created_at", t.createdAt); put("updated_at", t.updatedAt)
        put("deleted_at", t.deletedAt); put("deleted", if (t.deletedAt > 0L) 1 else 0); put("trashed_at", t.trashedAt)
        put("reminder_offset_min", t.reminderOffsetMin)
        put("recurrence_rule", t.recurrenceRule); put("prayer_anchor", t.prayerAnchor)
        put("extra_reminders_json", FolderSyncEngine.remindersJson(t).toString())
        put("is_pinned_notification", if (t.isPinnedNotification) 1 else 0)
        put("is_pinned_to_top", if (t.isPinnedToTop) 1 else 0)
        put("focus_minutes", t.focusMinutes.coerceAtLeast(0))
        put("constant_alert_interval_min", t.constantAlertIntervalMin.validAlertInterval())
        put("image_paths_json", FolderSyncEngine.imagePathsJson(t).toString())
    }
    private fun values(i: ChecklistItem) = ContentValues().apply {
        put("id", i.id); put("task_id", i.taskId); put("text", i.text); put("is_done", if (i.isDone) 1 else 0)
        put("sort_order", i.sortOrder); put("updated_at", i.updatedAt); put("deleted_at", i.deletedAt)
    }

    private fun Cursor.toHabit() = Habit(str("id"), str("name"), str("notes"), HabitFrequency.valueOf(str("frequency_type")),
        str("weekdays_csv"), long("weekly_target").toInt(), HabitGoal.valueOf(str("goal_type")), long("target_count").toInt(),
        str("unit_label"), str("color_hex"), longOrNull("reminder_time_min")?.toInt(), str("prayer_anchor"),
        long("is_archived") != 0L, long("sort_order"), long("created_at"), long("updated_at"), long("deleted_at"),
        FolderSyncEngine.readHabitReminderTimes(JSONArray(str("extra_reminder_times_json"))),
        promptNoteOnCheckIn = long("prompt_note_on_check_in") != 0L).let {
        it.withReminderTimes(it.reminderTimes())
    }
    private fun Cursor.toHabitLog() = HabitLog(str("habit_id"), long("epoch_day"), long("value").toInt(), str("note"), long("updated_at"), long("deleted_at"))
    private fun values(h: Habit) = ContentValues().apply {
        put("id", h.id); put("sync_id", h.id); put("name", h.name); put("notes", h.notes); put("frequency_type", h.frequencyType.name)
        put("weekdays_csv", h.weekdaysCsv); put("weekly_target", h.weeklyTarget); put("goal_type", h.goalType.name)
        put("target_count", h.targetCount); put("unit_label", h.unitLabel); put("color_hex", h.colorHex)
        val reminders = h.reminderTimes()
        put("reminder_time_min", reminders.firstOrNull())
        put("extra_reminder_times_json", JSONArray(reminders.drop(1)).toString())
        put("prayer_anchor", h.prayerAnchor); put("is_archived", if (h.isArchived) 1 else 0)
        put("sort_order", h.sortOrder); put("created_at", h.createdAt); put("updated_at", h.updatedAt); put("deleted_at", h.deletedAt)
        put("deleted", if (h.deletedAt > 0L) 1 else 0)
        put("prompt_note_on_check_in", if (h.promptNoteOnCheckIn) 1 else 0)
    }
    private fun values(l: HabitLog) = ContentValues().apply {
        put("id", l.id); put("habit_id", l.habitId); put("epoch_day", l.epochDay); put("value", l.value)
        put("note", l.note); put("updated_at", l.updatedAt); put("deleted_at", l.deletedAt)
        put("deleted", if (l.deletedAt > 0L) 1 else 0)
    }
    fun habits(includeDeleted: Boolean = false): List<Habit> = query("SELECT * FROM habits" + (if (includeDeleted) "" else " WHERE deleted_at = 0") + " ORDER BY sort_order, name", null) { toHabit() }
    fun habitLogs(habitId: String? = null, from: Long = Long.MIN_VALUE, to: Long = Long.MAX_VALUE, includeDeleted: Boolean = false): List<HabitLog> =
        query("SELECT * FROM habit_logs WHERE epoch_day BETWEEN ? AND ?" + (if (habitId != null) " AND habit_id = ?" else "") + (if (includeDeleted) "" else " AND deleted_at = 0"),
            if (habitId == null) arrayOf(from.toString(), to.toString()) else arrayOf(from.toString(), to.toString(), habitId)) { toHabitLog() }
    fun upsert(h: Habit) { writableDatabase.insertWithOnConflict("habits", null, values(h), SQLiteDatabase.CONFLICT_REPLACE) }
    fun upsert(l: HabitLog) { writableDatabase.insertWithOnConflict("habit_logs", null, values(l), SQLiteDatabase.CONFLICT_REPLACE) }
    /** Updates only the per-day note on an existing logged habit entry without altering its value/completion status. */
    fun updateHabitLogNote(habitId: String, epochDay: Long, note: String?, stamp: Long): HabitLog? {
        if (habits().none { it.id == habitId }) return null
        val existing = habitLogs(habitId, epochDay, epochDay).firstOrNull() ?: return null
        val updated = existing.copy(note = note?.trim().orEmpty(), updatedAt = stamp)
        upsert(updated)
        return updated
    }

    // ------------------------------------------------------------------ reads

    fun lists(includeDeleted: Boolean = false): List<TaskList> =
        query("SELECT * FROM lists" + (if (includeDeleted) "" else " WHERE deleted_at = 0") + " ORDER BY sort_order, name", null) { toList() }

    fun tasks(includeDeleted: Boolean = false): List<Task> =
        query("SELECT * FROM tasks" + (if (includeDeleted) "" else " WHERE deleted_at = 0"), null) { toTask() }

    fun task(id: String, includeDeleted: Boolean = false): Task? =
        query("SELECT * FROM tasks WHERE id = ?" + (if (includeDeleted) "" else " AND deleted_at = 0"), arrayOf(id)) { toTask() }.firstOrNull()

    fun checklist(taskId: String): List<ChecklistItem> =
        query("SELECT * FROM checklist_items WHERE task_id = ? AND deleted_at = 0 ORDER BY sort_order, rowid", arrayOf(taskId)) { toItem() }

    fun allItems(includeDeleted: Boolean = true): List<ChecklistItem> =
        query("SELECT * FROM checklist_items" + (if (includeDeleted) "" else " WHERE deleted_at = 0"), null) { toItem() }

    /** task id → (done, total) for live checklist progress. */
    fun progress(): Map<String, Pair<Int, Int>> =
        query("SELECT task_id, SUM(is_done) AS d, COUNT(*) AS n FROM checklist_items WHERE deleted_at = 0 GROUP BY task_id", null) {
            str("task_id") to (long("d").toInt() to long("n").toInt())
        }.toMap()

    fun snapshot(deviceId: String, now: Long, includeTemplates: Boolean = false): Snapshot =
        Snapshot(deviceId, now, lists(true), tasks(true), allItems(true), habits = habits(true),
            habitLogs = habitLogs(includeDeleted = true), taskTemplates = if (includeTemplates) templates() else emptyList(),
            focusSessions = if (includeTemplates) focusSessions() else emptyList())

    fun focusSessions(): List<FocusSessionLog> =
        query("SELECT * FROM focus_sessions ORDER BY epoch_day, id", null) {
            FocusSessionLog(str("id"), long("epoch_day"), long("minutes").toInt())
        }

    fun focusMinutes(day: Long): Int = query(
        "SELECT COALESCE(SUM(minutes), 0) AS total FROM focus_sessions WHERE epoch_day = ?",
        arrayOf(day.toString()),
    ) { long("total").coerceAtMost(Int.MAX_VALUE.toLong()).toInt() }.single()

    private fun insertFocusSession(session: FocusSessionLog): Long = writableDatabase.insertWithOnConflict(
        "focus_sessions", null, ContentValues().apply {
            put("id", session.id)
            put("epoch_day", session.epochDay)
            put("minutes", session.minutes)
        }, SQLiteDatabase.CONFLICT_IGNORE,
    )

    fun recordFocus(session: FocusSessionLog, taskId: String?) {
        if (session.minutes <= 0) return
        transaction {
            if (insertFocusSession(session) == -1L || taskId == null) return@transaction
            writableDatabase.execSQL(
                "UPDATE tasks SET focus_minutes = MIN(2147483647, focus_minutes + ?) WHERE id = ? AND deleted_at = 0",
                arrayOf(session.minutes, taskId),
            )
        }
    }

    fun templates(): List<TaskTemplate> =
        query("SELECT * FROM task_templates ORDER BY created_at DESC, id", null) {
            TaskTemplate(str("id"), str("name"), str("title"), str("notes"), long("priority").toInt(),
                strOrNull("list_id"), str("subtasks_json"), long("default_reminder_offset_min").toInt(), long("created_at"))
        }

    fun upsert(template: TaskTemplate) {
        val values = ContentValues().apply {
            put("id", template.id)
            put("name", template.name)
            put("title", template.title)
            put("notes", template.notes)
            put("priority", template.priority)
            put("list_id", template.listId)
            put("subtasks_json", template.subtasksJson)
            put("default_reminder_offset_min", template.defaultReminderOffsetMin)
            put("created_at", template.createdAt)
        }
        check(writableDatabase.insertWithOnConflict("task_templates", null, values, SQLiteDatabase.CONFLICT_REPLACE) != -1L)
    }

    fun deleteTemplate(id: String) {
        writableDatabase.delete("task_templates", "id = ?", arrayOf(id))
    }

    fun createTemplate(taskId: String, now: Long): TaskTemplate? {
        val task = task(taskId) ?: return null
        return TaskTemplate(Ids.uuid(), task.title, task.title, task.notes, task.priority, task.listId,
            JSONArray(checklist(taskId).map { it.text }).toString(), task.reminderOffsetMin, now).also { upsert(it) }
    }

    fun instantiateTemplate(id: String, now: Long): Task? {
        val template = templates().firstOrNull { it.id == id } ?: return null
        val listId = template.listId?.takeIf { list -> lists().any { it.id == list } }
        val order = (tasks().maxOfOrNull { it.sortOrder } ?: 0L) + 1
        val task = Task(Ids.uuid(), listId, template.title, template.notes, priority = template.priority,
            sortOrder = order, createdAt = now, updatedAt = now, reminderOffsetMin = template.defaultReminderOffsetMin)
        val subtasks = JSONArray(template.subtasksJson)
        val items = (0 until subtasks.length()).map { index ->
            ChecklistItem(Ids.uuid(), task.id, subtasks.getString(index), sortOrder = index.toLong(), updatedAt = now)
        }
        applyAll(emptyList(), listOf(task), items)
        return task
    }

    // ------------------------------------------------------------------ writes

    fun upsert(l: TaskList) { writableDatabase.insertWithOnConflict("lists", null, values(l), SQLiteDatabase.CONFLICT_REPLACE) }
    fun upsert(t: Task) { writableDatabase.insertWithOnConflict("tasks", null, values(t), SQLiteDatabase.CONFLICT_REPLACE) }
    fun upsert(i: ChecklistItem) { writableDatabase.insertWithOnConflict("checklist_items", null, values(i), SQLiteDatabase.CONFLICT_REPLACE) }

    /** Completing and copying the successor is one transaction. Stable IDs converge across devices. */
    fun setCompleted(id: String, completed: Boolean, completedAt: Long, stamp: Long) {
        val current = task(id) ?: return
        if (current.trashedAt != 0L || current.isCompleted == completed) return
        val newState = current.copy(isCompleted = completed, completedAt = if (completed) completedAt else 0,
            isPinnedNotification = false, updatedAt = stamp)
        val existing = task(RecurrenceEngine.successorId(id), includeDeleted = true)
        // An undo tombstones the successor with the same stamp as the reopened parent.
        // Only that specific tombstone may be recreated; ordinary deletions stay deleted.
        val undone = existing != null && existing.deletedAt != 0L && existing.deletedAt == current.updatedAt
        if (!completed || (existing != null && !undone) || current.recurrenceRule.isEmpty()) {
            upsert(newState)
            return
        }
        val date = Instant.ofEpochMilli(completedAt).atZone(ZoneId.systemDefault()).toLocalDate()
        val successor = RecurrenceEngine.successor(current, checklist(id), date.toEpochDay(), stamp)
        applyAll(emptyList(), listOfNotNull(newState, successor?.task), successor?.items.orEmpty())
    }

    /** Roll back only the exact completion shown by the banner, without overwriting later edits. */
    fun undoRecurringCompletion(id: String, completionStamp: Long, stamp: Long): Boolean {
        val current = task(id) ?: return false
        val successor = task(RecurrenceEngine.successorId(id)) ?: return false
        if (!current.isCompleted || current.updatedAt != completionStamp || successor.updatedAt != completionStamp) return false
        val items = checklist(successor.id)
        if (items.any { it.updatedAt != completionStamp }) return false
        applyAll(emptyList(), listOf(current.copy(isCompleted = false, completedAt = 0, updatedAt = stamp),
            successor.copy(deletedAt = stamp, updatedAt = stamp)),
            items.map { it.copy(deletedAt = stamp, updatedAt = stamp) })
        return true
    }

    /** CSV re-import is additive: preserve local edits and only backfill missing recurrence. */
    fun applyTickTickImport(result: TickTickImporter.Result) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            result.newLists.forEach { upsert(it) }
            val existing = tasks(includeDeleted = true).toMutableList()
            val inserted = hashSetOf<String>()
            for (incoming in result.tasks) {
                fun sameTitle(task: Task) = task.title.trim().replace(Regex("\\s+"), " ").lowercase(java.util.Locale.ROOT) ==
                    incoming.title.trim().replace(Regex("\\s+"), " ").lowercase(java.util.Locale.ROOT)
                val candidates = existing.filter { it.deletedAt == 0L && it.trashedAt == 0L &&
                    it.isCompleted == incoming.isCompleted && sameTitle(it) && it.listId == incoming.listId }
                val match = existing.firstOrNull { it.id == incoming.id }
                    ?: candidates.firstOrNull { it.dueDateEpochDay == incoming.dueDateEpochDay && it.dueTimeMin == incoming.dueTimeMin }
                    ?: candidates.singleOrNull()?.takeIf { !incoming.isCompleted && incoming.recurrenceRule.isNotBlank() }
                if (match == null) {
                    upsert(incoming)
                    existing.add(incoming)
                    inserted.add(incoming.id)
                } else if (!match.isCompleted && !incoming.isCompleted && match.deletedAt == 0L && match.trashedAt == 0L &&
                    (match.recurrenceRule.isBlank() || match.recurrenceRule.equals("None", true)) &&
                    incoming.recurrenceRule.isNotBlank()) {
                    val updated = match.copy(recurrenceRule = incoming.recurrenceRule,
                        updatedAt = maxOf(incoming.updatedAt, match.updatedAt + 1))
                    upsert(updated)
                    existing[existing.indexOf(match)] = updated
                }
            }
            result.checklistItems.filter { it.taskId in inserted }.forEach { upsert(it) }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    /** Writes many records atomically (sync merge, import, restore). */
    fun applyAll(
        lists: List<TaskList>, tasks: List<Task>, items: List<ChecklistItem>,
        habits: List<Habit> = emptyList(), logs: List<HabitLog> = emptyList(),
        replaceTemplates: List<TaskTemplate>? = null,
        replaceFocusSessions: List<FocusSessionLog>? = null,
    ) {
        transaction {
            lists.forEach { upsert(it) }
            tasks.forEach { incoming ->
                // Folder sync does not carry focus history. Retain local totals on merged task rows.
                val focusMinutes = if (replaceFocusSessions == null) {
                    task(incoming.id, includeDeleted = true)?.focusMinutes ?: incoming.focusMinutes
                } else incoming.focusMinutes
                upsert(incoming.copy(focusMinutes = focusMinutes))
            }
            items.forEach { upsert(it) }
            habits.forEach { upsert(it) }
            logs.forEach { upsert(it) }
            if (replaceFocusSessions != null) {
                writableDatabase.delete("focus_sessions", null, null)
                replaceFocusSessions.forEach { insertFocusSession(it) }
            }
            if (replaceTemplates != null) {
                writableDatabase.delete("task_templates", null, null)
                replaceTemplates.forEach { upsert(it) }
            }
        }
    }

    internal fun transaction(work: () -> Unit) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            work()
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
}

/**
 * Process-wide repository: one [TaskDb] plus ONE background thread for every read/write. Results are
 * delivered on the main thread. Local writes notify phase-two surfaces and the folder sync debounce.
 */
class TaskRepo private constructor(val app: Context) {
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "sahl-tasks-db").apply { isDaemon = true } }
    private val main = Handler(Looper.getMainLooper())
    private var lastStamp = 0L
    val db = TaskDb(app)

    companion object {
        @Volatile private var instance: TaskRepo? = null
        fun get(c: Context): TaskRepo {
            val app = c.applicationContext
            instance?.let { if (it.app === app) return it }
            return synchronized(this) {
                instance?.takeIf { it.app === app } ?: TaskRepo(app).also { instance = it }
            }
        }
    }

    /** Strictly increasing wall-clock stamp so successive local edits always order correctly. */
    @Synchronized fun stamp(): Long {
        val now = System.currentTimeMillis()
        lastStamp = if (now > lastStamp) now else lastStamp + 1
        return lastStamp
    }

    internal fun onChecklistRepair(stamp: Long) {
        synchronized(this) { lastStamp = maxOf(lastStamp, stamp) }
        main.post {
            FolderSyncManager.get(app).scheduleExport()
            CloudSyncManager.get(app).onLocalWrite()
        }
    }

    fun <T> io(work: (TaskDb) -> T, done: (T) -> Unit = {}, failed: (Throwable) -> Unit = {}) {
        try {
            executor.execute {
                val result = try { Result.success(work(db)) } catch (t: Throwable) {
                    Log.w("SahlTasks", "DB task failed", t); Result.failure(t)
                }
                main.post {
                    try { result.fold(done, failed) } catch (t: Throwable) { Log.w("SahlTasks", "Callback failed", t) }
                }
            }
        } catch (t: Throwable) { Log.w("SahlTasks", "Executor rejected work", t) }
    }

    /** Runs a local write, then notifies the sync debounce. */
    fun write(work: (TaskDb) -> Unit, done: () -> Unit = {}) =
        io({ db ->
            work(db)
            refreshSurfaces(db)
        }, {
            FolderSyncManager.get(app).scheduleExport()
            CloudSyncManager.get(app).onLocalWrite()
            done()
        })

    fun refreshSurfaces(
        db: TaskDb,
        alarmFired: Boolean = false,
        updateWidgets: Boolean = true,
        forceStatusBar: Boolean = false,
        silentRollover: Boolean = false,
    ) {
        runCatching {
            TaskScheduler.refresh(
                app,
                db,
                alarmFired,
                updateWidgets,
                forceStatusBar = forceStatusBar,
                silentRollover = silentRollover,
            )
        }.onFailure {
            Log.w("SahlTasks", "Could not refresh reminders or widgets", it)
        }
    }

    fun saveHabit(h: Habit, done: () -> Unit = {}) { val s = stamp(); write({ db -> db.upsert(h.copy(createdAt = if (h.createdAt > 0L) h.createdAt else s, updatedAt = s)) }, done) }
    fun archiveHabit(id: String, archived: Boolean, done: () -> Unit = {}) { val s = stamp(); write({ db ->
        db.habits().firstOrNull { it.id == id }?.let { db.upsert(it.copy(isArchived = archived, updatedAt = s)) }
    }, done) }
    fun deleteHabit(id: String, done: () -> Unit = {}) { val s = stamp(); write({ db ->
        db.habits().firstOrNull { it.id == id }?.let { h ->
            db.applyAll(emptyList(), emptyList(), emptyList(), listOf(h.copy(updatedAt = s, deletedAt = s)),
                db.habitLogs(id).map { it.copy(updatedAt = s, deletedAt = s) })
        }
    }, done) }
    fun setHabitLog(id: String, day: Long, value: Int, note: String? = null, done: () -> Unit = {}) {
        val s = stamp(); write({ db -> if (db.habits().any { it.id == id }) {
            val resolvedNote = note ?: db.habitLogs(id, day, day).firstOrNull()?.note.orEmpty()
            db.upsert(HabitLog(id, day, value.coerceAtLeast(0), resolvedNote, s))
        } }, done)
    }
    fun setHabitLogNote(id: String, day: Long, note: String?, done: () -> Unit = {}) {
        val s = stamp(); write({ db -> db.updateHabitLogNote(id, day, note, s) }, done)
    }
    fun adjustHabitLog(id: String, day: Long, delta: Int, done: () -> Unit = {}) {
        val s = stamp(); write({ db -> if (db.habits().any { it.id == id }) {
            val old = db.habitLogs(id, day, day).firstOrNull()
            db.upsert(HabitLog(id, day, ((old?.value ?: 0).toLong() + delta).coerceIn(0, Int.MAX_VALUE.toLong()).toInt(), old?.note.orEmpty(), s))
        } }, done)
    }
    fun clearHabitLog(id: String, day: Long, done: () -> Unit = {}) { val s = stamp(); write({ db ->
        db.habitLogs(id, day, day).firstOrNull()?.let { db.upsert(it.copy(updatedAt = s, deletedAt = s)) }
    }, done) }

    // ------------------------------------------------------------------ task operations

    fun saveTask(t: Task, done: () -> Unit = {}) = write({ db ->
        val stored = db.task(t.id, includeDeleted = true)
        val removedImages = if (stored != null && stored.deletedAt == 0L) {
            stored.imagePaths.filter { it !in t.imagePaths }
        } else emptyList()
        if (stored == null) db.upsert(t.copy(updatedAt = stamp()))
        else if (stored.deletedAt == 0L) db.upsert(t.copy(
            isCompleted = stored.isCompleted, completedAt = stored.completedAt,
            trashedAt = stored.trashedAt, isPinnedNotification = stored.isPinnedNotification,
            isPinnedToTop = stored.isPinnedToTop, focusMinutes = stored.focusMinutes, updatedAt = stamp(),
        ))
        if (removedImages.isNotEmpty()) {
            val referenced = db.tasks(includeDeleted = false).flatMapTo(HashSet()) { it.imagePaths }
            TaskImages.deleteUnreferenced(app, removedImages, referenced)
        }
    }, done)

    fun snoozeTask(id: String, minutes: Int, done: () -> Unit = {}) = io({ db ->
        TaskScheduler.snooze(app, db, id, minutes)
        refreshSurfaces(db)
    }, { done() })

    fun setTaskPinned(id: String, pinned: Boolean, done: () -> Unit = {}) = write({ db ->
        db.task(id)?.takeIf { !it.isCompleted && it.trashedAt == 0L }?.let {
            db.upsert(it.copy(isPinnedNotification = pinned, updatedAt = stamp()))
        }
    }, done)

    fun setPinnedToTop(id: String, pinned: Boolean, done: () -> Unit) = write({ db ->
        db.task(id)?.takeIf { it.trashedAt == 0L && !it.isCompleted }?.let {
            db.upsert(it.copy(isPinnedToTop = pinned, updatedAt = stamp()))
        }
    }, done)

    sealed interface BatchEdit {
        data object Complete : BatchEdit
        data class Reschedule(val day: Long) : BatchEdit
        data class Move(val listId: String?) : BatchEdit
        data class Delete(val permanently: Boolean) : BatchEdit
    }

    fun editTasks(ids: Set<String>, edit: BatchEdit, done: () -> Unit) = write({ db ->
        val now = System.currentTimeMillis()
        val s = stamp()
        db.transaction {
            if (edit is BatchEdit.Move && edit.listId != null && db.lists().none { it.id == edit.listId }) {
                return@transaction
            }
            ids.mapNotNull { db.task(it) }.forEach { task ->
                if ((task.trashedAt > 0) != (edit is BatchEdit.Delete && edit.permanently)) return@forEach
                when (edit) {
                    BatchEdit.Complete -> db.setCompleted(task.id, true, now, s)
                    is BatchEdit.Reschedule -> db.upsert(task.copy(dueDateEpochDay = edit.day, updatedAt = s))
                    is BatchEdit.Move -> db.upsert(task.copy(listId = edit.listId, updatedAt = s))
                    is BatchEdit.Delete -> if (edit.permanently) tombstoneTask(db, task, s)
                        else db.upsert(task.copy(trashedAt = s, updatedAt = s))
                }
            }
        }
    }, done)

    fun instantiateTemplate(id: String, done: (Task?) -> Unit, failed: (Throwable) -> Unit) =
        io({ db -> db.instantiateTemplate(id, stamp()).also { if (it != null) refreshSurfaces(db) } }, { created ->
            if (created != null) {
                FolderSyncManager.get(app).scheduleExport()
                CloudSyncManager.get(app).onLocalWrite()
            }
            done(created)
        }, failed)

    fun setCompleted(t: Task, completed: Boolean, done: () -> Unit = {}) =
        write({ db -> db.setCompleted(t.id, completed, System.currentTimeMillis(), stamp()) }, done)

    fun completeRecurring(t: Task, done: (Task?, Long) -> Unit) {
        val s = stamp()
        io({ db ->
            db.setCompleted(t.id, true, System.currentTimeMillis(), s)
            refreshSurfaces(db)
            db.task(RecurrenceEngine.successorId(t.id))?.takeIf { it.updatedAt == s }
        }, { next ->
            FolderSyncManager.get(app).scheduleExport()
            CloudSyncManager.get(app).onLocalWrite()
            done(next, s)
        })
    }

    fun undoRecurring(id: String, completionStamp: Long, done: (Boolean) -> Unit) {
        val s = stamp()
        io({ db -> db.undoRecurringCompletion(id, completionStamp, s).also { if (it) refreshSurfaces(db) } }, {
            if (it) {
                FolderSyncManager.get(app).scheduleExport()
                CloudSyncManager.get(app).onLocalWrite()
            }
            done(it)
        })
    }

    fun trashTask(id: String, done: () -> Unit = {}) {
        val s = stamp(); write({ db -> db.task(id)?.let { db.upsert(it.copy(trashedAt = s, updatedAt = s)) } }, done)
    }

    fun restoreTask(id: String, done: () -> Unit = {}) {
        val s = stamp(); write({ db -> db.task(id)?.let { db.upsert(it.copy(trashedAt = 0, updatedAt = s)) } }, done)
    }

    /** Permanently deletes = tombstones the task and its checklist so deletion syncs everywhere. */
    private fun tombstoneTask(db: TaskDb, t: Task, s: Long) {
        val removedImages = t.imagePaths
        db.upsert(t.copy(deletedAt = s, updatedAt = s))
        db.checklist(t.id).forEach { db.upsert(it.copy(deletedAt = s, updatedAt = s)) }
        if (removedImages.isNotEmpty()) {
            val referenced = db.tasks(includeDeleted = false).flatMapTo(HashSet()) { it.imagePaths }
            TaskImages.deleteUnreferenced(app, removedImages, referenced)
        }
    }

    fun deleteForever(id: String, done: () -> Unit = {}) {
        val s = stamp(); write({ db -> db.task(id)?.let { tombstoneTask(db, it, s) } }, done)
    }

    fun emptyTrash(done: () -> Unit = {}) {
        val s = stamp(); write({ db -> db.tasks().filter { it.trashedAt > 0 }.forEach { tombstoneTask(db, it, s) } }, done)
    }

    // ------------------------------------------------------------------ lists

    fun saveList(l: TaskList, done: () -> Unit = {}) { val s = stamp(); write({ it.upsert(l.copy(updatedAt = s)) }, done) }

    /** Tombstones the list and moves its tasks to Trash (restorable into the Inbox). */
    fun deleteList(id: String, done: () -> Unit = {}) {
        val s = stamp()
        write({ db ->
            db.lists().firstOrNull { it.id == id }?.let { db.upsert(it.copy(deletedAt = s, updatedAt = s)) }
            db.tasks().filter { it.listId == id }.forEach {
                db.upsert(it.copy(listId = null, trashedAt = if (it.trashedAt > 0) it.trashedAt else s, updatedAt = s))
            }
        }, done)
    }

    // ------------------------------------------------------------------ checklist

    /** Items are independent sync records: editing one never re-stamps the parent task (no LWW clobbering). */
    fun saveItem(i: ChecklistItem, done: () -> Unit = {}) {
        val s = stamp()
        write({ db -> db.upsert(i.copy(updatedAt = s)) }, done)
    }

    fun deleteItem(i: ChecklistItem, done: () -> Unit = {}) {
        val s = stamp()
        write({ db -> db.upsert(i.copy(deletedAt = s, updatedAt = s)) }, done)
    }

    fun restoreDueDates(previous: Map<String, Long?>, done: () -> Unit = {}) = write({ db ->
        val s = stamp()
        db.transaction {
            previous.forEach { (id, day) ->
                db.task(id)?.takeIf { it.trashedAt == 0L }?.let { task ->
                    db.upsert(task.copy(dueDateEpochDay = day, updatedAt = s))
                }
            }
        }
    }, done)

    fun duplicateTask(sourceId: String, copySuffix: String, done: (Task?) -> Unit) {
        val s = stamp()
        io({ db ->
            val src = db.task(sourceId) ?: return@io null
            val newId = Ids.uuid()
            val maxOrder = db.tasks().maxOfOrNull { it.sortOrder } ?: 0L
            val copiedImages = src.imagePaths.mapNotNull { TaskImages.copyFile(app, it) }
            val copy = src.copy(
                id = newId,
                title = "${src.title} ($copySuffix)",
                isCompleted = false,
                completedAt = 0L,
                isPinnedNotification = false,
                isPinnedToTop = false,
                trashedAt = 0L,
                deletedAt = 0L,
                focusMinutes = 0,
                sortOrder = maxOrder + 1L,
                createdAt = s,
                updatedAt = s,
                imagePaths = copiedImages,
            )
            val srcItems = db.checklist(sourceId)
            db.transaction {
                db.upsert(copy)
                srcItems.forEachIndexed { idx, item ->
                    db.upsert(ChecklistItem(Ids.uuid(), newId, item.text, isDone = false, sortOrder = idx.toLong(), updatedAt = s))
                }
            }
            refreshSurfaces(db)
            copy
        }, { created ->
            if (created != null) {
                FolderSyncManager.get(app).scheduleExport()
                CloudSyncManager.get(app).onLocalWrite()
            }
            done(created)
        })
    }

    fun saveItems(items: List<ChecklistItem>, done: () -> Unit = {}) {
        if (items.isEmpty()) return done()
        val s = stamp()
        write({ db ->
            db.transaction {
                items.forEach { db.upsert(it.copy(updatedAt = s)) }
            }
        }, done)
    }

    fun deleteItems(items: List<ChecklistItem>, done: () -> Unit = {}) {
        if (items.isEmpty()) return done()
        val s = stamp()
        write({ db ->
            db.transaction {
                items.forEach { db.upsert(it.copy(deletedAt = s, updatedAt = s)) }
            }
        }, done)
    }

    /** Rewrites sort orders after an up/down move; only changed rows get a new stamp. */
    fun reorder(items: List<ChecklistItem>, done: () -> Unit = {}) {
        val s = stamp()
        write({ db ->
            items.forEachIndexed { idx, it -> if (it.sortOrder != idx.toLong()) db.upsert(it.copy(sortOrder = idx.toLong(), updatedAt = s)) }
        }, done)
    }
}
